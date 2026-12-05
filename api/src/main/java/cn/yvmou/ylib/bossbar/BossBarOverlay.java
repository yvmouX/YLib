package cn.yvmou.ylib.bossbar;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * 跨平台 BossBar 分段样式枚举（映射至 Adventure {@code BossBar.Overlay} 与 Bukkit {@code BarStyle}）。
 */
public enum BossBarOverlay {
    PROGRESS,
    NOTCHED_6,
    NOTCHED_10,
    NOTCHED_12,
    NOTCHED_20;

    @NotNull
    public static BossBarOverlay parse(@Nullable String raw, @NotNull BossBarOverlay fallback) {
        if (raw == null) {
            return fallback;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT);
        if (norm.isEmpty()) {
            return fallback;
        }
        if ("SOLID".equals(norm)) {
            return PROGRESS;
        }
        if ("SEGMENTED_6".equals(norm)) {
            return NOTCHED_6;
        }
        if ("SEGMENTED_10".equals(norm)) {
            return NOTCHED_10;
        }
        if ("SEGMENTED_12".equals(norm)) {
            return NOTCHED_12;
        }
        if ("SEGMENTED_20".equals(norm)) {
            return NOTCHED_20;
        }
        try {
            return BossBarOverlay.valueOf(norm);
        } catch (IllegalArgumentException ignored) {
            return fallback;
        }
    }
}
