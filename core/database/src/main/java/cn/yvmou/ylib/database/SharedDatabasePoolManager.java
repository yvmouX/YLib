package cn.yvmou.ylib.database;

import cn.yvmou.ylib.logger.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.io.IOException;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Deque;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.Condition;
import java.util.concurrent.locks.ReentrantLock;
import java.util.function.Function;
import java.util.function.LongSupplier;

/**
 * 全服共享数据库连接池管理器（由 {@code YLibPlugin} 统一托管生命周期）。
 * <ul>
 *   <li><b>MySQL / MariaDB</b>：按 {@code (type, host, port, database, username)} 指纹复用同一物理连接池，
 *       采用引用计数租约（{@link MysqlLease}）隔离各插件生命周期与 {@code tablePrefix}；单插件卸载仅归还租约，
 *       最后一个租约归还后才关闭物理连接池；同时受全局 {@code maxPoolSizePerPool} 与空闲超时驱逐约束，
 *       保证 15+ 插件共享运行时总连接数可控在 10~15 条以内；</li>
 *   <li><b>SQLite</b>：按规范化文件路径（canonical path）独立隔离并引用计数管理单连接 + WAL + 串行锁，
 *       不同插件各自的 {@code .db} 文件完全隔离，同一文件重复打开共享同一串行连接杜绝 {@code SQLITE_BUSY}。</li>
 * </ul>
 */
public final class SharedDatabasePoolManager {

    public static final int DEFAULT_MAX_POOL_SIZE_PER_POOL = 10;
    public static final int DEFAULT_MIN_IDLE_PER_POOL = 1;
    public static final long DEFAULT_IDLE_TIMEOUT_MS = 60_000L;

    private static final SharedDatabasePoolManager GLOBAL = new SharedDatabasePoolManager();

    @NotNull
    public static SharedDatabasePoolManager global() {
        return GLOBAL;
    }

    @FunctionalInterface
    interface ConnectionProvider {
        Connection create(@NotNull DatabaseConfig config) throws SQLException;
    }

    private final Object managerLock = new Object();
    private final Map<MysqlFingerprint, SharedMysqlPool> mysqlPools =
            new LinkedHashMap<MysqlFingerprint, SharedMysqlPool>();
    private final Map<String, SharedSqlitePool> sqlitePools =
            new LinkedHashMap<String, SharedSqlitePool>();

    private final LongSupplier clockMs;
    @Nullable
    private final ConnectionProvider connectionProviderOverride;

    private volatile int maxPoolSizePerPool = DEFAULT_MAX_POOL_SIZE_PER_POOL;
    private volatile int minIdlePerPool = DEFAULT_MIN_IDLE_PER_POOL;
    private volatile long idleTimeoutMs = DEFAULT_IDLE_TIMEOUT_MS;

    public SharedDatabasePoolManager() {
        this(System::currentTimeMillis, null);
    }

    SharedDatabasePoolManager(@NotNull LongSupplier clockMs, @Nullable ConnectionProvider connectionProviderOverride) {
        this.clockMs = Objects.requireNonNull(clockMs, "clockMs");
        this.connectionProviderOverride = connectionProviderOverride;
    }

    /**
     * 配置共享 MySQL / MariaDB 连接池策略。
     */
    public void configure(int maxPoolSizePerPool, int minIdlePerPool, long idleTimeoutMs) {
        this.maxPoolSizePerPool = Math.max(1, maxPoolSizePerPool);
        this.minIdlePerPool = Math.max(0, Math.min(minIdlePerPool, this.maxPoolSizePerPool));
        this.idleTimeoutMs = Math.max(0L, idleTimeoutMs);
        List<SharedMysqlPool> pools;
        synchronized (managerLock) {
            pools = new ArrayList<SharedMysqlPool>(mysqlPools.values());
        }
        for (SharedMysqlPool pool : pools) {
            pool.evictIdle(true);
        }
    }

    public int getMaxPoolSizePerPool() {
        return maxPoolSizePerPool;
    }

    /**
     * 为指定插件创建受共享管理器托管的 {@link Database} 句柄（独立表前缀与独立开关租约）。
     */
    @NotNull
    public Database createDatabase(@NotNull String ownerPluginName, @NotNull DatabaseConfig config, @Nullable Logger logger) {
        Objects.requireNonNull(ownerPluginName, "ownerPluginName");
        Objects.requireNonNull(config, "config");
        String owner = ownerPluginName.trim().isEmpty() ? "Unknown" : ownerPluginName.trim();
        return new ManagedDatabase(this, owner, config, logger);
    }

    /**
     * 获取当前全服连接池运行态只读快照（不含任何密码）。
     */
    @NotNull
    public DatabasePoolSnapshot snapshot() {
        List<SharedMysqlPool> mysqlSnapshot;
        List<SharedSqlitePool> sqliteSnapshot;
        synchronized (managerLock) {
            mysqlSnapshot = new ArrayList<SharedMysqlPool>(mysqlPools.values());
            sqliteSnapshot = new ArrayList<SharedSqlitePool>(sqlitePools.values());
        }

        List<DatabasePoolSnapshot.MysqlPoolStats> mysqlStats =
                new ArrayList<DatabasePoolSnapshot.MysqlPoolStats>(mysqlSnapshot.size());
        for (SharedMysqlPool pool : mysqlSnapshot) {
            mysqlStats.add(pool.stats());
        }

        List<DatabasePoolSnapshot.SqliteStats> sqliteStats =
                new ArrayList<DatabasePoolSnapshot.SqliteStats>(sqliteSnapshot.size());
        for (SharedSqlitePool pool : sqliteSnapshot) {
            sqliteStats.add(pool.stats());
        }

        return new DatabasePoolSnapshot(maxPoolSizePerPool, mysqlStats, sqliteStats);
    }

    /**
     * 关闭所有共享连接池（仅用于 {@code YLibPlugin#onDisable} 或测试收尾）。
     */
    public void shutdownAll() {
        List<SharedMysqlPool> mysqlToClose;
        List<SharedSqlitePool> sqliteToClose;
        synchronized (managerLock) {
            mysqlToClose = new ArrayList<SharedMysqlPool>(mysqlPools.values());
            mysqlPools.clear();
            sqliteToClose = new ArrayList<SharedSqlitePool>(sqlitePools.values());
            sqlitePools.clear();
        }
        for (SharedMysqlPool pool : mysqlToClose) {
            pool.forceClose();
        }
        for (SharedSqlitePool pool : sqliteToClose) {
            pool.forceClose();
        }
    }

    private MysqlLease acquireMysqlLease(@NotNull String owner, @NotNull DatabaseConfig config) throws SQLException {
        MysqlFingerprint fp = MysqlFingerprint.from(config);
        SharedMysqlPool pool;
        MysqlLease lease;
        boolean newlyCreated = false;

        synchronized (managerLock) {
            pool = mysqlPools.get(fp);
            if (pool == null || pool.isClosed()) {
                pool = new SharedMysqlPool(this, fp, config, clockMs, connectionProviderOverride);
                mysqlPools.put(fp, pool);
                newlyCreated = true;
            }
            lease = new MysqlLease(pool, owner, config);
            pool.attachLease(lease);
        }

        try {
            pool.ensureConnected(config, newlyCreated);
            return lease;
        } catch (Throwable ex) {
            releaseMysqlLease(lease);
            if (ex instanceof SQLException) {
                throw (SQLException) ex;
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            throw new SQLException("Failed to open shared " + config.getType() + " pool", ex);
        }
    }

    private void releaseMysqlLease(@NotNull MysqlLease lease) {
        SharedMysqlPool toClose = null;
        synchronized (managerLock) {
            SharedMysqlPool pool = lease.pool;
            boolean empty = pool.detachLease(lease);
            if (empty) {
                if (mysqlPools.get(pool.fingerprint) == pool) {
                    mysqlPools.remove(pool.fingerprint);
                }
                toClose = pool;
            }
        }
        if (toClose != null) {
            toClose.forceClose();
        } else {
            lease.pool.evictIdle(true);
        }
    }

    private SqliteLease acquireSqliteLease(@NotNull String owner, @NotNull DatabaseConfig config) throws SQLException {
        File file = config.getSqliteFile();
        if (file == null && connectionProviderOverride == null) {
            throw new SQLException("SQLite file must not be null");
        }
        String canonical = canonicalPathOf(file);
        SharedSqlitePool pool;
        SqliteLease lease;

        synchronized (managerLock) {
            pool = sqlitePools.get(canonical);
            if (pool == null || pool.isClosed()) {
                pool = new SharedSqlitePool(canonical, config, connectionProviderOverride);
                sqlitePools.put(canonical, pool);
            }
            lease = new SqliteLease(pool, owner);
            pool.attachLease(lease);
        }

        try {
            pool.ensureOpened();
            return lease;
        } catch (Throwable ex) {
            releaseSqliteLease(lease);
            if (ex instanceof SQLException) {
                throw (SQLException) ex;
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            throw new SQLException("Failed to open SQLite database: " + canonical, ex);
        }
    }

    private void releaseSqliteLease(@NotNull SqliteLease lease) {
        SharedSqlitePool toClose = null;
        synchronized (managerLock) {
            SharedSqlitePool pool = lease.pool;
            if (pool.detachLease(lease)) {
                if (sqlitePools.get(pool.canonicalPath) == pool) {
                    sqlitePools.remove(pool.canonicalPath);
                }
                toClose = pool;
            }
        }
        if (toClose != null) {
            toClose.forceClose();
        }
    }

    @NotNull
    static String canonicalPathOf(@Nullable File file) {
        if (file == null) {
            return "<memory>";
        }
        try {
            return file.getCanonicalFile().getAbsolutePath();
        } catch (IOException ignored) {
            return file.getAbsoluteFile().getAbsolutePath();
        }
    }

    // ==================== 受托管的插件数据库句柄 ====================

    private static final class ManagedDatabase implements Database {
        private final SharedDatabasePoolManager manager;
        private final String owner;
        private final DatabaseConfig config;
        @Nullable
        private final Logger logger;

        private final AtomicBoolean open = new AtomicBoolean(false);
        private final Object handleLock = new Object();
        @Nullable
        private MysqlLease mysqlLease;
        @Nullable
        private SqliteLease sqliteLease;

        ManagedDatabase(
                @NotNull SharedDatabasePoolManager manager,
                @NotNull String owner,
                @NotNull DatabaseConfig config,
                @Nullable Logger logger
        ) {
            this.manager = manager;
            this.owner = owner;
            this.config = config;
            this.logger = logger;
        }

        @Override
        @NotNull
        public DatabaseType getType() {
            return config.getType();
        }

        @Override
        @NotNull
        public String getTablePrefix() {
            return config.getTablePrefix();
        }

        @Override
        @NotNull
        public String describe() {
            if (isMariaDb()) {
                return "MariaDB " + config.getHost() + ":" + config.getPort() + "/" + config.getDatabase()
                        + " (shared)";
            }
            if (isMysql()) {
                return "MySQL " + config.getHost() + ":" + config.getPort() + "/" + config.getDatabase()
                        + " (shared)";
            }
            File file = config.getSqliteFile();
            return "SQLite " + (file == null ? "<null>" : file.getAbsolutePath());
        }

        @Override
        public void open() throws SQLException {
            synchronized (handleLock) {
                if (open.get()) {
                    return;
                }
                if (isMysqlCompatible()) {
                    this.mysqlLease = manager.acquireMysqlLease(owner, config);
                } else {
                    this.sqliteLease = manager.acquireSqliteLease(owner, config);
                }
                open.set(true);
            }
            if (logger != null) {
                logger.info("Database connected: " + describe());
            }
        }

        @Override
        public boolean isOpen() {
            return open.get();
        }

        @Override
        public <T> T withConnection(@NotNull SqlFunction<T> work) throws SQLException {
            Objects.requireNonNull(work, "work");
            if (!open.get()) {
                throw new SQLException("Database is not open");
            }
            if (isMysqlCompatible()) {
                MysqlLease lease = this.mysqlLease;
                if (lease == null) {
                    throw new SQLException("Database is not open");
                }
                return lease.pool.withConnection(config, work);
            }
            SqliteLease lease = this.sqliteLease;
            if (lease == null) {
                throw new SQLException("Database is not open");
            }
            return lease.pool.withConnection(work);
        }

        @Override
        public <T> T inTransaction(@NotNull SqlFunction<T> work) throws SQLException {
            Objects.requireNonNull(work, "work");
            if (!open.get()) {
                throw new SQLException("Database is not open");
            }
            if (isMysqlCompatible()) {
                MysqlLease lease = this.mysqlLease;
                if (lease == null) {
                    throw new SQLException("Database is not open");
                }
                return lease.pool.inTransaction(config, work);
            }
            SqliteLease lease = this.sqliteLease;
            if (lease == null) {
                throw new SQLException("Database is not open");
            }
            return lease.pool.inTransaction(work);
        }

        @Override
        public void close() {
            MysqlLease mLease;
            SqliteLease sLease;
            synchronized (handleLock) {
                if (!open.compareAndSet(true, false)) {
                    return;
                }
                mLease = this.mysqlLease;
                this.mysqlLease = null;
                sLease = this.sqliteLease;
                this.sqliteLease = null;
            }
            if (mLease != null) {
                manager.releaseMysqlLease(mLease);
            }
            if (sLease != null) {
                manager.releaseSqliteLease(sLease);
            }
        }
    }

    // ==================== MySQL / MariaDB 共享连接池 ====================

    static final class MysqlFingerprint {
        final DatabaseType type;
        final String host;
        final int port;
        final String database;
        final String username;

        MysqlFingerprint(DatabaseType type, String host, int port, String database, String username) {
            this.type = type;
            this.host = host.trim().toLowerCase(Locale.ROOT);
            this.port = port;
            this.database = database.trim();
            this.username = username.trim();
        }

        static MysqlFingerprint from(@NotNull DatabaseConfig config) {
            return new MysqlFingerprint(
                    config.getType(),
                    config.getHost(),
                    config.getPort(),
                    config.getDatabase(),
                    config.getUsername()
            );
        }

        @NotNull
        String displayLabel() {
            return host + ":" + port + "/" + database + " (user=" + username + ")";
        }

        @Override
        public boolean equals(Object o) {
            if (this == o) return true;
            if (!(o instanceof MysqlFingerprint)) return false;
            MysqlFingerprint that = (MysqlFingerprint) o;
            return port == that.port
                    && type == that.type
                    && host.equals(that.host)
                    && database.equals(that.database)
                    && username.equals(that.username);
        }

        @Override
        public int hashCode() {
            return Objects.hash(type, host, port, database, username);
        }

        @Override
        public String toString() {
            return displayLabel();
        }
    }

    private static final class MysqlLease {
        final SharedMysqlPool pool;
        final String owner;
        final int requestedPoolSize;

        MysqlLease(SharedMysqlPool pool, String owner, DatabaseConfig config) {
            this.pool = pool;
            this.owner = owner;
            this.requestedPoolSize = Math.max(1, config.getPoolSize());
        }
    }

    private static final class PooledConnection {
        final Connection connection;
        long lastValidatedAtMs;
        long lastUsedAtMs;

        PooledConnection(@NotNull Connection connection, long nowMs) {
            this.connection = connection;
            this.lastValidatedAtMs = nowMs;
            this.lastUsedAtMs = nowMs;
        }
    }

    private static final class SharedMysqlPool {
        private final SharedDatabasePoolManager manager;
        final MysqlFingerprint fingerprint;
        private final DatabaseConfig baseConfig;
        private final LongSupplier clockMs;
        @Nullable
        private final ConnectionProvider connectionProviderOverride;

        private final ReentrantLock permitLock = new ReentrantLock(true);
        private final Condition permitAvailable = permitLock.newCondition();
        private final AtomicInteger activeCount = new AtomicInteger(0);

        private final Object queueLock = new Object();
        private final Deque<PooledConnection> idleQueue = new ArrayDeque<PooledConnection>();

        private final Object leaseLock = new Object();
        private final Set<MysqlLease> leases =
                Collections.newSetFromMap(new IdentityHashMap<MysqlLease, Boolean>());
        private volatile int maxRequestedByLeases = 1;

        private final Object initLock = new Object();
        private volatile boolean closed;
        private volatile String jdbcUrl;
        private volatile boolean driverLoaded;

        SharedMysqlPool(
                SharedDatabasePoolManager manager,
                MysqlFingerprint fingerprint,
                DatabaseConfig baseConfig,
                LongSupplier clockMs,
                @Nullable ConnectionProvider connectionProviderOverride
        ) {
            this.manager = manager;
            this.fingerprint = fingerprint;
            this.baseConfig = baseConfig;
            this.clockMs = clockMs;
            this.connectionProviderOverride = connectionProviderOverride;
            this.maxRequestedByLeases = Math.max(1, baseConfig.getPoolSize());
        }

        void attachLease(@NotNull MysqlLease lease) {
            synchronized (leaseLock) {
                leases.add(lease);
                recomputeMaxRequestedLocked();
            }
            permitLock.lock();
            try {
                permitAvailable.signalAll();
            } finally {
                permitLock.unlock();
            }
        }

        boolean detachLease(@NotNull MysqlLease lease) {
            synchronized (leaseLock) {
                leases.remove(lease);
                recomputeMaxRequestedLocked();
                return leases.isEmpty();
            }
        }

        private void recomputeMaxRequestedLocked() {
            int max = 1;
            for (MysqlLease l : leases) {
                if (l.requestedPoolSize > max) {
                    max = l.requestedPoolSize;
                }
            }
            this.maxRequestedByLeases = max;
        }

        int effectivePoolLimit() {
            return Math.max(1, Math.min(maxRequestedByLeases, manager.maxPoolSizePerPool));
        }

        boolean isClosed() {
            return closed;
        }

        void ensureConnected(@NotNull DatabaseConfig callerConfig, boolean newlyCreated) throws SQLException {
            if (connectionProviderOverride == null && !driverLoaded) {
                synchronized (initLock) {
                    if (!driverLoaded) {
                        loadDriver(driverClassFor(baseConfig.getType()));
                        this.jdbcUrl = buildJdbcUrl(baseConfig);
                        this.driverLoaded = true;
                    }
                }
            }
            if (!newlyCreated) {
                // 连接池已存在且有热连接或活跃连接时无需再建探针连接
                synchronized (queueLock) {
                    if (!idleQueue.isEmpty() || activeCount.get() > 0) {
                        return;
                    }
                }
            }
            PooledConnection probe = borrow(callerConfig);
            boolean broken = false;
            try {
                if (isClosedQuietly(probe.connection)) {
                    broken = true;
                    throw new SQLException("Probe connection closed immediately");
                }
            } finally {
                if (broken) {
                    closeQuietly(probe.connection);
                } else {
                    release(probe);
                }
                releasePermit();
            }
        }

        <T> T withConnection(@NotNull DatabaseConfig callerConfig, @NotNull SqlFunction<T> work) throws SQLException {
            PooledConnection entry = borrow(callerConfig);
            boolean broken = false;
            try {
                return work.apply(entry.connection);
            } catch (Throwable ex) {
                broken = (ex instanceof Error) || !isAlive(entry.connection);
                if (ex instanceof SQLException) {
                    throw (SQLException) ex;
                }
                if (ex instanceof RuntimeException) {
                    throw (RuntimeException) ex;
                }
                if (ex instanceof Error) {
                    throw (Error) ex;
                }
                throw new SQLException("Database operation failed", ex);
            } finally {
                try {
                    if (broken) {
                        closeQuietly(entry.connection);
                    } else {
                        release(entry);
                    }
                } finally {
                    releasePermit();
                }
            }
        }

        <T> T inTransaction(@NotNull DatabaseConfig callerConfig, @NotNull SqlFunction<T> work) throws SQLException {
            PooledConnection entry = borrow(callerConfig);
            boolean[] dirty = new boolean[]{false};
            boolean broken = false;
            try {
                return runTransaction(entry.connection, work, dirty);
            } catch (Throwable ex) {
                broken = dirty[0] || (ex instanceof Error) || !isAlive(entry.connection);
                if (ex instanceof SQLException) {
                    throw (SQLException) ex;
                }
                if (ex instanceof RuntimeException) {
                    throw (RuntimeException) ex;
                }
                if (ex instanceof Error) {
                    throw (Error) ex;
                }
                throw new SQLException("Transaction failed", ex);
            } finally {
                try {
                    if (broken || dirty[0]) {
                        closeQuietly(entry.connection);
                    } else {
                        release(entry);
                    }
                } finally {
                    releasePermit();
                }
            }
        }

        private PooledConnection borrow(@NotNull DatabaseConfig callerConfig) throws SQLException {
            long timeoutMs = callerConfig.getBorrowTimeoutMs();
            long deadline = System.nanoTime() + TimeUnit.MILLISECONDS.toNanos(timeoutMs);
            permitLock.lock();
            try {
                while (!closed && activeCount.get() >= effectivePoolLimit()) {
                    long remaining = deadline - System.nanoTime();
                    if (remaining <= 0L) {
                        throw new SQLException("Timed out after " + timeoutMs
                                + "ms waiting for " + fingerprint.type
                                + " connection (poolSize=" + effectivePoolLimit() + ")");
                    }
                    permitAvailable.awaitNanos(remaining);
                }
                if (closed) {
                    throw new SQLException("Database pool is closed");
                }
                activeCount.incrementAndGet();
            } catch (InterruptedException ex) {
                Thread.currentThread().interrupt();
                throw new SQLException("Interrupted while waiting for database connection", ex);
            } finally {
                permitLock.unlock();
            }

            try {
                long validationIntervalMs = callerConfig.getValidationIntervalMs();
                while (true) {
                    PooledConnection entry;
                    synchronized (queueLock) {
                        entry = idleQueue.pollFirst();
                    }
                    long now = clockMs.getAsLong();
                    if (entry == null) {
                        return new PooledConnection(createRawConnection(), now);
                    }
                    if (isClosedQuietly(entry.connection)) {
                        closeQuietly(entry.connection);
                        continue;
                    }
                    if (validationIntervalMs <= 0L || (now - entry.lastValidatedAtMs) >= validationIntervalMs) {
                        if (isAlive(entry.connection)) {
                            entry.lastValidatedAtMs = now;
                            entry.lastUsedAtMs = now;
                            return entry;
                        }
                        closeQuietly(entry.connection);
                        continue;
                    }
                    entry.lastUsedAtMs = now;
                    return entry;
                }
            } catch (Throwable ex) {
                releasePermit();
                if (ex instanceof SQLException) {
                    throw (SQLException) ex;
                }
                if (ex instanceof RuntimeException) {
                    throw (RuntimeException) ex;
                }
                throw new SQLException("Failed to acquire " + fingerprint.type + " connection", ex);
            }
        }

        private void release(@Nullable PooledConnection entry) {
            if (entry == null) {
                return;
            }
            entry.lastUsedAtMs = clockMs.getAsLong();
            boolean kept = false;
            synchronized (queueLock) {
                if (!closed && idleQueue.size() < effectivePoolLimit()) {
                    idleQueue.addFirst(entry);
                    kept = true;
                }
            }
            if (!kept) {
                closeQuietly(entry.connection);
            }
            evictIdle(false);
        }

        private void releasePermit() {
            permitLock.lock();
            try {
                activeCount.decrementAndGet();
                permitAvailable.signal();
            } finally {
                permitLock.unlock();
            }
        }

        void evictIdle(boolean trimToEffectiveLimit) {
            long idleTimeout = manager.idleTimeoutMs;
            int minIdle = manager.minIdlePerPool;
            int limit = effectivePoolLimit();
            long now = clockMs.getAsLong();
            List<Connection> toClose = new ArrayList<Connection>();

            synchronized (queueLock) {
                if (trimToEffectiveLimit) {
                    while (idleQueue.size() > limit) {
                        PooledConnection victim = idleQueue.pollLast();
                        if (victim != null) {
                            toClose.add(victim.connection);
                        }
                    }
                }
                if (idleTimeout > 0L) {
                    while (idleQueue.size() > minIdle) {
                        PooledConnection oldest = idleQueue.peekLast();
                        if (oldest == null || (now - oldest.lastUsedAtMs) < idleTimeout) {
                            break;
                        }
                        idleQueue.pollLast();
                        toClose.add(oldest.connection);
                    }
                }
            }
            for (Connection conn : toClose) {
                closeQuietly(conn);
            }
        }

        void forceClose() {
            closed = true;
            permitLock.lock();
            try {
                permitAvailable.signalAll();
            } finally {
                permitLock.unlock();
            }
            List<Connection> toClose = new ArrayList<Connection>();
            synchronized (queueLock) {
                while (!idleQueue.isEmpty()) {
                    PooledConnection entry = idleQueue.pollFirst();
                    if (entry != null) {
                        toClose.add(entry.connection);
                    }
                }
            }
            for (Connection conn : toClose) {
                closeQuietly(conn);
            }
        }

        @NotNull
        DatabasePoolSnapshot.MysqlPoolStats stats() {
            int idle;
            synchronized (queueLock) {
                idle = idleQueue.size();
            }
            List<String> owners;
            int leaseCount;
            synchronized (leaseLock) {
                leaseCount = leases.size();
                Set<String> uniqueOwners = new LinkedHashSet<String>();
                for (MysqlLease l : leases) {
                    uniqueOwners.add(l.owner);
                }
                owners = new ArrayList<String>(uniqueOwners);
            }
            return new DatabasePoolSnapshot.MysqlPoolStats(
                    fingerprint.type,
                    fingerprint.displayLabel(),
                    effectivePoolLimit(),
                    Math.max(0, activeCount.get()),
                    idle,
                    leaseCount,
                    owners
            );
        }

        private Connection createRawConnection() throws SQLException {
            if (connectionProviderOverride != null) {
                return connectionProviderOverride.create(baseConfig);
            }
            return DriverManager.getConnection(jdbcUrl, baseConfig.getUsername(), baseConfig.getPassword());
        }
    }

    // ==================== SQLite 按文件隔离串行连接 ====================

    private static final class SqliteLease {
        final SharedSqlitePool pool;
        final String owner;

        SqliteLease(SharedSqlitePool pool, String owner) {
            this.pool = pool;
            this.owner = owner;
        }
    }

    private static final class SharedSqlitePool {
        final String canonicalPath;
        private final DatabaseConfig config;
        @Nullable
        private final ConnectionProvider connectionProviderOverride;

        private final Object sqliteLock = new Object();
        private final Object leaseLock = new Object();
        private final Set<SqliteLease> leases =
                Collections.newSetFromMap(new IdentityHashMap<SqliteLease, Boolean>());

        private volatile boolean closed;
        private String jdbcUrl;
        private Connection connection;

        SharedSqlitePool(
                String canonicalPath,
                DatabaseConfig config,
                @Nullable ConnectionProvider connectionProviderOverride
        ) {
            this.canonicalPath = canonicalPath;
            this.config = config;
            this.connectionProviderOverride = connectionProviderOverride;
        }

        void attachLease(@NotNull SqliteLease lease) {
            synchronized (leaseLock) {
                leases.add(lease);
            }
        }

        boolean detachLease(@NotNull SqliteLease lease) {
            synchronized (leaseLock) {
                leases.remove(lease);
                return leases.isEmpty();
            }
        }

        boolean isClosed() {
            return closed;
        }

        void ensureOpened() throws SQLException {
            synchronized (sqliteLock) {
                if (closed) {
                    throw new SQLException("SQLite database is closed");
                }
                if (connection != null && !connection.isClosed()) {
                    return;
                }
                if (connectionProviderOverride == null) {
                    loadDriver(driverClassFor(DatabaseType.SQLITE));
                    File file = config.getSqliteFile();
                    if (file == null) {
                        throw new SQLException("SQLite file must not be null");
                    }
                    File parent = file.getParentFile();
                    if (parent != null && !parent.exists() && !parent.mkdirs()) {
                        throw new SQLException("Failed to create directory: " + parent.getAbsolutePath());
                    }
                    this.jdbcUrl = "jdbc:sqlite:" + file.getAbsolutePath()
                            + "?busy_timeout=" + config.getBusyTimeoutMs();
                }
                this.connection = openSqliteConnection();
            }
        }

        <T> T withConnection(@NotNull SqlFunction<T> work) throws SQLException {
            synchronized (sqliteLock) {
                if (closed) {
                    throw new SQLException("SQLite database is closed");
                }
                Connection conn = ensureConnectionLocked();
                return work.apply(conn);
            }
        }

        <T> T inTransaction(@NotNull SqlFunction<T> work) throws SQLException {
            synchronized (sqliteLock) {
                if (closed) {
                    throw new SQLException("SQLite database is closed");
                }
                Connection conn = ensureConnectionLocked();
                boolean[] dirty = new boolean[]{false};
                try {
                    return runTransaction(conn, work, dirty);
                } finally {
                    if (dirty[0]) {
                        closeQuietly(conn);
                        if (this.connection == conn) {
                            this.connection = null;
                        }
                    }
                }
            }
        }

        void forceClose() {
            closed = true;
            synchronized (sqliteLock) {
                closeQuietly(connection);
                connection = null;
            }
        }

        @NotNull
        DatabasePoolSnapshot.SqliteStats stats() {
            List<String> owners;
            int leaseCount;
            synchronized (leaseLock) {
                leaseCount = leases.size();
                Set<String> uniqueOwners = new LinkedHashSet<String>();
                for (SqliteLease l : leases) {
                    uniqueOwners.add(l.owner);
                }
                owners = new ArrayList<String>(uniqueOwners);
            }
            boolean isOpen;
            synchronized (sqliteLock) {
                isOpen = !closed && connection != null && !isClosedQuietly(connection);
            }
            return new DatabasePoolSnapshot.SqliteStats(canonicalPath, isOpen, leaseCount, owners);
        }

        private Connection ensureConnectionLocked() throws SQLException {
            if (connection == null || connection.isClosed()) {
                connection = openSqliteConnection();
            }
            return connection;
        }

        private Connection openSqliteConnection() throws SQLException {
            Connection conn = connectionProviderOverride != null
                    ? connectionProviderOverride.create(config)
                    : DriverManager.getConnection(jdbcUrl);
            try (Statement st = conn.createStatement()) {
                st.execute("PRAGMA journal_mode=WAL;");
                st.execute("PRAGMA synchronous=NORMAL;");
                st.execute("PRAGMA foreign_keys=ON;");
            } catch (SQLException ignored) {
            }
            return conn;
        }
    }

    // ==================== 公共 JDBC 辅助方法 ====================

    @NotNull
    static String driverClassFor(@NotNull DatabaseType type) {
        switch (type) {
            case MARIADB:
                return "org.mariadb.jdbc.Driver";
            case MYSQL:
                return "com.mysql.cj.jdbc.Driver";
            case SQLITE:
            default:
                return "org.sqlite.JDBC";
        }
    }

    @NotNull
    static String buildJdbcUrl(@NotNull DatabaseConfig config) {
        String scheme = config.getType() == DatabaseType.MARIADB ? "jdbc:mariadb://" : "jdbc:mysql://";
        String params = config.getParameters();
        return scheme + config.getHost() + ":" + config.getPort() + "/" + config.getDatabase()
                + (params.isEmpty() ? "" : "?" + params);
    }

    private static <T> T runTransaction(
            @NotNull Connection conn,
            @NotNull SqlFunction<T> work,
            @Nullable boolean[] connectionDirty
    ) throws SQLException {
        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            T result = work.apply(conn);
            conn.commit();
            return result;
        } catch (Throwable ex) {
            try {
                conn.rollback();
            } catch (Throwable suppressed) {
                if (connectionDirty != null) {
                    connectionDirty[0] = true;
                }
                ex.addSuppressed(suppressed);
            }
            if (ex instanceof SQLException) {
                throw (SQLException) ex;
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            if (ex instanceof Error) {
                throw (Error) ex;
            }
            throw new SQLException("Transaction failed", ex);
        } finally {
            try {
                conn.setAutoCommit(prevAutoCommit);
            } catch (Throwable resetFailed) {
                if (connectionDirty != null) {
                    connectionDirty[0] = true;
                }
            }
        }
    }

    private static void loadDriver(String className) throws SQLException {
        try {
            Class.forName(className);
        } catch (ClassNotFoundException ex) {
            throw new SQLException("JDBC driver not found: " + className, ex);
        }
    }

    private static boolean isClosedQuietly(@Nullable Connection conn) {
        if (conn == null) {
            return true;
        }
        try {
            return conn.isClosed();
        } catch (SQLException ignored) {
            return true;
        }
    }

    private static boolean isAlive(@Nullable Connection conn) {
        try {
            return conn != null && !conn.isClosed() && conn.isValid(2);
        } catch (SQLException ignored) {
            return false;
        }
    }

    private static void closeQuietly(@Nullable Connection conn) {
        if (conn == null) {
            return;
        }
        try {
            conn.close();
        } catch (SQLException ignored) {
        }
    }
}
