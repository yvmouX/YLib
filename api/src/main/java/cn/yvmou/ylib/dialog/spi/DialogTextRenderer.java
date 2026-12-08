package cn.yvmou.ylib.dialog.spi;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 弹窗富文本规整器 SPI。
 * <p>
 * 负责将混合格式文本（MiniMessage 标签、传统 {@code &}/{@code §} 色码、{@code &#RRGGBB}、
 * {@code <#RRGGBB>text</#RRGGBB>} 渐变等）规整为可供后端反序列化的 MiniMessage 字符串，
 * 同时保留第三方自定义未知标签（如 CraftEngine {@code <image:...>}）。
 * </p>
 */
@FunctionalInterface
public interface DialogTextRenderer {

    /**
     * 将输入文本规整为 MiniMessage 语法字符串；输入为 {@code null} 或空串时返回空串。
     */
    @NotNull
    String toMiniMessage(@Nullable String raw);
}
