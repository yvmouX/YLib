package cn.yvmou.ylib.database;

import org.jetbrains.annotations.NotNull;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.TreeMap;

/**
 * 轻量双引擎（SQLite / MySQL）Schema 版本迁移辅助类。
 * <p>
 * 自动维护 {@code {prefix}schema_migrations} 版本表（支持按 {@code namespace} 隔离不同模块的版本线），
 * 按版本号升序执行尚未应用的迁移语句，并自动将 SQL 中的 {@code {prefix}} 占位符替换为 {@link Database#getTablePrefix()}。
 * </p>
 * <pre>{@code
 * SchemaMigration.create("home")
 *     .step(1, "Create homes table",
 *         "CREATE TABLE IF NOT EXISTS {prefix}homes (uuid TEXT, name TEXT, PRIMARY KEY (uuid, name))",
 *         "CREATE TABLE IF NOT EXISTS {prefix}homes (uuid VARCHAR(36), name VARCHAR(64), PRIMARY KEY (uuid, name)) ENGINE=InnoDB DEFAULT CHARSET=utf8mb4")
 *     .migrate(database);
 * }</pre>
 */
public final class SchemaMigration {

    public static final String DEFAULT_NAMESPACE = "default";
    public static final String DEFAULT_VERSION_TABLE = "schema_migrations";

    /**
     * 自定义编程式迁移步骤。
     */
    @FunctionalInterface
    public interface MigrationAction {
        void apply(@NotNull Connection connection, @NotNull DatabaseType type) throws SQLException;
    }

    private final String namespace;
    private String versionTableBase = DEFAULT_VERSION_TABLE;
    private final Map<Integer, Step> steps = new TreeMap<Integer, Step>();

    private SchemaMigration(@NotNull String namespace) {
        if (namespace == null || namespace.trim().isEmpty()) {
            throw new IllegalArgumentException("Migration namespace must not be blank");
        }
        this.namespace = namespace.trim();
    }

    /** 使用默认命名空间 {@code "default"} 创建迁移定义。 */
    @NotNull
    public static SchemaMigration create() {
        return new SchemaMigration(DEFAULT_NAMESPACE);
    }

    /** 使用指定命名空间创建迁移定义（推荐多模块插件为每个模块传入模块 ID）。 */
    @NotNull
    public static SchemaMigration create(@NotNull String namespace) {
        return new SchemaMigration(namespace);
    }

    /** 自定义版本记录表的基础名（最终仍会拼接 {@link Database#getTablePrefix()}）。 */
    @NotNull
    public SchemaMigration versionTable(@NotNull String baseTableName) {
        if (baseTableName == null || baseTableName.trim().isEmpty()) {
            throw new IllegalArgumentException("Version table name must not be blank");
        }
        this.versionTableBase = baseTableName.trim();
        return this;
    }

    /** 添加一个 SQLite / MySQL 通用单语句迁移步骤。 */
    @NotNull
    public SchemaMigration step(int version, @NotNull String description, @NotNull String commonSql) {
        Objects.requireNonNull(commonSql, "commonSql");
        return step(version, description, Collections.singletonList(commonSql), Collections.singletonList(commonSql));
    }

    /** 添加一个按方言区分单语句的双引擎迁移步骤。 */
    @NotNull
    public SchemaMigration step(
            int version,
            @NotNull String description,
            @NotNull String sqliteSql,
            @NotNull String mysqlSql
    ) {
        Objects.requireNonNull(sqliteSql, "sqliteSql");
        Objects.requireNonNull(mysqlSql, "mysqlSql");
        return step(version, description, Collections.singletonList(sqliteSql), Collections.singletonList(mysqlSql));
    }

    /** 添加一个按方言区分多语句（例如建表 + 建索引）的双引擎迁移步骤。 */
    @NotNull
    public SchemaMigration step(
            int version,
            @NotNull String description,
            @NotNull List<String> sqliteStatements,
            @NotNull List<String> mysqlStatements
    ) {
        if (version <= 0) {
            throw new IllegalArgumentException("Migration version must be > 0, got: " + version);
        }
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(sqliteStatements, "sqliteStatements");
        Objects.requireNonNull(mysqlStatements, "mysqlStatements");
        if (steps.containsKey(version)) {
            throw new IllegalArgumentException("Duplicate migration version: " + version);
        }
        final List<String> sqliteCopy = new ArrayList<String>(sqliteStatements);
        final List<String> mysqlCopy = new ArrayList<String>(mysqlStatements);
        steps.put(version, new Step(version, description, new InternalAction() {
            @Override
            public void apply(@NotNull Connection conn, @NotNull Database db) throws SQLException {
                List<String> list = db.isMysqlCompatible() ? mysqlCopy : sqliteCopy;
                String prefix = db.getTablePrefix();
                try (Statement st = conn.createStatement()) {
                    for (String sql : list) {
                        if (sql != null && !sql.trim().isEmpty()) {
                            st.execute(sql.replace("{prefix}", prefix));
                        }
                    }
                }
            }
        }));
        return this;
    }

    /** 添加一个自定义编程式迁移步骤。 */
    @NotNull
    public SchemaMigration step(int version, @NotNull String description, @NotNull final MigrationAction action) {
        if (version <= 0) {
            throw new IllegalArgumentException("Migration version must be > 0, got: " + version);
        }
        Objects.requireNonNull(description, "description");
        Objects.requireNonNull(action, "action");
        if (steps.containsKey(version)) {
            throw new IllegalArgumentException("Duplicate migration version: " + version);
        }
        steps.put(version, new Step(version, description, new InternalAction() {
            @Override
            public void apply(@NotNull Connection conn, @NotNull Database db) throws SQLException {
                action.apply(conn, db.getType());
            }
        }));
        return this;
    }

    /**
     * 查询当前命名空间已应用的最高版本号；若尚未应用任何迁移则返回 {@code 0}。
     */
    public int getCurrentVersion(@NotNull Database database) throws SQLException {
        Objects.requireNonNull(database, "database");
        final String table = database.table(versionTableBase);
        ensureVersionTable(database, table);
        return database.withConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT COALESCE(MAX(version), 0) FROM " + table + " WHERE namespace = ?")) {
                ps.setString(1, namespace);
                try (ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            }
        });
    }

    /**
     * 执行所有尚未应用的迁移步骤（按版本号升序），返回本次新应用的迁移数量。
     */
    public int migrate(@NotNull final Database database) throws SQLException {
        Objects.requireNonNull(database, "database");
        final String table = database.table(versionTableBase);
        ensureVersionTable(database, table);

        Set<Integer> applied = loadAppliedVersions(database, table);
        int appliedCount = 0;

        final String insertSql = database.isMysqlCompatible()
                ? "INSERT IGNORE INTO " + table + " (namespace, version, description, applied_at) VALUES (?, ?, ?, ?)"
                : "INSERT OR IGNORE INTO " + table + " (namespace, version, description, applied_at) VALUES (?, ?, ?, ?)";

        for (final Step step : steps.values()) {
            if (applied.contains(step.version)) {
                continue;
            }
            int inserted = database.inTransaction(conn -> {
                step.action.apply(conn, database);
                try (PreparedStatement ps = conn.prepareStatement(insertSql)) {
                    ps.setString(1, namespace);
                    ps.setInt(2, step.version);
                    ps.setString(3, step.description);
                    ps.setLong(4, System.currentTimeMillis());
                    return ps.executeUpdate();
                }
            });
            if (inserted > 0) {
                appliedCount++;
            }
        }
        return appliedCount;
    }

    @NotNull
    public String getNamespace() {
        return namespace;
    }

    private void ensureVersionTable(@NotNull final Database database, @NotNull final String table) throws SQLException {
        database.execute(conn -> {
            try (Statement st = conn.createStatement()) {
                if (database.isMysqlCompatible()) {
                    st.execute("CREATE TABLE IF NOT EXISTS " + table + " ("
                            + "namespace VARCHAR(64) NOT NULL, "
                            + "version INT NOT NULL, "
                            + "description VARCHAR(255) NOT NULL, "
                            + "applied_at BIGINT NOT NULL, "
                            + "PRIMARY KEY (namespace, version)"
                            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
                } else {
                    st.execute("CREATE TABLE IF NOT EXISTS " + table + " ("
                            + "namespace TEXT NOT NULL, "
                            + "version INTEGER NOT NULL, "
                            + "description TEXT NOT NULL, "
                            + "applied_at INTEGER NOT NULL, "
                            + "PRIMARY KEY (namespace, version)"
                            + ")");
                }
            }
        });
    }

    private Set<Integer> loadAppliedVersions(@NotNull Database database, @NotNull final String table) throws SQLException {
        return database.withConnection(conn -> {
            Set<Integer> set = new HashSet<Integer>();
            try (PreparedStatement ps = conn.prepareStatement(
                    "SELECT version FROM " + table + " WHERE namespace = ?")) {
                ps.setString(1, namespace);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        set.add(rs.getInt(1));
                    }
                }
            }
            return set;
        });
    }

    private interface InternalAction {
        void apply(@NotNull Connection connection, @NotNull Database database) throws SQLException;
    }

    private static final class Step {
        final int version;
        final String description;
        final InternalAction action;

        Step(int version, String description, InternalAction action) {
            this.version = version;
            this.description = description;
            this.action = action;
        }
    }
}
