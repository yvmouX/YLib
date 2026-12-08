package cn.yvmou.ylib.dialog;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * 玩家点击 Dialog 按钮后客户端的默认后续行为。
 * <p>
 * 默认推荐 {@link #NONE} 搭配 {@code pause = false}：在 Dialog 跳转下一个 Dialog 或翻页时不会触发鼠标指针重置回屏幕中央。
 * 注意：Minecraft 协议禁止 {@code pause = true} 与 {@link #NONE} 同时启用。
 * </p>
 */
public enum DialogAfterAction {

    /** 不自动关闭也不锁屏；由服务端回调决定打开新 Dialog 或显式关闭。 */
    NONE,

    /** 点击按钮后客户端立即关闭当前 Dialog。 */
    CLOSE,

    /** 点击按钮后客户端进入等待服务端响应状态。 */
    WAIT_FOR_RESPONSE;

    /**
     * 解析配置中的行为字符串（大小写不敏感，支持 {@code none} / {@code close} / {@code wait_for_response}）。
     */
    @NotNull
    public static DialogAfterAction parse(@Nullable String raw, @NotNull DialogAfterAction fallback) {
        if (raw == null) {
            return fallback;
        }
        String norm = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if (norm.isEmpty()) {
            return fallback;
        }
        if ("none".equals(norm)) {
            return NONE;
        }
        if ("close".equals(norm)) {
            return CLOSE;
        }
        if ("wait_for_response".equals(norm) || "waitforresponse".equals(norm)) {
            return WAIT_FOR_RESPONSE;
        }
        return fallback;
    }
}
