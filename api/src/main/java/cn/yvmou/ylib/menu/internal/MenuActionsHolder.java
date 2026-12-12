package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.MenuActions;
import cn.yvmou.ylib.menu.MenuDefinition;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.spi.MenuTextRenderer;
import cn.yvmou.ylib.utils.LegacyCodes;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.NamespacedKey;
import org.bukkit.Registry;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.time.Duration;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按插件隔离的声明式动作持有者，提供开箱即用的默认 {@link MenuActions} 实现、
 * {@link MenuOpener} 钩子注册口以及宿主部分/全量覆写包装。
 * <p>
 * 全部高版本 Paper / Adventure 与 Spigot Bungee Chat API 均在类加载期一次性反射探测并在纯 Spigot 下安全懒加载降级。
 */
public final class MenuActionsHolder {

    /**
     * 按菜单 ID / 名称打开菜单的可插拔钩子（由 {@link MenuRegistry} 挂载默认带参打开实现）。
     */
    @FunctionalInterface
    public interface MenuOpener {

        /**
         * 尝试为玩家打开目标菜单。
         *
         * @return 命中并触发打开返回 {@code true}；未找到菜单返回 {@code false}
         */
        boolean open(Plugin plugin, Player viewer, String menuId, Map<String, String> args);
    }

    private static final Map<Plugin, MenuActions> ACTIONS =
            new ConcurrentHashMap<Plugin, MenuActions>();

    private static volatile MenuOpener menuOpener;

    // ---------- 类加载期一次性反射探测（零直接 Adventure 字节码依赖） ----------

    private static final Class<?> COMPONENT_CLASS = findClass("net.kyori.adventure.text.Component");
    private static final Class<?> ADVENTURE_TITLE_CLASS = findClass("net.kyori.adventure.title.Title");

    private static final Method PLAYER_SEND_MESSAGE_COMPONENT = COMPONENT_CLASS == null
            ? null : findMethod(Player.class, "sendMessage", COMPONENT_CLASS);
    private static final Method PLAYER_SEND_ACTIONBAR_COMPONENT = COMPONENT_CLASS == null
            ? null : findMethod(Player.class, "sendActionBar", COMPONENT_CLASS);
    private static final Method PLAYER_SEND_ACTIONBAR_STRING =
            findMethod(Player.class, "sendActionBar", String.class);
    private static final Method PLAYER_SHOW_TITLE = ADVENTURE_TITLE_CLASS == null
            ? null : findMethod(Player.class, "showTitle", ADVENTURE_TITLE_CLASS);

    private static final boolean ADVENTURE_TITLE_AVAILABLE =
            COMPONENT_CLASS != null && ADVENTURE_TITLE_CLASS != null && PLAYER_SHOW_TITLE != null;

    // Spigot Bungee Chat API 反射探测（纯 CraftBukkit / 无 bungee-chat 时平滑跳过）
    private static final Class<?> CHAT_MESSAGE_TYPE_CLASS = findClass("net.md_5.bungee.api.ChatMessageType");
    private static final Object CHAT_MESSAGE_TYPE_ACTION_BAR = resolveEnumConstant(CHAT_MESSAGE_TYPE_CLASS, "ACTION_BAR");
    private static final Class<?> BASE_COMPONENT_ARRAY_CLASS = findClass("[Lnet.md_5.bungee.api.chat.BaseComponent;");
    private static final Class<?> TEXT_COMPONENT_CLASS = findClass("net.md_5.bungee.api.chat.TextComponent");
    private static final Method TEXT_COMPONENT_FROM_LEGACY = TEXT_COMPONENT_CLASS == null
            ? null : findMethod(TEXT_COMPONENT_CLASS, "fromLegacyText", String.class);
    private static final Method PLAYER_SPIGOT = findMethod(Player.class, "spigot");
    private static final Method SPIGOT_SEND_MESSAGE = (PLAYER_SPIGOT == null
            || CHAT_MESSAGE_TYPE_CLASS == null || BASE_COMPONENT_ARRAY_CLASS == null)
            ? null : findMethod(PLAYER_SPIGOT.getReturnType(), "sendMessage",
            CHAT_MESSAGE_TYPE_CLASS, BASE_COMPONENT_ARRAY_CLASS);

    private MenuActionsHolder() {
    }

    /** 注册默认按菜单 ID 打开的钩子（由 {@link MenuRegistry} 在类初始化时挂接）。 */
    public static void registerOpener(MenuOpener opener) {
        menuOpener = opener;
    }

    /** 读取当前已注册的菜单打开钩子；未注册时返回 {@code null}。 */
    public static MenuOpener opener() {
        return menuOpener;
    }

    /**
     * 为指定插件登记宿主动作覆写实现；传 {@code null} 恢复开箱默认实现。
     * <p>
     * 宿主只需覆写关心的方法（例如仅覆写 {@code message} 加前缀，或在 {@code playerCommand} 做权限拦截），
     * 未覆写的其余方法仍自动回落至开箱默认实现。
     */
    public static void set(Plugin plugin, MenuActions implementation) {
        if (plugin == null) {
            return;
        }
        if (implementation == null) {
            ACTIONS.remove(plugin);
        } else {
            ACTIONS.put(plugin, new OverlayMenuActions(implementation, defaultActions(plugin)));
        }
    }

    /** 清理指定插件的宿主动作覆写（不影响全局 {@link MenuOpener}）。 */
    public static void clear(Plugin plugin) {
        if (plugin != null) {
            ACTIONS.remove(plugin);
        }
    }

    /** 清空全部插件的宿主动作覆写（保留静态挂载的 {@link MenuOpener}）。 */
    public static void clearAll() {
        ACTIONS.clear();
    }

    /** 获取指定插件生效的 {@link MenuActions}（有宿主覆写返回覆写包装，否则返回开箱默认实现）。 */
    public static MenuActions get(Plugin plugin) {
        MenuActions current = plugin == null ? null : ACTIONS.get(plugin);
        return current != null ? current : defaultActions(plugin);
    }

    /** 构造指定插件的开箱默认 {@link MenuActions} 实现。 */
    public static MenuActions defaultActions(Plugin plugin) {
        return new DefaultMenuActions(plugin);
    }

    // ---------- 开箱默认实现 ----------

    private static final class DefaultMenuActions implements MenuActions {

        private final Plugin plugin;

        DefaultMenuActions(Plugin plugin) {
            this.plugin = plugin;
        }

        @Override
        public void message(Player viewer, String text) {
            if (viewer == null || text == null) {
                return;
            }
            MenuTextRenderer renderer = MenuSpiRegistry.textRenderer(plugin);
            if (PLAYER_SEND_MESSAGE_COMPONENT != null && COMPONENT_CLASS != null) {
                Object component = safeRenderComponent(renderer, viewer, text);
                if (component != null && COMPONENT_CLASS.isInstance(component)) {
                    if (invokeQuiet(viewer, PLAYER_SEND_MESSAGE_COMPONENT, component)) {
                        return;
                    }
                }
            }
            viewer.sendMessage(safeRenderLegacy(renderer, viewer, text));
        }

        @Override
        public void actionBar(Player viewer, String text) {
            if (viewer == null || text == null) {
                return;
            }
            MenuTextRenderer renderer = MenuSpiRegistry.textRenderer(plugin);
            if (PLAYER_SEND_ACTIONBAR_COMPONENT != null && COMPONENT_CLASS != null) {
                Object component = safeRenderComponent(renderer, viewer, text);
                if (component != null && COMPONENT_CLASS.isInstance(component)) {
                    if (invokeQuiet(viewer, PLAYER_SEND_ACTIONBAR_COMPONENT, component)) {
                        return;
                    }
                }
            }
            String legacy = safeRenderLegacy(renderer, viewer, text);
            if (PLAYER_SEND_ACTIONBAR_STRING != null && invokeQuiet(viewer, PLAYER_SEND_ACTIONBAR_STRING, legacy)) {
                return;
            }
            if (PLAYER_SPIGOT != null && SPIGOT_SEND_MESSAGE != null
                    && CHAT_MESSAGE_TYPE_ACTION_BAR != null && TEXT_COMPONENT_FROM_LEGACY != null) {
                try {
                    Object spigot = PLAYER_SPIGOT.invoke(viewer);
                    if (spigot != null) {
                        Object components = TEXT_COMPONENT_FROM_LEGACY.invoke(null, legacy);
                        SPIGOT_SEND_MESSAGE.invoke(spigot, CHAT_MESSAGE_TYPE_ACTION_BAR, components);
                        return;
                    }
                } catch (Throwable ignored) {
                }
            }
        }

        @Override
        public void title(Player viewer, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
            if (viewer == null) {
                return;
            }
            String safeTitle = title == null ? "" : title;
            String safeSubtitle = subtitle == null ? "" : subtitle;
            int safeFadeIn = Math.max(0, fadeIn);
            int safeStay = Math.max(0, stay);
            int safeFadeOut = Math.max(0, fadeOut);
            MenuTextRenderer renderer = MenuSpiRegistry.textRenderer(plugin);

            if (ADVENTURE_TITLE_AVAILABLE) {
                Object titleComp = safeRenderComponent(renderer, viewer, safeTitle);
                Object subtitleComp = safeRenderComponent(renderer, viewer, safeSubtitle);
                if (titleComp != null && subtitleComp != null
                        && COMPONENT_CLASS.isInstance(titleComp) && COMPONENT_CLASS.isInstance(subtitleComp)) {
                    if (AdventureTitleBridge.show(viewer, titleComp, subtitleComp, safeFadeIn, safeStay, safeFadeOut)) {
                        return;
                    }
                }
            }
            String legacyTitle = safeRenderLegacy(renderer, viewer, safeTitle);
            String legacySubtitle = safeRenderLegacy(renderer, viewer, safeSubtitle);
            viewer.sendTitle(legacyTitle, legacySubtitle, safeFadeIn, safeStay, safeFadeOut);
        }

        @Override
        public void sound(Player viewer, String sound, float volume, float pitch) {
            if (viewer == null || StringUtil.isBlank(sound)) {
                return;
            }
            String trimmed = sound.trim();
            Location location = viewer.getLocation();
            Sound resolved = resolveBukkitSound(trimmed);
            if (resolved != null) {
                viewer.playSound(location, resolved, volume, pitch);
                return;
            }
            viewer.playSound(location, trimmed, volume, pitch);
        }

        @Override
        public void playerCommand(final Player viewer, String command) {
            if (viewer == null) {
                return;
            }
            final String clean = ActionBinder.stripSlash(command);
            if (clean.isEmpty()) {
                return;
            }
            MenuScheduler.runLater(plugin, viewer, new Runnable() {
                @Override
                public void run() {
                    try {
                        viewer.performCommand(clean);
                    } catch (RuntimeException failure) {
                        MenuLog.warn(plugin, "执行 player_command 失败 (/" + clean + "): " + failure);
                    }
                }
            }, 0L);
        }

        @Override
        public void consoleCommand(String command) {
            final String clean = ActionBinder.stripSlash(command);
            if (clean.isEmpty()) {
                return;
            }
            MenuScheduler.runGlobal(plugin, new Runnable() {
                @Override
                public void run() {
                    try {
                        Bukkit.dispatchCommand(Bukkit.getConsoleSender(), clean);
                    } catch (RuntimeException failure) {
                        MenuLog.warn(plugin, "执行 console_command 失败 (" + clean + "): " + failure);
                    }
                }
            });
        }

        @Override
        public void openMenu(Player viewer, String menu) {
            openMenu(viewer, menu, Collections.<String, String>emptyMap());
        }

        @Override
        public void openMenu(Player viewer, String menu, Map<String, String> args) {
            if (viewer == null || StringUtil.isBlank(menu)) {
                return;
            }
            String target = menu.trim();
            Map<String, String> safeArgs = args == null ? Collections.<String, String>emptyMap() : args;
            MenuOpener opener = menuOpener;
            if (opener != null) {
                try {
                    if (opener.open(plugin, viewer, target, safeArgs)) {
                        return;
                    }
                } catch (RuntimeException failure) {
                    MenuLog.warn(plugin, "open_menu 打开 '" + target + "' 失败: " + failure);
                    return;
                }
            }
            // 未挂载自定义 MenuOpener 时回落至 MenuRegistry 按 ID / 简单类名查找
            MenuDefinition definition = MenuRegistry.definitionOf(target);
            if (definition == null) {
                List<MenuDefinition> all = MenuRegistry.definitions();
                for (MenuDefinition candidate : all) {
                    if (candidate.template() != null
                            && target.equals(candidate.template().getClass().getSimpleName())) {
                        definition = candidate;
                        break;
                    }
                }
            }
            if (definition != null) {
                MenuRegistry.open(definition, viewer, safeArgs);
                return;
            }
            MenuLog.warn(plugin, "open_menu 未找到目标菜单: " + target);
        }
    }

    // ---------- 宿主覆写包装（覆写的方法走宿主，未覆写的方法回落默认实现） ----------

    private static final class OverlayMenuActions implements MenuActions {

        private final MenuActions host;
        private final MenuActions fallback;
        private final boolean overridesMessage;
        private final boolean overridesPlayerCommand;
        private final boolean overridesConsoleCommand;
        private final boolean overridesOpenMenu2;
        private final boolean overridesOpenMenu3;
        private final boolean overridesActionBar;
        private final boolean overridesTitle;
        private final boolean overridesSound;

        OverlayMenuActions(MenuActions host, MenuActions fallback) {
            this.host = host;
            this.fallback = fallback;
            Class<?> implClass = host.getClass();
            this.overridesMessage = isOverridden(implClass, "message", Player.class, String.class);
            this.overridesPlayerCommand = isOverridden(implClass, "playerCommand", Player.class, String.class);
            this.overridesConsoleCommand = isOverridden(implClass, "consoleCommand", String.class);
            this.overridesOpenMenu2 = isOverridden(implClass, "openMenu", Player.class, String.class);
            this.overridesOpenMenu3 = isOverridden(implClass, "openMenu", Player.class, String.class, Map.class);
            this.overridesActionBar = isOverridden(implClass, "actionBar", Player.class, String.class);
            this.overridesTitle = isOverridden(implClass, "title",
                    Player.class, String.class, String.class, int.class, int.class, int.class);
            this.overridesSound = isOverridden(implClass, "sound",
                    Player.class, String.class, float.class, float.class);
        }

        private static boolean isOverridden(Class<?> implClass, String name, Class<?>... params) {
            try {
                Method method = implClass.getMethod(name, params);
                return method.getDeclaringClass() != MenuActions.class;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Override
        public void message(Player viewer, String text) {
            if (overridesMessage) {
                host.message(viewer, text);
            } else {
                fallback.message(viewer, text);
            }
        }

        @Override
        public void playerCommand(Player viewer, String command) {
            if (overridesPlayerCommand) {
                host.playerCommand(viewer, command);
            } else {
                fallback.playerCommand(viewer, command);
            }
        }

        @Override
        public void consoleCommand(String command) {
            if (overridesConsoleCommand) {
                host.consoleCommand(command);
            } else {
                fallback.consoleCommand(command);
            }
        }

        @Override
        public void openMenu(Player viewer, String menu) {
            if (overridesOpenMenu2) {
                host.openMenu(viewer, menu);
            } else if (overridesOpenMenu3) {
                host.openMenu(viewer, menu, Collections.<String, String>emptyMap());
            } else {
                fallback.openMenu(viewer, menu);
            }
        }

        @Override
        public void openMenu(Player viewer, String menu, Map<String, String> args) {
            Map<String, String> safeArgs = args == null ? Collections.<String, String>emptyMap() : args;
            if (overridesOpenMenu3) {
                host.openMenu(viewer, menu, safeArgs);
            } else if (overridesOpenMenu2) {
                host.openMenu(viewer, menu);
            } else {
                fallback.openMenu(viewer, menu, safeArgs);
            }
        }

        @Override
        public void actionBar(Player viewer, String text) {
            if (overridesActionBar) {
                host.actionBar(viewer, text);
            } else {
                fallback.actionBar(viewer, text);
            }
        }

        @Override
        public void title(Player viewer, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
            if (overridesTitle) {
                host.title(viewer, title, subtitle, fadeIn, stay, fadeOut);
            } else {
                fallback.title(viewer, title, subtitle, fadeIn, stay, fadeOut);
            }
        }

        @Override
        public void sound(Player viewer, String sound, float volume, float pitch) {
            if (overridesSound) {
                host.sound(viewer, sound, volume, pitch);
            } else {
                fallback.sound(viewer, sound, volume, pitch);
            }
        }
    }

    // ---------- 懒加载 Adventure Title 桥接（纯 Spigot 永不触发加载） ----------

    private static final class AdventureTitleBridge {

        private static boolean show(Player viewer, Object titleComp, Object subtitleComp,
                                    int fadeIn, int stay, int fadeOut) {
            try {
                net.kyori.adventure.text.Component main = (net.kyori.adventure.text.Component) titleComp;
                net.kyori.adventure.text.Component sub = (net.kyori.adventure.text.Component) subtitleComp;
                net.kyori.adventure.title.Title.Times times = net.kyori.adventure.title.Title.Times.times(
                        Duration.ofMillis(fadeIn * 50L),
                        Duration.ofMillis(stay * 50L),
                        Duration.ofMillis(fadeOut * 50L));
                net.kyori.adventure.title.Title adventureTitle =
                        net.kyori.adventure.title.Title.title(main, sub, times);
                PLAYER_SHOW_TITLE.invoke(viewer, adventureTitle);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    // ---------- 内部反射与音效解析辅助 ----------

    private static Sound resolveBukkitSound(String raw) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (trimmed.indexOf(':') >= 0 || trimmed.indexOf('.') >= 0) {
            try {
                NamespacedKey key = lower.indexOf(':') >= 0
                        ? NamespacedKey.fromString(lower)
                        : NamespacedKey.minecraft(lower);
                if (key != null) {
                    Sound fromRegistry = Registry.SOUNDS.get(key);
                    if (fromRegistry != null) {
                        return fromRegistry;
                    }
                }
            } catch (Throwable ignored) {
            }
            return null;
        }
        String upper = trimmed.toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            return Sound.valueOf(upper);
        } catch (Throwable ignored) {
        }
        try {
            NamespacedKey key = NamespacedKey.minecraft(lower.replace('-', '_'));
            return Registry.SOUNDS.get(key);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static Object safeRenderComponent(MenuTextRenderer renderer, Player viewer, String text) {
        try {
            return renderer.renderComponent(viewer, text);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String safeRenderLegacy(MenuTextRenderer renderer, Player viewer, String text) {
        try {
            String rendered = renderer.renderLegacy(viewer, text);
            if (rendered != null) {
                return rendered;
            }
        } catch (Throwable ignored) {
        }
        return LegacyCodes.toSection(text);
    }

    private static Class<?> findClass(String name) {
        try {
            return Class.forName(name);
        } catch (Throwable missing) {
            return null;
        }
    }

    private static Method findMethod(Class<?> owner, String name, Class<?>... params) {
        if (owner == null) {
            return null;
        }
        try {
            return owner.getMethod(name, params);
        } catch (Throwable missing) {
            return null;
        }
    }

    private static Object resolveEnumConstant(Class<?> enumClass, String name) {
        if (enumClass == null || !enumClass.isEnum()) {
            return null;
        }
        Object[] constants = enumClass.getEnumConstants();
        if (constants == null) {
            return null;
        }
        for (Object constant : constants) {
            if (constant instanceof Enum && name.equals(((Enum<?>) constant).name())) {
                return constant;
            }
        }
        return null;
    }

    private static boolean invokeQuiet(Object target, Method method, Object... args) {
        try {
            method.invoke(target, args);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
