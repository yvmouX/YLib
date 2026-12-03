package cn.yvmou.ylib.database;

import org.jetbrains.annotations.NotNull;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 在数据库连接上执行并返回结果的回调。
 */
@FunctionalInterface
public interface SqlFunction<T> {
    T apply(@NotNull Connection connection) throws SQLException;
}
