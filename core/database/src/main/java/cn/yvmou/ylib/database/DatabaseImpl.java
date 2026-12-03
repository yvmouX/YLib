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

/**
 * {@link Database} 的默认实现：
 * <ul>
 *   <li>SQLite：单连接 + WAL + busy_timeout + 同步串行，杜绝多线程 SQLITE_BUSY；</li>
 *   <li>MySQL：轻量连接池 + {@link Connection#isValid(int)} 探活与自动重连。</li>
 * </ul>
 */
public final class DatabaseImpl implements Database {

    private final DatabaseConfig config;
    @Nullable
    private final Logger logger;

    private final Object sqliteLock = new Object();
    private final Deque<Connection> mysqlPool = new ArrayDeque<Connection>();

    private volatile boolean open;
    private String jdbcUrl;
    private Connection sqliteConn;

    public DatabaseImpl(@NotNull DatabaseConfig config, @Nullable Logger logger) {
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
        if (isMysql()) {
            loadDriver("com.mysql.cj.jdbc.Driver");
            String params = config.getParameters();
            this.jdbcUrl = "jdbc:mysql://" + config.getHost() + ":" + config.getPort() + "/" + config.getDatabase()
                    + (params.isEmpty() ? "" : "?" + params);
            // 立即建立并归还一条连接以验证凭据与连通性
            Connection probe = createConnection();
            releaseMysql(probe);
        } else {
            loadDriver("org.sqlite.JDBC");
            File file = config.getSqliteFile();
            if (file == null) {
                throw new SQLException("SQLite file must not be null");
            }
            File parent = file.getParentFile();
            if (parent != null && !parent.exists() && !parent.mkdirs()) {
                throw new SQLException("Failed to create directory: " + parent.getAbsolutePath());
            }
            this.jdbcUrl = "jdbc:sqlite:" + file.getAbsolutePath() + "?busy_timeout=" + config.getBusyTimeoutMs();
            synchronized (sqliteLock) {
                this.sqliteConn = openSqliteConnection();
            }
        }
        this.open = true;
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
        if (isMysql()) {
            Connection conn = borrowMysql();
            boolean broken = false;
            try {
                return work.apply(conn);
            } catch (SQLException ex) {
                broken = !isAlive(conn);
                throw ex;
            } finally {
                if (broken) {
                    closeQuietly(conn);
                } else {
                    releaseMysql(conn);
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
        if (isMysql()) {
            Connection conn = borrowMysql();
            boolean broken = false;
            try {
                return runTransaction(conn, work);
            } catch (SQLException ex) {
                broken = !isAlive(conn);
                throw ex;
            } finally {
                if (broken) {
                    closeQuietly(conn);
                } else {
                    releaseMysql(conn);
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
        synchronized (mysqlPool) {
            while (!mysqlPool.isEmpty()) {
                closeQuietly(mysqlPool.pollFirst());
            }
        }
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

    private Connection borrowMysql() throws SQLException {
        while (true) {
            Connection conn;
            synchronized (mysqlPool) {
                conn = mysqlPool.pollFirst();
            }
            if (conn == null) {
                return createConnection();
            }
            if (isAlive(conn)) {
                return conn;
            }
            closeQuietly(conn);
        }
    }

    private void releaseMysql(Connection conn) {
        if (conn == null) {
            return;
        }
        synchronized (mysqlPool) {
            if (open && mysqlPool.size() < config.getPoolSize()) {
                mysqlPool.addFirst(conn);
                return;
            }
        }
        closeQuietly(conn);
    }

    private Connection createConnection() throws SQLException {
        if (isMysql()) {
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

    private static boolean isAlive(Connection conn) {
        try {
            return conn != null && !conn.isClosed() && conn.isValid(2);
        } catch (SQLException ignored) {
            return false;
        }
    }

    private static void closeQuietly(Connection conn) {
        if (conn == null) {
            return;
        }
        try {
            conn.close();
        } catch (SQLException ignored) {
        }
    }
}
