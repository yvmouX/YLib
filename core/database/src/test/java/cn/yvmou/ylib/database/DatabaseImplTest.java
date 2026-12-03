package cn.yvmou.ylib.database;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;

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
}
