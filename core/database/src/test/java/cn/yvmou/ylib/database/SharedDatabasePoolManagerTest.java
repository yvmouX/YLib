package cn.yvmou.ylib.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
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
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;

import static org.junit.jupiter.api.Assertions.*;

class SharedDatabasePoolManagerTest {

    @TempDir
    Path tempDir;

    @Test
    void fifteenPluginsShareSingleMysqlPoolWithIndependentTablePrefixesAndRefCountedRelease() throws Exception {
        AtomicInteger createdPhysical = new AtomicInteger();
        AtomicInteger closedPhysical = new AtomicInteger();
        AtomicLong clock = new AtomicLong(1000L);

        SharedDatabasePoolManager manager = new SharedDatabasePoolManager(clock::get, cfg -> {
            int id = createdPhysical.incrementAndGet();
            return stubConnection(id, closedPhysical);
        });
        manager.configure(10, 1, 60_000L);

        List<Database> handles = new ArrayList<Database>();
        for (int i = 0; i < 15; i++) {
            String pluginName = "Plugin" + i;
            DatabaseConfig cfg = DatabaseConfig.mysql("127.0.0.1", 3306, "word_server", "mcuser", "secret")
                    .poolSize(8)
                    .tablePrefix("p" + i + "_")
                    .build();
            Database db = manager.createDatabase(pluginName, cfg, null);
            db.open();
            handles.add(db);
        }

        // 15 个插件全部指向同一指纹 -> 仅 1 个共享池，仅创建 1 条物理连接（惰性复用）
        DatabasePoolSnapshot snap = manager.snapshot();
        assertEquals(1, snap.totalMysqlPools());
        assertEquals(1, createdPhysical.get(), "15 plugins on same fingerprint should share 1 physical probe connection");
        assertEquals(1, snap.totalMysqlConnections());
        assertEquals(0, snap.totalActiveMysqlConnections());
        assertEquals(1, snap.totalIdleMysqlConnections());

        DatabasePoolSnapshot.MysqlPoolStats stats = snap.mysqlPools().get(0);
        assertEquals(15, stats.leaseCount());
        assertEquals(15, stats.attachedPlugins().size());
        assertEquals(8, stats.maxPoolSize());
        assertEquals("127.0.0.1:3306/word_server (user=mcuser)", stats.fingerprint());
        assertFalse(stats.fingerprint().contains("secret"), "Snapshot must never expose passwords");

        // 各插件独立保留自己的 tablePrefix
        assertEquals("p0_users", handles.get(0).table("users"));
        assertEquals("p14_users", handles.get(14).table("users"));

        // 卸载前 14 个插件：每卸载一个仅扣减租约，绝不关闭仍在服务的共享物理连接池
        for (int i = 0; i < 14; i++) {
            handles.get(i).close();
            assertFalse(handles.get(i).isOpen());
            final int idx = i;
            assertThrows(SQLException.class, () -> handles.get(idx).withConnection(Connection::getSchema));
        }

        assertEquals(0, closedPhysical.get(), "Pool must stay open while last plugin still holds a lease");
        assertEquals(1, manager.snapshot().totalMysqlPools());
        assertEquals(1, manager.snapshot().mysqlPools().get(0).leaseCount());
        assertEquals(Arrays.asList("Plugin14"), manager.snapshot().mysqlPools().get(0).attachedPlugins());

        // 最后一个仍在运行的插件照常读写
        assertEquals("conn-1", handles.get(14).withConnection(Connection::getSchema));

        // 卸载最后一个插件 -> 物理连接彻底释放，池从管理器移除
        handles.get(14).close();
        assertEquals(1, closedPhysical.get(), "Physical connection must close when ref-count reaches 0");
        assertEquals(0, manager.snapshot().totalMysqlPools());

        // 模拟插件 /reload 重新打开：可干净重建新池并恢复工作
        handles.get(0).open();
        assertTrue(handles.get(0).isOpen());
        assertEquals(2, createdPhysical.get());
        assertEquals("conn-2", handles.get(0).withConnection(Connection::getSchema));
        handles.get(0).close();
        assertEquals(2, closedPhysical.get());
    }

    @Test
    void sharedPoolEnforcesConfiguredMaxPoolCapAndIdleEviction() throws Exception {
        AtomicInteger createdPhysical = new AtomicInteger();
        AtomicInteger closedPhysical = new AtomicInteger();
        AtomicLong clock = new AtomicLong(10_000L);

        SharedDatabasePoolManager manager = new SharedDatabasePoolManager(clock::get, cfg -> {
            int id = createdPhysical.incrementAndGet();
            return stubConnection(id, closedPhysical);
        });
        // 全局上限收紧为 3（即便业务插件自己配了 poolSize=8，也不允许超过 3）
        manager.configure(3, 1, 5_000L);

        Database dbA = manager.createDatabase("YForge",
                DatabaseConfig.mysql("db.internal", 3306, "shared", "app", "pw")
                        .poolSize(8)
                        .borrowTimeoutMs(200L)
                        .build(), null);
        Database dbB = manager.createDatabase("YShop",
                DatabaseConfig.mysql("DB.INTERNAL", 3306, "shared", "app", "pw")
                        .poolSize(6)
                        .borrowTimeoutMs(200L)
                        .build(), null);
        dbA.open();
        dbB.open();

        assertEquals(1, manager.snapshot().totalMysqlPools(), "Host matching must be case-insensitive");
        assertEquals(3, manager.snapshot().mysqlPools().get(0).maxPoolSize());

        // 3 个并发借出打满全局上限，第 4 个超时
        CountDownLatch entered = new CountDownLatch(3);
        CountDownLatch release = new CountDownLatch(1);
        ExecutorService exec = Executors.newFixedThreadPool(4);
        try {
            List<Future<String>> futures = new ArrayList<Future<String>>();
            for (int i = 0; i < 3; i++) {
                final Database target = (i % 2 == 0) ? dbA : dbB;
                futures.add(exec.submit(() -> target.withConnection(conn -> {
                    entered.countDown();
                    try {
                        release.await(5, TimeUnit.SECONDS);
                    } catch (InterruptedException e) {
                        Thread.currentThread().interrupt();
                    }
                    return conn.getSchema();
                })));
            }
            assertTrue(entered.await(5, TimeUnit.SECONDS));
            assertEquals(3, manager.snapshot().totalActiveMysqlConnections());

            SQLException timeout = assertThrows(SQLException.class, () -> dbB.withConnection(Connection::getSchema));
            assertTrue(timeout.getMessage().contains("Timed out"), timeout.getMessage());

            release.countDown();
            for (Future<String> f : futures) {
                f.get(5, TimeUnit.SECONDS);
            }
        } finally {
            exec.shutdownNow();
        }

        assertEquals(3, createdPhysical.get());
        assertEquals(3, manager.snapshot().totalIdleMysqlConnections());

        // 推进时钟超过 idleTimeoutMs (5000ms)，再次借还触发驱逐：只保留 minIdle=1 条热连接
        clock.addAndGet(6_000L);
        dbA.withConnection(Connection::getSchema);
        assertEquals(1, manager.snapshot().totalIdleMysqlConnections());
        assertEquals(2, closedPhysical.get());

        manager.shutdownAll();
        assertEquals(3, closedPhysical.get());
        assertEquals(0, manager.snapshot().totalMysqlPools());
    }

    @Test
    void distinctFingerprintsAndEnginesRemainIsolated() throws Exception {
        AtomicInteger created = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        SharedDatabasePoolManager manager = new SharedDatabasePoolManager(System::currentTimeMillis,
                cfg -> stubConnection(created.incrementAndGet(), closed));

        Database mysql1 = manager.createDatabase("A",
                DatabaseConfig.mysql("127.0.0.1", 3306, "db1", "u1", "p").build(), null);
        Database mysql2 = manager.createDatabase("B",
                DatabaseConfig.mysql("127.0.0.1", 3306, "db2", "u1", "p").build(), null);
        Database mariadb1 = manager.createDatabase("C",
                DatabaseConfig.mariadb("127.0.0.1", 3306, "db1", "u1", "p").build(), null);

        mysql1.open();
        mysql2.open();
        mariadb1.open();

        assertEquals(3, manager.snapshot().totalMysqlPools());
        assertEquals(3, created.get());

        mysql1.close();
        assertEquals(2, manager.snapshot().totalMysqlPools());
        assertEquals(1, closed.get());
        assertTrue(mysql2.isOpen());
        assertTrue(mariadb1.isOpen());

        manager.shutdownAll();
        assertEquals(3, closed.get());
    }

    @Test
    void sqliteKeepsDistinctFilesIsolatedAndDeduplicatesCanonicalPath() throws Exception {
        SharedDatabasePoolManager manager = new SharedDatabasePoolManager();

        File fileA = tempDir.resolve("pluginA.db").toFile();
        File fileAAlias = new File(tempDir.toFile(), "sub/../pluginA.db");
        File fileB = tempDir.resolve("pluginB.db").toFile();

        Database dbA1 = manager.createDatabase("PluginA1",
                DatabaseConfig.sqlite(fileA).tablePrefix("a1_").build(), null);
        Database dbA2 = manager.createDatabase("PluginA2",
                DatabaseConfig.sqlite(fileAAlias).tablePrefix("a2_").build(), null);
        Database dbB = manager.createDatabase("PluginB",
                DatabaseConfig.sqlite(fileB).tablePrefix("b_").build(), null);

        dbA1.open();
        dbA2.open();
        dbB.open();

        // pluginA.db 与 sub/../pluginA.db 指向同一规范路径 -> 复用同一串行 SQLite 连接；pluginB.db 完全独立
        DatabasePoolSnapshot snap = manager.snapshot();
        assertEquals(2, snap.totalSqliteDatabases());

        dbA1.execute(conn -> {
            try (Statement st = conn.createStatement()) {
                st.execute("CREATE TABLE " + dbA1.table("kv") + " (k TEXT PRIMARY KEY, v TEXT)");
            }
        });
        dbA2.execute(conn -> {
            try (PreparedStatement ps = conn.prepareStatement("INSERT INTO a1_kv (k, v) VALUES ('hello', 'world')")) {
                ps.executeUpdate();
            }
        });

        // 关闭 dbA1 后，dbA2 仍可正常读取（引用计数未归零）
        dbA1.close();
        String val = dbA2.withConnection(conn -> {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT v FROM a1_kv WHERE k = 'hello'")) {
                return rs.next() ? rs.getString(1) : null;
            }
        });
        assertEquals("world", val);

        // dbB 完全隔离，看不到 a1_kv
        assertThrows(SQLException.class, () -> dbB.withConnection(conn -> {
            try (Statement st = conn.createStatement()) {
                return st.executeQuery("SELECT * FROM a1_kv");
            }
        }));

        dbA2.close();
        assertEquals(1, manager.snapshot().totalSqliteDatabases());

        dbB.close();
        assertEquals(0, manager.snapshot().totalSqliteDatabases());
    }

    @Test
    void dirtyOrDeadConnectionOnTransactionFailureIsClosedInsteadOfReturnedToSharedPool() throws Exception {
        AtomicInteger created = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        AtomicBoolean failRollback = new AtomicBoolean(false);
        AtomicBoolean failResetAutoCommit = new AtomicBoolean(false);
        AtomicBoolean connValid = new AtomicBoolean(true);

        SharedDatabasePoolManager manager = new SharedDatabasePoolManager(System::currentTimeMillis, cfg -> {
            int id = created.incrementAndGet();
            return controllableTxConnection(id, closed, failRollback, failResetAutoCommit, connValid);
        });

        DatabaseConfig cfg = DatabaseConfig.mysql("127.0.0.1", 3306, "tx_db", "u", "p")
                .poolSize(4)
                .build();
        Database pluginA = manager.createDatabase("PluginA", cfg, null);
        Database pluginB = manager.createDatabase("PluginB", cfg, null);
        pluginA.open();
        pluginB.open();
        assertEquals(1, created.get());
        assertEquals(1, manager.snapshot().totalIdleMysqlConnections());

        // 1. 事务抛 RuntimeException 且 rollback() 失败 -> 连接必须关闭而非归还池中
        failRollback.set(true);
        assertThrows(IllegalStateException.class, () -> pluginA.inTransaction(conn -> {
            throw new IllegalStateException("business runtime failure");
        }));
        assertEquals(1, closed.get(), "Connection whose rollback failed must be closed");
        assertEquals(0, manager.snapshot().totalIdleMysqlConnections(), "Dirty connection must not be pooled");

        // 下一个插件借用获得全新健康连接（conn-2）
        failRollback.set(false);
        assertEquals("conn-2", pluginB.withConnection(Connection::getSchema));
        assertEquals(2, created.get());
        assertEquals(1, manager.snapshot().totalIdleMysqlConnections());

        // 2. 事务成功 commit 但 setAutoCommit(true) 重置失败 -> 停留在 autoCommit=false 的脏连接必须关闭丢弃
        failResetAutoCommit.set(true);
        assertEquals("ok", pluginA.inTransaction(conn -> "ok"));
        assertEquals(2, closed.get(), "Connection whose setAutoCommit reset failed must be closed");
        assertEquals(0, manager.snapshot().totalIdleMysqlConnections(), "autoCommit=false dirty connection must not be pooled");

        // 3. 事务抛 RuntimeException 且底层连接已失效（isValid=false）-> 必须关闭丢弃
        failResetAutoCommit.set(false);
        assertEquals("conn-3", pluginB.withConnection(Connection::getSchema));
        connValid.set(false);
        assertThrows(RuntimeException.class, () -> pluginA.inTransaction(conn -> {
            throw new RuntimeException("boom on dead conn");
        }));
        assertEquals(3, closed.get(), "Dead connection after RuntimeException must be closed");
        assertEquals(0, manager.snapshot().totalIdleMysqlConnections());

        connValid.set(true);
        assertEquals("conn-4", pluginB.withConnection(Connection::getSchema));

        pluginA.close();
        pluginB.close();
    }

    private static Connection controllableTxConnection(
            final int id,
            final AtomicInteger closedCounter,
            final AtomicBoolean failRollback,
            final AtomicBoolean failResetAutoCommit,
            final AtomicBoolean validFlag
    ) {
        final AtomicBoolean closed = new AtomicBoolean(false);
        final AtomicBoolean autoCommit = new AtomicBoolean(true);
        return (Connection) java.lang.reflect.Proxy.newProxyInstance(
                Connection.class.getClassLoader(),
                new Class<?>[]{Connection.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("isClosed".equals(name)) {
                        return closed.get();
                    }
                    if ("close".equals(name)) {
                        if (closed.compareAndSet(false, true)) {
                            closedCounter.incrementAndGet();
                        }
                        return null;
                    }
                    if ("isValid".equals(name)) {
                        return !closed.get() && validFlag.get();
                    }
                    if ("getSchema".equals(name)) {
                        return "conn-" + id;
                    }
                    if ("getAutoCommit".equals(name)) {
                        return autoCommit.get();
                    }
                    if ("setAutoCommit".equals(name)) {
                        boolean target = ((Boolean) args[0]).booleanValue();
                        if (target && failResetAutoCommit.get()) {
                            throw new SQLException("simulated setAutoCommit(true) failure");
                        }
                        autoCommit.set(target);
                        return null;
                    }
                    if ("rollback".equals(name)) {
                        if (failRollback.get()) {
                            throw new SQLException("simulated rollback failure");
                        }
                        return null;
                    }
                    return null;
                });
    }

    private static Connection stubConnection(final int id, final AtomicInteger closedCounter) {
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
                        if (closed.compareAndSet(false, true)) {
                            closedCounter.incrementAndGet();
                        }
                        return null;
                    }
                    if ("isValid".equals(name)) {
                        return !closed.get();
                    }
                    if ("getSchema".equals(name)) {
                        return "conn-" + id;
                    }
                    if ("getAutoCommit".equals(name)) {
                        return Boolean.TRUE;
                    }
                    return null;
                });
    }
}
