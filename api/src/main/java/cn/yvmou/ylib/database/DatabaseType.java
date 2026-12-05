package cn.yvmou.ylib.database;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * 支持的数据库类型。
 */
public enum DatabaseType {
    SQLITE,
    MYSQL,
    MARIADB;

    /**
     * 是否使用 MySQL 兼容方言（{@link #MYSQL} 与 {@link #MARIADB} 均返回 {@code true}）。
     */
    public boolean isMysqlCompatible() {
        return this == MYSQL || this == MARIADB;
    }

    @NotNull
    public static DatabaseType parse(@Nullable String raw, @NotNull DatabaseType fallback) {
        if (raw == null) {
            return fallback;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if ("MYSQL".equals(norm)) {
            return MYSQL;
        }
        if ("MARIADB".equals(norm) || "MARIA".equals(norm)) {
            return MARIADB;
        }
        if ("SQLITE".equals(norm)) {
            return SQLITE;
        }
        return fallback;
    }
}
