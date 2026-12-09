package cn.yvmou.ylib.database;

import cn.yvmou.ylib.scheduler.TestScheduler;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseImplTest {

    @TempDir
    Path tempDir;

    @Test
    void sqliteCrudAndTransactionRollback() throws Exception {
        DatabaseConfig cfg = DatabaseConfig.sqlite(tempDir.resolve("test.db").toFile())
                .tablePrefix("ylib_")
                .build();
        SharedDatabasePoolManager mgr = new SharedDatabasePoolManager();
        try (Database db = mgr.createDatabase("Test", cfg, null)) {
            db.open();
            assertTrue(db.isOpen());
            assertTrue(db.isSqlite());
            assertEquals("ylib_items", db.table("items"));

            db.execute(conn -> {
                try (Statement st = conn.createStatement()) {
                    st.execute("CREATE TABLE " + db.table("items") + " (id TEXT PRIMARY KEY, qty INTEGER NOT NULL)");
                }
            });

            // 事务提交
            db.runInTransaction(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO " + db.table("items") + " (id, qty) VALUES (?, ?)")) {
                    ps.setString(1, "apple");
                    ps.setInt(2, 10);
                    ps.executeUpdate();
                }
            });

            // 事务异常回滚
            assertThrows(SQLException.class, () -> db.runInTransaction(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "UPDATE " + db.table("items") + " SET qty = 999 WHERE id = 'apple'")) {
                    ps.executeUpdate();
                }
                throw new SQLException("simulated error");
            }));

            int qty = db.withConnection(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT qty FROM " + db.table("items") + " WHERE id = 'apple'");
                     ResultSet rs = ps.executeQuery()) {
                    return rs.next() ? rs.getInt(1) : -1;
                }
            });
            assertEquals(10, qty);
        }
    }

    @Test
    void sqliteMultiThreadConcurrentWritesSucceed() throws Exception {
        DatabaseConfig cfg = DatabaseConfig.sqlite(tempDir.resolve("concurrent.db").toFile()).build();
        SharedDatabasePoolManager mgr = new SharedDatabasePoolManager();
        try (Database db = mgr.createDatabase("Test", cfg, null)) {
            db.open();
            db.execute(conn -> {
                try (Statement st = conn.createStatement()) {
                    st.execute("CREATE TABLE kv (k TEXT PRIMARY KEY, v INTEGER NOT NULL)");
                }
            });

            int threads = 8;
            int rowsPerThread = 25;
            ExecutorService pool = Executors.newFixedThreadPool(threads);
            try {
                List<Callable<Void>> tasks = new ArrayList<Callable<Void>>();
                for (int t = 0; t < threads; t++) {
                    final int tid = t;
                    tasks.add(() -> {
                        for (int i = 0; i < rowsPerThread; i++) {
                            final String key = tid + "-" + i;
                            db.execute(conn -> {
                                try (PreparedStatement ps = conn.prepareStatement("INSERT INTO kv (k, v) VALUES (?, ?)")) {
                                    ps.setString(1, key);
                                    ps.setInt(2, tid);
                                    ps.executeUpdate();
                                }
                            });
                        }
                        return null;
                    });
                }
                for (Future<Void> f : pool.invokeAll(tasks)) {
                    f.get();
                }
            } finally {
                pool.shutdownNow();
            }

            int total = db.withConnection(conn -> {
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM kv")) {
                    return rs.next() ? rs.getInt(1) : 0;
                }
            });
            assertEquals(threads * rowsPerThread, total);
        }
    }

    @Test
    void asyncHelpersAndSchemaMigrationWorkOnSqlite() throws Exception {
        DatabaseConfig cfg = DatabaseConfig.sqlite(tempDir.resolve("migration.db").toFile())
                .tablePrefix("yess_")
                .build();
        TestScheduler scheduler = TestScheduler.immediate();

        SharedDatabasePoolManager mgr = new SharedDatabasePoolManager();
        try (Database db = mgr.createDatabase("Test", cfg, null)) {
            db.open();

            // 1. 首次迁移应用 v1 + v2，支持 {prefix} 替换与命名空间隔离
            SchemaMigration coreMigration = SchemaMigration.create("core")
                    .step(1, "Create players table",
                            "CREATE TABLE IF NOT EXISTS {prefix}players (uuid TEXT PRIMARY KEY, name TEXT NOT NULL)",
                            "CREATE TABLE IF NOT EXISTS {prefix}players (uuid VARCHAR(36) PRIMARY KEY, name VARCHAR(32) NOT NULL)")
                    .step(2, "Add playtime column and index",
                            Arrays.asList(
                                    "ALTER TABLE {prefix}players ADD COLUMN playtime INTEGER NOT NULL DEFAULT 0",
                                    "CREATE INDEX IF NOT EXISTS idx_players_name ON {prefix}players (name)"
                            ),
                            Arrays.asList(
                                    "ALTER TABLE {prefix}players ADD COLUMN playtime BIGINT NOT NULL DEFAULT 0",
                                    "CREATE INDEX idx_players_name ON {prefix}players (name)"
                            ));

            assertEquals(0, coreMigration.getCurrentVersion(db));
            assertEquals(2, coreMigration.migrate(db));
            assertEquals(2, coreMigration.getCurrentVersion(db));
            // 幂等重复执行不重复应用
            assertEquals(0, coreMigration.migrate(db));

            // 另一模块命名空间互不干扰
            SchemaMigration homeMigration = SchemaMigration.create("home")
                    .step(1, "Create homes table",
                            "CREATE TABLE IF NOT EXISTS {prefix}homes (uuid TEXT NOT NULL, home_name TEXT NOT NULL, PRIMARY KEY (uuid, home_name))");
            assertEquals(1, homeMigration.migrate(db));
            assertEquals(1, homeMigration.getCurrentVersion(db));
            assertEquals(2, coreMigration.getCurrentVersion(db));

            // 2. 异步写入 / 查询 / 事务封装
            db.runAsync(scheduler, conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO " + db.table("players") + " (uuid, name, playtime) VALUES (?, ?, ?)")) {
                    ps.setString(1, "u-1");
                    ps.setString(2, "Steve");
                    ps.setLong(3, 120L);
                    ps.executeUpdate();
                }
            }).get();

            String playerName = db.supplyAsync(scheduler, conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "SELECT name FROM " + db.table("players") + " WHERE uuid = ?")) {
                    ps.setString(1, "u-1");
                    try (ResultSet rs = ps.executeQuery()) {
                        return rs.next() ? rs.getString(1) : null;
                    }
                }
            }).get();
            assertEquals("Steve", playerName);

            // 异步异常正确透传到 CompletableFuture
            CompletableFuture<Void> failed = db.runAsync(scheduler, conn -> {
                throw new SQLException("boom");
            });
            assertThrows(ExecutionException.class, failed::get);
        }
    }

    @Test
    void mysqlPoolEnforcesSemaphoreConcurrencyLimitAndBorrowTimeout() throws Exception {
        final String memUrl = "jdbc:sqlite:" + tempDir.resolve("mysql_sim.db").toFile().getAbsolutePath();
        Class.forName("org.sqlite.JDBC");

        DatabaseConfig cfg = DatabaseConfig.mysql("127.0.0.1", 3306, "test", "root", "")
                .poolSize(2)
                .borrowTimeoutMs(200L)
                .build();

        final AtomicInteger createdConnections = new AtomicInteger();
        final AtomicInteger activeBorrows = new AtomicInteger();
        final AtomicInteger peakConcurrent = new AtomicInteger();

        SharedDatabasePoolManager mgr = new SharedDatabasePoolManager(System::currentTimeMillis, c -> {
            createdConnections.incrementAndGet();
            return DriverManager.getConnection(memUrl);
        });
        try (Database db = mgr.createDatabase("Test", cfg, null)) {
            db.open();

            // 1. 2 个线程占满全部 2 个许可时，第 3 个线程应在 borrowTimeoutMs 后超时抛出 SQLException
            CountDownLatch holdersEntered = new CountDownLatch(2);
            CountDownLatch releaseHolders = new CountDownLatch(1);
            ExecutorService pool = Executors.newFixedThreadPool(3);
            try {
                Future<Void> h1 = pool.submit(() -> db.withConnection(conn -> {
                    int active = activeBorrows.incrementAndGet();
                    peakConcurrent.accumulateAndGet(active, Math::max);
                    holdersEntered.countDown();
                    try {
                        releaseHolders.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        activeBorrows.decrementAndGet();
                    }
                    return null;
                }));
                Future<Void> h2 = pool.submit(() -> db.withConnection(conn -> {
                    int active = activeBorrows.incrementAndGet();
                    peakConcurrent.accumulateAndGet(active, Math::max);
                    holdersEntered.countDown();
                    try {
                        releaseHolders.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    } finally {
                        activeBorrows.decrementAndGet();
                    }
                    return null;
                }));

                assertTrue(holdersEntered.await(5, TimeUnit.SECONDS));

                SQLException timeoutEx = assertThrows(SQLException.class, () -> db.withConnection(conn -> 1));
                assertTrue(timeoutEx.getMessage().contains("Timed out"), "Expected timeout error, got: " + timeoutEx.getMessage());

                releaseHolders.countDown();
                h1.get(5, TimeUnit.SECONDS);
                h2.get(5, TimeUnit.SECONDS);

                assertEquals(2, peakConcurrent.get());
                assertTrue(createdConnections.get() <= 2, "Pool must never create more than poolSize connections");

                // 归还许可后可继续正常借用
                assertEquals(42, db.withConnection(conn -> 42).intValue());
            } finally {
                pool.shutdownNow();
            }
        }
    }

    @Test
    void schemaMigrationIgnoresDuplicateVersionRowOnConcurrentStartup() throws Exception {
        DatabaseConfig cfg = DatabaseConfig.sqlite(tempDir.resolve("concurrent_mig.db").toFile())
                .tablePrefix("yess_")
                .build();
        SharedDatabasePoolManager mgr = new SharedDatabasePoolManager();
        try (Database db = mgr.createDatabase("Test", cfg, null)) {
            db.open();

            // 模拟多服并发启动：在步骤执行期间另一台服务器已经抢先写入 (namespace, version) 行
            SchemaMigration racing = SchemaMigration.create("concurrent")
                    .step(1, "Simulated race", (conn, type) -> {
                        try (Statement st = conn.createStatement()) {
                            st.execute("CREATE TABLE IF NOT EXISTS yess_race_tbl (id INTEGER PRIMARY KEY)");
                        }
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO yess_schema_migrations (namespace, version, description, applied_at) VALUES (?, ?, ?, ?)")) {
                            ps.setString(1, "concurrent");
                            ps.setInt(2, 1);
                            ps.setString(3, "Inserted by sibling server");
                            ps.setLong(4, System.currentTimeMillis());
                            ps.executeUpdate();
                        }
                    });

            // 使用 INSERT OR IGNORE 不应抛出主键冲突异常，且返回 0（行已由其他服写入）
            assertEquals(0, racing.migrate(db));
            assertEquals(1, racing.getCurrentVersion(db));
        }

        // 同时验证 MySQL 方言路径实际下发的是 INSERT IGNORE INTO
        List<String> preparedSqls = new ArrayList<String>();
        Database fakeMysql = new Database() {
            @Override public DatabaseType getType() { return DatabaseType.MYSQL; }
            @Override public String getTablePrefix() { return "yess_"; }
            @Override public String describe() { return "fake-mysql"; }
            @Override public void open() {}
            @Override public boolean isOpen() { return true; }
            @Override public void close() {}

            @Override
            public <T> T withConnection(SqlFunction<T> work) throws SQLException {
                return work.apply(mockMysqlConn(preparedSqls));
            }

            @Override
            public <T> T inTransaction(SqlFunction<T> work) throws SQLException {
                return work.apply(mockMysqlConn(preparedSqls));
            }
        };

        SchemaMigration mysqlMig = SchemaMigration.create("core")
                .step(1, "Create table", "SELECT 1", "CREATE TABLE IF NOT EXISTS {prefix}demo (id INT PRIMARY KEY)");
        assertEquals(0, mysqlMig.migrate(fakeMysql));
        assertTrue(preparedSqls.stream().anyMatch(sql -> sql.startsWith("INSERT IGNORE INTO yess_schema_migrations")),
                "MySQL migration must use INSERT IGNORE INTO, saw: " + preparedSqls);
    }

    @Test
    void mariadbConfigDriverUrlAndSchemaMigrationDialectWork() throws Exception {
        assertEquals(DatabaseType.MARIADB, DatabaseType.parse("mariadb", DatabaseType.SQLITE));
        assertEquals(DatabaseType.MARIADB, DatabaseType.parse("MariaDB", DatabaseType.SQLITE));
        assertTrue(DatabaseType.MARIADB.isMysqlCompatible());
        assertTrue(DatabaseType.MYSQL.isMysqlCompatible());
        assertFalse(DatabaseType.SQLITE.isMysqlCompatible());

        DatabaseConfig cfg = DatabaseConfig.mariadb("10.0.0.2", 3307, "quests", "admin", "secret")
                .poolSize(6)
                .validationIntervalMs(750L)
                .tablePrefix("pq_")
                .build();

        assertEquals(DatabaseType.MARIADB, cfg.getType());
        assertEquals(750L, cfg.getValidationIntervalMs());
        assertEquals("org.mariadb.jdbc.Driver", SharedDatabasePoolManager.driverClassFor(cfg.getType()));
        assertTrue(SharedDatabasePoolManager.buildJdbcUrl(cfg).startsWith("jdbc:mariadb://10.0.0.2:3307/quests?"));

        Database mariaDb = new SharedDatabasePoolManager().createDatabase("Test", cfg, null);
        assertTrue(mariaDb.isMariaDb());
        assertFalse(mariaDb.isMysql());
        assertTrue(mariaDb.isMysqlCompatible());
        assertEquals("MariaDB 10.0.0.2:3307/quests (shared)", mariaDb.describe());

        // YAML section 解析支持 mariadb 节与 validation-interval-ms
        org.bukkit.configuration.file.YamlConfiguration yaml = new org.bukkit.configuration.file.YamlConfiguration();
        yaml.set("storage.type", "mariadb");
        yaml.set("storage.table-prefix", "pq_");
        yaml.set("storage.mariadb.host", "db.local");
        yaml.set("storage.mariadb.port", 3308);
        yaml.set("storage.mariadb.database", "pqdb");
        yaml.set("storage.mariadb.username", "u");
        yaml.set("storage.mariadb.password", "p");
        yaml.set("storage.mariadb.validation-interval-ms", 1200L);
        DatabaseConfig parsed = DatabaseConfig.fromSection(
                yaml.getConfigurationSection("storage"), tempDir.toFile(), "fallback.db", "def_");
        assertEquals(DatabaseType.MARIADB, parsed.getType());
        assertEquals("db.local", parsed.getHost());
        assertEquals(3308, parsed.getPort());
        assertEquals("pqdb", parsed.getDatabase());
        assertEquals(1200L, parsed.getValidationIntervalMs());

        // SchemaMigration 对 MariaDB 使用 MySQL 兼容方言（INSERT IGNORE）
        List<String> preparedSqls = new ArrayList<String>();
        Database fakeMaria = new Database() {
            @Override public DatabaseType getType() { return DatabaseType.MARIADB; }
            @Override public String getTablePrefix() { return "pq_"; }
            @Override public String describe() { return "fake-mariadb"; }
            @Override public void open() {}
            @Override public boolean isOpen() { return true; }
            @Override public void close() {}
            @Override public <T> T withConnection(SqlFunction<T> work) throws SQLException { return work.apply(mockMysqlConn(preparedSqls)); }
            @Override public <T> T inTransaction(SqlFunction<T> work) throws SQLException { return work.apply(mockMysqlConn(preparedSqls)); }
        };
        SchemaMigration mig = SchemaMigration.create("core")
                .step(1, "Init", "SELECT 1", "CREATE TABLE IF NOT EXISTS {prefix}demo (id INT PRIMARY KEY)");
        assertEquals(0, mig.migrate(fakeMaria));
        assertTrue(preparedSqls.stream().anyMatch(sql -> sql.startsWith("INSERT IGNORE INTO pq_schema_migrations")),
                "MariaDB migration must use INSERT IGNORE INTO, saw: " + preparedSqls);
    }

    @Test
    void pooledConnectionValidationIsThrottledByValidationIntervalMs() throws Exception {
        AtomicLong nowMs = new AtomicLong(1000L);
        AtomicInteger createdCount = new AtomicInteger();
        AtomicInteger isValidCalls = new AtomicInteger();
        AtomicBoolean nextIsValidResult = new AtomicBoolean(true);

        DatabaseConfig cfg = DatabaseConfig.mysql("127.0.0.1", 3306, "test", "root", "")
                .poolSize(2)
                .validationIntervalMs(500L)
                .build();

        SharedDatabasePoolManager mgr = new SharedDatabasePoolManager(nowMs::get, c -> {
            int id = createdCount.incrementAndGet();
            return stubValidatingConnection(id, isValidCalls, nextIsValidResult);
        });
        try (Database db = mgr.createDatabase("Test", cfg, null)) {
            db.open();
            assertEquals(1, createdCount.get());
            assertEquals(0, isValidCalls.get());

            // 在 500ms 节流窗口内多次借出，完全跳过 isValid(2) 网络探活
            nowMs.set(1100L);
            assertEquals("conn-1", db.withConnection(Connection::getSchema));
            nowMs.set(1499L);
            assertEquals("conn-1", db.withConnection(Connection::getSchema));
            assertEquals(0, isValidCalls.get());

            // 达到 500ms 后触发一次 isValid(2) 探活并刷新时间戳
            nowMs.set(1500L);
            assertEquals("conn-1", db.withConnection(Connection::getSchema));
            assertEquals(1, isValidCalls.get());

            // 再次在 500ms 内借出继续跳过
            nowMs.set(1800L);
            assertEquals("conn-1", db.withConnection(Connection::getSchema));
            assertEquals(1, isValidCalls.get());

            // 超过 500ms 且探活失败时自动淘汰死连接并重建新连接
            nextIsValidResult.set(false);
            nowMs.set(2100L);
            assertEquals("conn-2", db.withConnection(Connection::getSchema));
            assertEquals(2, isValidCalls.get());
            assertEquals(2, createdCount.get());
        }

        // validationIntervalMs = 0 表示禁用节流（每次借出均探活）
        isValidCalls.set(0);
        nextIsValidResult.set(true);
        DatabaseConfig alwaysValidateCfg = DatabaseConfig.mariadb("127.0.0.1", 3306, "test", "root", "")
                .poolSize(1)
                .validationIntervalMs(0L)
                .build();
        SharedDatabasePoolManager alwaysMgr = new SharedDatabasePoolManager(nowMs::get,
                c -> stubValidatingConnection(1, isValidCalls, nextIsValidResult));
        try (Database db = alwaysMgr.createDatabase("Test", alwaysValidateCfg, null)) {
            db.open();
            db.withConnection(Connection::getSchema);
            db.withConnection(Connection::getSchema);
            assertEquals(2, isValidCalls.get());
        }
    }

    private static Connection stubValidatingConnection(
            final int id,
            final AtomicInteger isValidCalls,
            final AtomicBoolean validFlag
    ) {
        final AtomicBoolean closed = new AtomicBoolean(false);
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("isClosed".equals(name)) {
                        return closed.get();
                    }
                    if ("close".equals(name)) {
                        closed.set(true);
                        return null;
                    }
                    if ("isValid".equals(name)) {
                        isValidCalls.incrementAndGet();
                        return !closed.get() && validFlag.get();
                    }
                    if ("getSchema".equals(name)) {
                        return "conn-" + id;
                    }
                    return null;
                });
    }

    private static Connection mockMysqlConn(final List<String> preparedSqls) {
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("createStatement".equals(name)) {
                        return java.lang.reflect.Proxy.newProxyInstance(
                                Statement.class.getClassLoader(),
                                new Class<?>[]{Statement.class},
                                (sp, sm, sa) -> "execute".equals(sm.getName()) ? Boolean.TRUE : null);
                    }
                    if ("prepareStatement".equals(name)) {
                        preparedSqls.add(String.valueOf(args[0]));
                        return java.lang.reflect.Proxy.newProxyInstance(
                                PreparedStatement.class.getClassLoader(),
                                new Class<?>[]{PreparedStatement.class},
                                (pp, pm, pa) -> {
                                    if ("executeQuery".equals(pm.getName())) {
                                        return java.lang.reflect.Proxy.newProxyInstance(
                                                ResultSet.class.getClassLoader(),
                                                new Class<?>[]{ResultSet.class},
                                                (rp, rm, ra) -> "next".equals(rm.getName()) ? Boolean.FALSE : 0);
                                    }
                                    if ("executeUpdate".equals(pm.getName())) {
                                        return 0;
                                    }
                                    return null;
                                });
                    }
                    return null;
                });
    }
}
