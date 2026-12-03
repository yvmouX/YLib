package cn.yvmou.ylib.database;

import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;

/**
 * 统一 SQLite / MySQL 数据库访问入口（线程安全，适配 Folia 多区域并发）。
 */
public interface Database extends AutoCloseable {

    @NotNull
    DatabaseType getType();

    default boolean isMysql() {
        return getType() == DatabaseType.MYSQL;
    }

    default boolean isSqlite() {
        return getType() == DatabaseType.SQLITE;
    }

    @NotNull
    String getTablePrefix();

    /**
     * 拼接表前缀，例如 {@code db.table("bins")} -> {@code "ysb_bins"}。
     */
    @NotNull
    default String table(@NotNull String baseName) {
        return getTablePrefix() + baseName;
    }

    /**
     * 人类可读的连接描述（不含密码，可用于日志打印）。
     */
    @NotNull
    String describe();

    void open() throws SQLException;

    boolean isOpen();

    <T> T withConnection(@NotNull SqlFunction<T> work) throws SQLException;

    default void execute(@NotNull SqlConsumer work) throws SQLException {
        withConnection(conn -> {
            work.accept(conn);
            return null;
        });
    }

    <T> T inTransaction(@NotNull SqlFunction<T> work) throws SQLException;

    default void runInTransaction(@NotNull SqlConsumer work) throws SQLException {
        inTransaction(conn -> {
            work.accept(conn);
            return null;
        });
    }

    @Override
    void close();
}
