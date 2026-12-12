package cn.yvmou.ylib.menu.spi;

import cn.yvmou.ylib.utils.LegacyCodes;
import org.bukkit.entity.Player;

/**
 * 菜单文本渲染 SPI：将原始文案（MiniMessage / {@code &} / {@code §} / {@code &#RRGGBB}）渲染为
 * Adventure {@code Component} 或传统 {@code §} 色码字符串。
 * <p>
 * 内置默认实现通过私有懒加载桥接委托 {@link cn.yvmou.ylib.text.TextRenderer}（自动关闭斜体），
 * 在纯 Spigot 无 Adventure 环境下自动降级到 {@link LegacyCodes}，保证零 {@code NoClassDefFoundError}。
 */
public interface MenuTextRenderer {

    /**
     * 将文本渲染为 Adventure {@code Component}（以 {@link Object} 返回以避免在纯 Spigot 暴露 Adventure 依赖）；
     * 不支持或输入为 {@code null} 时返回 {@code null}。
     */
    Object renderComponent(Player viewer, String text);

    /**
     * 将文本渲染为传统 {@code §} 色码字符串；输入为 {@code null} 时返回 {@code null}。
     */
    String renderLegacy(Player viewer, String text);

    /**
     * 返回内置默认文本渲染器：支持 MiniMessage 与传统 {@code &}/{@code §}/{@code &#RRGGBB} 混排且关闭斜体，
     * 无 Adventure 环境自动退回 {@link LegacyCodes}。
     */
    static MenuTextRenderer defaultRenderer() {
        return DefaultMenuTextRenderer.INSTANCE;
    }
}

/**
 * 默认菜单文本渲染实现：按类加载探测决定是否启用 Adventure 懒加载桥接。
 */
final class DefaultMenuTextRenderer implements MenuTextRenderer {

    static final DefaultMenuTextRenderer INSTANCE = new DefaultMenuTextRenderer();

    private static final boolean MINI_MESSAGE_AVAILABLE = hasClass("net.kyori.adventure.text.Component")
            && hasClass("net.kyori.adventure.text.minimessage.MiniMessage")
            && hasClass("net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer");

    private static final boolean ADVENTURE_LEGACY_AVAILABLE = hasClass("net.kyori.adventure.text.Component")
            && hasClass("net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer");

    private DefaultMenuTextRenderer() {
    }

    @Override
    public Object renderComponent(Player viewer, String text) {
        if (text == null) {
            return null;
        }
        if (MINI_MESSAGE_AVAILABLE) {
            return MiniMessageBridge.parse(text);
        }
        if (ADVENTURE_LEGACY_AVAILABLE) {
            return LegacyAdventureBridge.parse(LegacyCodes.toSection(text));
        }
        return null;
    }

    @Override
    public String renderLegacy(Player viewer, String text) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        if (MINI_MESSAGE_AVAILABLE) {
            return MiniMessageBridge.render(text);
        }
        return LegacyCodes.toSection(text);
    }

    private static boolean hasClass(String name) {
        try {
            Class.forName(name);
            return true;
        } catch (Throwable missing) {
            return false;
        }
    }

    /** 懒加载 MiniMessage 桥接：仅当服务端提供 Adventure + MiniMessage 时才触发类加载。 */
    private static final class MiniMessageBridge {

        private static Object parse(String raw) {
            return cn.yvmou.ylib.text.TextRenderer.parse(raw);
        }

        private static String render(String raw) {
            return cn.yvmou.ylib.text.TextRenderer.render(raw);
        }
    }

    /** 懒加载纯 Legacy Adventure 桥接：仅当服务端有 Adventure 但缺 MiniMessage 时才触发类加载。 */
    private static final class LegacyAdventureBridge {

        private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer LEGACY =
                net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder()
                        .character(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.SECTION_CHAR)
                        .hexColors()
                        .useUnusualXRepeatedCharacterHexFormat()
                        .build();

        private static Object parse(String sectionText) {
            if (sectionText == null || sectionText.isEmpty()) {
                return net.kyori.adventure.text.Component.empty()
                        .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
            }
            return LEGACY.deserialize(sectionText)
                    .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        }
    }
}
