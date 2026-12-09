package cn.yvmou.ylib.database;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 共享数据库连接池的只读运行态快照（供 {@code /ylib status} 与运维监控使用，不含任何密码）。
 */
public final class DatabasePoolSnapshot {

    public static final DatabasePoolSnapshot EMPTY = new DatabasePoolSnapshot(
            10,
            Collections.<MysqlPoolStats>emptyList(),
            Collections.<SqliteStats>emptyList()
    );

    private final int maxPoolSizePerPool;
    private final List<MysqlPoolStats> mysqlPools;
    private final List<SqliteStats> sqliteDatabases;

    public DatabasePoolSnapshot(
            int maxPoolSizePerPool,
            @NotNull List<MysqlPoolStats> mysqlPools,
            @NotNull List<SqliteStats> sqliteDatabases
    ) {
        this.maxPoolSizePerPool = maxPoolSizePerPool;
        this.mysqlPools = Collections.unmodifiableList(new ArrayList<MysqlPoolStats>(mysqlPools));
        this.sqliteDatabases = Collections.unmodifiableList(new ArrayList<SqliteStats>(sqliteDatabases));
    }

    public int maxPoolSizePerPool() {
        return maxPoolSizePerPool;
    }

    @NotNull
    public List<MysqlPoolStats> mysqlPools() {
        return mysqlPools;
    }

    @NotNull
    public List<SqliteStats> sqliteDatabases() {
        return sqliteDatabases;
    }

    public int totalMysqlPools() {
        return mysqlPools.size();
    }

    public int totalActiveMysqlConnections() {
        int sum = 0;
        for (MysqlPoolStats stats : mysqlPools) {
            sum += stats.activeConnections();
        }
        return sum;
    }

    public int totalIdleMysqlConnections() {
        int sum = 0;
        for (MysqlPoolStats stats : mysqlPools) {
            sum += stats.idleConnections();
        }
        return sum;
    }

    public int totalMysqlConnections() {
        int sum = 0;
        for (MysqlPoolStats stats : mysqlPools) {
            sum += stats.totalConnections();
        }
        return sum;
    }

    public int totalSqliteDatabases() {
        return sqliteDatabases.size();
    }

    public static final class MysqlPoolStats {
        private final DatabaseType type;
        private final String fingerprint;
        private final int maxPoolSize;
        private final int activeConnections;
        private final int idleConnections;
        private final int leaseCount;
        private final List<String> attachedPlugins;

        public MysqlPoolStats(
                @NotNull DatabaseType type,
                @NotNull String fingerprint,
                int maxPoolSize,
                int activeConnections,
                int idleConnections,
                int leaseCount,
                @NotNull List<String> attachedPlugins
        ) {
            this.type = type;
            this.fingerprint = fingerprint;
            this.maxPoolSize = maxPoolSize;
            this.activeConnections = activeConnections;
            this.idleConnections = idleConnections;
            this.leaseCount = leaseCount;
            this.attachedPlugins = Collections.unmodifiableList(new ArrayList<String>(attachedPlugins));
        }

        @NotNull
        public DatabaseType type() {
            return type;
        }

        @NotNull
        public String fingerprint() {
            return fingerprint;
        }

        public int maxPoolSize() {
            return maxPoolSize;
        }

        public int activeConnections() {
            return activeConnections;
        }

        public int idleConnections() {
            return idleConnections;
        }

        public int totalConnections() {
            return activeConnections + idleConnections;
        }

        public int leaseCount() {
            return leaseCount;
        }

        @NotNull
        public List<String> attachedPlugins() {
            return attachedPlugins;
        }
    }

    public static final class SqliteStats {
        private final String canonicalPath;
        private final boolean open;
        private final int leaseCount;
        private final List<String> attachedPlugins;

        public SqliteStats(
                @NotNull String canonicalPath,
                boolean open,
                int leaseCount,
                @NotNull List<String> attachedPlugins
        ) {
            this.canonicalPath = canonicalPath;
            this.open = open;
            this.leaseCount = leaseCount;
            this.attachedPlugins = Collections.unmodifiableList(new ArrayList<String>(attachedPlugins));
        }

        @NotNull
        public String canonicalPath() {
            return canonicalPath;
        }

        public boolean open() {
            return open;
        }

        public int leaseCount() {
            return leaseCount;
        }

        @NotNull
        public List<String> attachedPlugins() {
            return attachedPlugins;
        }
    }
}
