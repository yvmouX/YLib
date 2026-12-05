package cn.yvmou.ylib.bossbar;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * 跨平台 BossBar 颜色枚举（映射至 Adventure {@code BossBar.Color} 与 Bukkit {@code BarColor}）。
 */
public enum BossBarColor {
    PINK,
    BLUE,
    RED,
    GREEN,
    YELLOW,
    PURPLE,
    WHITE;

    @NotNull
    public static BossBarColor parse(@Nullable String raw, @NotNull BossBarColor fallback) {
        if (raw == null) {
            return fallback;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (norm.isEmpty()) {
            return fallback;
        }
        try {
            return BossBarColor.valueOf(norm);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
