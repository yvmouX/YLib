package cn.yvmou.ylib.database;

import cn.yvmou.ylib.logger.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;

/**
 * {@link Database} 的默认实现：
 * <ul>
 *   <li>SQLite：单连接 + WAL + busy_timeout + 同步串行，杜绝多线程 SQLITE_BUSY；</li>
 *   <li>MySQL / MariaDB：基于公平 {@link Semaphore} 并发上限与获取超时的轻量连接池 + 按 {@code validationIntervalMs} 节流的 {@link Connection#isValid(int)} 探活与自动重连。</li>
 * </ul>
 */
public final class DatabaseImpl implements Database {

    @FunctionalInterface
    interface ConnectionFactory {
        Connection create() throws SQLException;
    }

    private static final class PooledConnection {
        final Connection connection;
        long lastValidatedAtMs;

        PooledConnection(@NotNull Connection connection, long lastValidatedAtMs) {
            this.connection = connection;
            this.lastValidatedAtMs = lastValidatedAtMs;
        }
    }

    private final DatabaseConfig config;
    @Nullable
    private final Logger logger;
    @Nullable
    private final ConnectionFactory connectionFactoryOverride;
    private final LongSupplier clockMs;

    private final Object sqliteLock = new Object();
    private final Deque<PooledConnection> connectionPool = new ArrayDeque<PooledConnection>();
    private final Semaphore poolPermits;

    private volatile boolean open;
    private String jdbcUrl;
    private Connection sqliteConn;

    public DatabaseImpl(@NotNull DatabaseConfig config, @Nullable Logger logger) {
        this(config, logger, null, System::currentTimeMillis);
    }

    DatabaseImpl(@NotNull DatabaseConfig config, @Nullable Logger logger, @Nullable ConnectionFactory connectionFactoryOverride) {
        this(config, logger, connectionFactoryOverride, System::currentTimeMillis);
    }

    DatabaseImpl(
            @NotNull DatabaseConfig config,
            @Nullable Logger logger,
            @Nullable ConnectionFactory connectionFactoryOverride,
            @NotNull LongSupplier clockMs
    ) {
        this.config = config;
        this.logger = logger;
        this.connectionFactoryOverride = connectionFactoryOverride;
        this.clockMs = clockMs;
        this.poolPermits = new Semaphore(config.getPoolSize(), true);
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
            return "MariaDB " + config.getHost() + ":" + config.getPort() + "/" + config.getDatabase();
        }
        if (isMysql()) {
            return "MySQL " + config.getHost() + ":" + config.getPort() + "/" + config.getDatabase();
        }
        File file = config.getSqliteFile();
        return "SQLite " + (file == null ? "<null>" : file.getAbsolutePath());
    }

    @Override
    public void open() throws SQLException {
        if (open) {
            return;
        }
        if (isMysqlCompatible()) {
            if (connectionFactoryOverride == null) {
                loadDriver(driverClassFor(config.getType()));
                this.jdbcUrl = buildJdbcUrl(config);
            }
            // 立即建立并归还一条连接以验证凭据与连通性（受 Semaphore 许可管辖）
            PooledConnection probe = borrowPooled();
            try {
                // 标记 open 为 true 后再归还到连接池，避免 releasePooled 认为未开启而直接关闭探针连接
                this.open = true;
                releasePooled(probe);
            } catch (Throwable ex) {
                this.open = false;
                closeQuietly(probe.connection);
                throw ex;
            } finally {
                poolPermits.release();
            }
        } else {
            if (connectionFactoryOverride == null) {
                loadDriver(driverClassFor(DatabaseType.SQLITE));
                File file = config.getSqliteFile();
                if (file == null) {
                    throw new SQLException("SQLite file must not be null");
                }
                File parent = file.getParentFile();
                if (parent != null && !parent.exists() && !parent.mkdirs()) {
                    throw new SQLException("Failed to create directory: " + parent.getAbsolutePath());
                }
                this.jdbcUrl = "jdbc:sqlite:" + file.getAbsolutePath() + "?busy_timeout=" + config.getBusyTimeoutMs();
            }
            synchronized (sqliteLock) {
                this.sqliteConn = openSqliteConnection();
            }
            this.open = true;
        }
        if (logger != null) {
            logger.info("Database connected: " + describe());
        }
    }

    @Override
    public boolean isOpen() {
        return open;
    }

    @Override
    public <T> T withConnection(@NotNull SqlFunction<T> work) throws SQLException {
        ensureOpen();
        if (isMysqlCompatible()) {
            PooledConnection entry = borrowPooled();
            boolean broken = false;
            try {
                return work.apply(entry.connection);
            } catch (SQLException ex) {
                broken = !isAlive(entry.connection);
                throw ex;
            } finally {
                try {
                    if (broken) {
                        closeQuietly(entry.connection);
                    } else {
                        releasePooled(entry);
                    }
                } finally {
                    poolPermits.release();
                }
            }
        }
        synchronized (sqliteLock) {
            Connection conn = ensureSqliteConnection();
            return work.apply(conn);
        }
    }

    @Override
    public <T> T inTransaction(@NotNull SqlFunction<T> work) throws SQLException {
        ensureOpen();
        if (isMysqlCompatible()) {
            PooledConnection entry = borrowPooled();
            boolean broken = false;
            try {
                return runTransaction(entry.connection, work);
            } catch (SQLException ex) {
                broken = !isAlive(entry.connection);
                throw ex;
            } finally {
                try {
                    if (broken) {
                        closeQuietly(entry.connection);
                    } else {
                        releasePooled(entry);
                    }
                } finally {
                    poolPermits.release();
                }
            }
        }
        synchronized (sqliteLock) {
            Connection conn = ensureSqliteConnection();
            return runTransaction(conn, work);
        }
    }

    private <T> T runTransaction(Connection conn, SqlFunction<T> work) throws SQLException {
        boolean prevAutoCommit = conn.getAutoCommit();
        conn.setAutoCommit(false);
        try {
            T result = work.apply(conn);
            conn.commit();
            return result;
        } catch (Throwable ex) {
            try {
                conn.rollback();
            } catch (SQLException suppressed) {
                ex.addSuppressed(suppressed);
            }
            if (ex instanceof SQLException) {
                throw (SQLException) ex;
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            throw new SQLException("Transaction failed", ex);
        } finally {
            try {
                conn.setAutoCommit(prevAutoCommit);
            } catch (SQLException ignored) {
            }
        }
    }

    @Override
    public void close() {
        open = false;
        synchronized (sqliteLock) {
            closeQuietly(sqliteConn);
            sqliteConn = null;
        }
        synchronized (connectionPool) {
            while (!connectionPool.isEmpty()) {
                PooledConnection entry = connectionPool.pollFirst();
                if (entry != null) {
                    closeQuietly(entry.connection);
                }
            }
        }
    }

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

    private void ensureOpen() throws SQLException {
        if (!open) {
            throw new SQLException("Database is not open");
        }
    }

    private Connection ensureSqliteConnection() throws SQLException {
        if (sqliteConn == null || sqliteConn.isClosed()) {
            sqliteConn = openSqliteConnection();
        }
        return sqliteConn;
    }

    private Connection openSqliteConnection() throws SQLException {
        Connection conn = createConnection();
        try (Statement st = conn.createStatement()) {
            st.execute("PRAGMA journal_mode=WAL;");
            st.execute("PRAGMA synchronous=NORMAL;");
            st.execute("PRAGMA foreign_keys=ON;");
        } catch (SQLException ignored) {
        }
        return conn;
    }

    /**
     * 受 {@link Semaphore} 并发连接上限与超时保护的 MySQL / MariaDB 连接借用。
     * 调用方必须在 {@code finally} 中归还连接并释放一次 {@code poolPermits}。
     */
    private PooledConnection borrowPooled() throws SQLException {
        boolean acquired;
        try {
            acquired = poolPermits.tryAcquire(config.getBorrowTimeoutMs(), TimeUnit.MILLISECONDS);
        } catch (InterruptedException ex) {
            Thread.currentThread().interrupt();
            throw new SQLException("Interrupted while waiting for database connection", ex);
        }
        if (!acquired) {
            throw new SQLException("Timed out after " + config.getBorrowTimeoutMs()
                    + "ms waiting for " + config.getType() + " connection (poolSize=" + config.getPoolSize() + ")");
        }
        try {
            long validationIntervalMs = config.getValidationIntervalMs();
            while (true) {
                PooledConnection entry;
                synchronized (connectionPool) {
                    entry = connectionPool.pollFirst();
                }
                long now = clockMs.getAsLong();
                if (entry == null) {
                    return new PooledConnection(createConnection(), now);
                }
                if (isClosedQuietly(entry.connection)) {
                    closeQuietly(entry.connection);
                    continue;
                }
                if (validationIntervalMs <= 0L || (now - entry.lastValidatedAtMs) >= validationIntervalMs) {
                    if (isAlive(entry.connection)) {
                        entry.lastValidatedAtMs = now;
                        return entry;
                    }
                    closeQuietly(entry.connection);
                    continue;
                }
                return entry;
            }
        } catch (Throwable ex) {
            poolPermits.release();
            if (ex instanceof SQLException) {
                throw (SQLException) ex;
            }
            if (ex instanceof RuntimeException) {
                throw (RuntimeException) ex;
            }
            throw new SQLException("Failed to acquire " + config.getType() + " connection", ex);
        }
    }

    private void releasePooled(@Nullable PooledConnection entry) {
        if (entry == null) {
            return;
        }
        synchronized (connectionPool) {
            if (open && connectionPool.size() < config.getPoolSize()) {
                connectionPool.addFirst(entry);
                return;
            }
        }
        closeQuietly(entry.connection);
    }

    private Connection createConnection() throws SQLException {
        if (connectionFactoryOverride != null) {
            return connectionFactoryOverride.create();
        }
        if (isMysqlCompatible()) {
            return DriverManager.getConnection(jdbcUrl, config.getUsername(), config.getPassword());
        }
        return DriverManager.getConnection(jdbcUrl);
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
