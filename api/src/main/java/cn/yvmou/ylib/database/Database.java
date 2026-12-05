package cn.yvmou.ylib.database;

import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.jetbrains.annotations.NotNull;

import java.sql.SQLException;
import java.util.Objects;
import java.util.concurrent.CompletableFuture;

/**
 * 统一 SQLite / MySQL 数据库访问入口（线程安全，适配 Folia 多区域并发）。
 */
public interface Database extends AutoCloseable {

    @NotNull
    DatabaseType getType();

    default boolean isMysql() {
        return getType() == DatabaseType.MYSQL;
    }

    default boolean isMariaDb() {
        return getType() == DatabaseType.MARIADB;
    }

    /**
     * 是否使用 MySQL 兼容 SQL 方言（{@link DatabaseType#MYSQL} 与 {@link DatabaseType#MARIADB} 均返回 {@code true}）。
     */
    default boolean isMysqlCompatible() {
        return getType().isMysqlCompatible();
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

    /**
     * 通过 {@link UniversalScheduler} 在异步线程执行查询并返回结果 {@link CompletableFuture}。
     */
    @NotNull
    default <T> CompletableFuture<T> supplyAsync(
            @NotNull UniversalScheduler scheduler,
            @NotNull SqlFunction<T> work
    ) {
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(work, "work");
        final CompletableFuture<T> future = new CompletableFuture<T>();
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                try {
                    future.complete(withConnection(work));
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            }
        });
        return future;
    }

    /**
     * 通过 {@link UniversalScheduler} 在异步线程执行无返回值 SQL 操作并返回 {@link CompletableFuture}。
     */
    @NotNull
    default CompletableFuture<Void> runAsync(
            @NotNull UniversalScheduler scheduler,
            @NotNull SqlConsumer work
    ) {
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(work, "work");
        final CompletableFuture<Void> future = new CompletableFuture<Void>();
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                try {
                    execute(work);
                    future.complete(null);
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            }
        });
        return future;
    }

    /**
     * 通过 {@link UniversalScheduler} 在异步线程的事务中执行查询并返回结果 {@link CompletableFuture}。
     */
    @NotNull
    default <T> CompletableFuture<T> supplyInTransactionAsync(
            @NotNull UniversalScheduler scheduler,
            @NotNull SqlFunction<T> work
    ) {
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(work, "work");
        final CompletableFuture<T> future = new CompletableFuture<T>();
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                try {
                    future.complete(inTransaction(work));
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            }
        });
        return future;
    }

    /**
     * 通过 {@link UniversalScheduler} 在异步线程的事务中执行无返回值 SQL 操作并返回 {@link CompletableFuture}。
     */
    @NotNull
    default CompletableFuture<Void> runInTransactionAsync(
            @NotNull UniversalScheduler scheduler,
            @NotNull SqlConsumer work
    ) {
        Objects.requireNonNull(scheduler, "scheduler");
        Objects.requireNonNull(work, "work");
        final CompletableFuture<Void> future = new CompletableFuture<Void>();
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                try {
                    runInTransaction(work);
                    future.complete(null);
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            }
        });
        return future;
    }

    @Override
    void close();
}
