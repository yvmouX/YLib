package cn.yvmou.ylib.database;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * 支持的数据库类型。
 */
public enum DatabaseType {
    SQLITE,
    MYSQL;

    @NotNull
    public static DatabaseType parse(@Nullable String raw, @NotNull DatabaseType fallback) {
        if (raw == null) {
            return fallback;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if ("MYSQL".equals(norm) || "MARIADB".equals(norm)) {
            return MYSQL;
        }
        if ("SQLITE".equals(norm)) {
            return SQLITE;
        }
        return fallback;
    }
}
