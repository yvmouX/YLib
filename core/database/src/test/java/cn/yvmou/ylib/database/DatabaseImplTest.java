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
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class DatabaseImplTest {

    @TempDir
    Path tempDir;

    @Test
    void sqliteCrudAndTransactionRollback() throws Exception {
        DatabaseConfig cfg = DatabaseConfig.sqlite(tempDir.resolve("test.db").toFile())
                .tablePrefix("ylib_")
                .build();
        try (Database db = new DatabaseImpl(cfg, null)) {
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
        try (Database db = new DatabaseImpl(cfg, null)) {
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

        try (Database db = new DatabaseImpl(cfg, null)) {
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

        try (DatabaseImpl db = new DatabaseImpl(cfg, null, () -> {
            createdConnections.incrementAndGet();
            return DriverManager.getConnection(memUrl);
        })) {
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
        try (Database db = new DatabaseImpl(cfg, null)) {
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
