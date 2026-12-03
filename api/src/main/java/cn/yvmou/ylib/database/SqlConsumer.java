package cn.yvmou.ylib.database;

import org.jetbrains.annotations.NotNull;

import java.sql.Connection;
import java.sql.SQLException;

/**
 * 在数据库连接上执行无返回值操作的回调。
 */
@FunctionalInterface
public interface SqlConsumer {
    void accept(@NotNull Connection connection) throws SQLException;
}
