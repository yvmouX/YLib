package cn.yvmou.ylib.dialog;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * 原生 Dialog 弹窗类型。
 */
public enum DialogKind {

    /** 多按钮网格弹窗（无主按钮时由后端自动降级为单退出按钮的 {@link #NOTICE}）。 */
    MULTI_ACTION,

    /** 单按钮提示弹窗。 */
    NOTICE,

    /** 双按钮确认弹窗（确认 / 取消）。 */
    CONFIRMATION;

    /**
     * 解析配置中的类型字符串（大小写不敏感，支持 {@code multi_action} / {@code notice} / {@code confirmation}）。
     */
    @NotNull
    public static DialogKind parse(@Nullable String raw, @NotNull DialogKind fallback) {
        if (raw == null) {
            return fallback;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if (norm.isEmpty()) {
            return fallback;
        }
        if ("multi_action".equals(norm) || "multiaction".equals(norm)) {
            return MULTI_ACTION;
        }
        if ("notice".equals(norm)) {
            return NOTICE;
        }
        if ("confirmation".equals(norm) || "confirm".equals(norm)) {
            return CONFIRMATION;
        }
        return fallback;
    }
}
