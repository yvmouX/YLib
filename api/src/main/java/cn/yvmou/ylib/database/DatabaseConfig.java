package cn.yvmou.ylib.database;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;

/**
 * 数据库连接配置（不可变，支持 SQLite、MySQL 与 MariaDB）。
 */
public final class DatabaseConfig {

    public static final String DEFAULT_MYSQL_PARAMS =
            "useSSL=false&allowPublicKeyRetrieval=true&characterEncoding=utf8"
                    + "&serverTimezone=UTC&createDatabaseIfNotExist=true&rewriteBatchedStatements=true";

    public static final String DEFAULT_MARIADB_PARAMS =
            "sslMode=disable&characterEncoding=utf8&createDatabaseIfNotExist=true";

    public static final long DEFAULT_VALIDATION_INTERVAL_MS = 500L;

    private final DatabaseType type;
    private final File sqliteFile;
    private final int busyTimeoutMs;
    private final String host;
    private final int port;
    private final String database;
    private final String username;
    private final String password;
    private final String parameters;
    private final int poolSize;
    private final long borrowTimeoutMs;
    private final long validationIntervalMs;
    private final String tablePrefix;

    private DatabaseConfig(Builder b) {
        this.type = b.type;
        this.sqliteFile = b.sqliteFile;
        this.busyTimeoutMs = b.busyTimeoutMs;
        this.host = b.host;
        this.port = b.port;
        this.database = b.database;
        this.username = b.username;
        this.password = b.password;
        this.parameters = b.parameters;
        this.poolSize = b.poolSize;
        this.borrowTimeoutMs = b.borrowTimeoutMs;
        this.validationIntervalMs = b.validationIntervalMs;
        this.tablePrefix = b.tablePrefix;
    }

    @NotNull
    public static Builder sqlite(@NotNull File file) {
        return new Builder(DatabaseType.SQLITE).sqliteFile(file);
    }

    @NotNull
    public static Builder mysql(@NotNull String host, int port, @NotNull String database,
                                @NotNull String username, @NotNull String password) {
        return new Builder(DatabaseType.MYSQL)
                .host(host)
                .port(port)
                .database(database)
                .username(username)
                .password(password);
    }

    @NotNull
    public static Builder mariadb(@NotNull String host, int port, @NotNull String database,
                                  @NotNull String username, @NotNull String password) {
        return new Builder(DatabaseType.MARIADB)
                .host(host)
                .port(port)
                .database(database)
                .username(username)
                .password(password);
    }

    /**
     * 从 Bukkit {@link ConfigurationSection} 快速读取标准 storage 配置节：
     * <pre>
     * storage:
     *   type: sqlite # sqlite / mysql
     *   sqlite-file: "data.db"
     *   table-prefix: ""
     *   mysql:
     *     host: "127.0.0.1"
     *     port: 3306
     *     database: "minecraft"
     *     username: "root"
     *     password: ""
     *     pool-size: 8
     * </pre>
     */
    @NotNull
    public static DatabaseConfig fromSection(@Nullable ConfigurationSection section,
                                             @NotNull File dataFolder,
                                             @NotNull String defaultSqliteName,
                                             @NotNull String defaultPrefix) {
        if (section == null) {
            return sqlite(new File(dataFolder, defaultSqliteName))
                    .tablePrefix(defaultPrefix)
                    .build();
        }
        DatabaseType type = DatabaseType.parse(section.getString("type"), DatabaseType.SQLITE);
        String prefix = section.getString("table-prefix", defaultPrefix);
        String sqliteName = section.getString("sqlite-file", defaultSqliteName);
        int busyTimeout = Math.max(500, section.getInt("busy-timeout-ms", 5000));

        ConfigurationSection poolSec = type == DatabaseType.MARIADB
                ? section.getConfigurationSection("mariadb")
                : section.getConfigurationSection("mysql");
        if (poolSec == null && type == DatabaseType.MARIADB) {
            poolSec = section.getConfigurationSection("mysql");
        }
        String defaultParams = type == DatabaseType.MARIADB ? DEFAULT_MARIADB_PARAMS : DEFAULT_MYSQL_PARAMS;
        String host = poolSec == null ? "127.0.0.1" : poolSec.getString("host", "127.0.0.1");
        int port = poolSec == null ? 3306 : poolSec.getInt("port", 3306);
        String db = poolSec == null ? "minecraft" : poolSec.getString("database", "minecraft");
        String user = poolSec == null ? "root" : poolSec.getString("username", "root");
        String pass = poolSec == null ? "" : poolSec.getString("password", "");
        int pool = poolSec == null ? 8 : Math.max(1, poolSec.getInt("pool-size", 8));
        long borrowTimeout = poolSec == null
                ? 10000L
                : Math.max(100L, poolSec.getLong("borrow-timeout-ms", poolSec.getLong("connection-timeout-ms", 10000L)));
        long validationInterval = poolSec == null
                ? DEFAULT_VALIDATION_INTERVAL_MS
                : Math.max(0L, poolSec.getLong("validation-interval-ms", DEFAULT_VALIDATION_INTERVAL_MS));
        String params = poolSec == null ? defaultParams : poolSec.getString("parameters", defaultParams);

        return new Builder(type)
                .sqliteFile(new File(dataFolder, sqliteName))
                .busyTimeoutMs(busyTimeout)
                .host(host)
                .port(port)
                .database(db)
                .username(user)
                .password(pass)
                .poolSize(pool)
                .borrowTimeoutMs(borrowTimeout)
                .validationIntervalMs(validationInterval)
                .parameters(params)
                .tablePrefix(prefix)
                .build();
    }

    @NotNull
    public DatabaseType getType() {
        return type;
    }

    @Nullable
    public File getSqliteFile() {
        return sqliteFile;
    }

    public int getBusyTimeoutMs() {
        return busyTimeoutMs;
    }

    @NotNull
    public String getHost() {
        return host;
    }

    public int getPort() {
        return port;
    }

    @NotNull
    public String getDatabase() {
        return database;
    }

    @NotNull
    public String getUsername() {
        return username;
    }

    @NotNull
    public String getPassword() {
        return password;
    }

    @NotNull
    public String getParameters() {
        return parameters;
    }

    public int getPoolSize() {
        return poolSize;
    }

    /**
     * MySQL / MariaDB 连接池获取连接的最大等待超时时间（毫秒，默认 10000ms）。
     */
    public long getBorrowTimeoutMs() {
        return borrowTimeoutMs;
    }

    /**
     * MySQL / MariaDB 池化连接借出时的 {@code isValid} 探活节流间隔（毫秒，默认 500ms；{@code 0} 表示每次借出均探活）。
     */
    public long getValidationIntervalMs() {
        return validationIntervalMs;
    }

    @NotNull
    public String getTablePrefix() {
        return tablePrefix;
    }

    public static final class Builder {
        private final DatabaseType type;
        private File sqliteFile;
        private int busyTimeoutMs = 5000;
        private String host = "127.0.0.1";
        private int port = 3306;
        private String database = "minecraft";
        private String username = "root";
        private String password = "";
        private String parameters;
        private int poolSize = 8;
        private long borrowTimeoutMs = 10000L;
        private long validationIntervalMs = DEFAULT_VALIDATION_INTERVAL_MS;
        private String tablePrefix = "";

        public Builder(@NotNull DatabaseType type) {
            this.type = type;
            this.parameters = type == DatabaseType.MARIADB ? DEFAULT_MARIADB_PARAMS : DEFAULT_MYSQL_PARAMS;
        }

        public Builder sqliteFile(@NotNull File file) {
            this.sqliteFile = file;
            return this;
        }

        public Builder busyTimeoutMs(int busyTimeoutMs) {
            this.busyTimeoutMs = Math.max(500, busyTimeoutMs);
            return this;
        }

        public Builder host(@NotNull String host) {
            this.host = host;
            return this;
        }

        public Builder port(int port) {
            this.port = port;
            return this;
        }

        public Builder database(@NotNull String database) {
            this.database = database;
            return this;
        }

        public Builder username(@NotNull String username) {
            this.username = username;
            return this;
        }

        public Builder password(@NotNull String password) {
            this.password = password;
            return this;
        }

        public Builder parameters(@NotNull String parameters) {
            this.parameters = parameters;
            return this;
        }

        public Builder poolSize(int poolSize) {
            this.poolSize = Math.max(1, poolSize);
            return this;
        }

        public Builder borrowTimeoutMs(long borrowTimeoutMs) {
            this.borrowTimeoutMs = Math.max(100L, borrowTimeoutMs);
            return this;
        }

        public Builder validationIntervalMs(long validationIntervalMs) {
            this.validationIntervalMs = Math.max(0L, validationIntervalMs);
            return this;
        }

        public Builder tablePrefix(@Nullable String tablePrefix) {
            this.tablePrefix = tablePrefix == null ? "" : tablePrefix;
            return this;
        }

        @NotNull
        public DatabaseConfig build() {
            return new DatabaseConfig(this);
        }
    }
}
