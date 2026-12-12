package cn.yvmou.ylib.menu.spi;

import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.internal.MenuItems;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 菜单系统 6 类 SPI 的按插件隔离注册表（{@code plugin == null} 作为全局默认回退）。
 * <p>
 * 查表顺序始终为「指定插件注册 → 全局默认注册（{@code plugin == null}）→ 内置默认实现」，
 * 卸载插件时调用 {@link #clear(Plugin)} 仅清理该插件条目，绝不影响其他插件。
 */
public final class MenuSpiRegistry {

    /** {@code ConcurrentHashMap} 不接受 {@code null} 键，用哨兵对象表示全局默认作用域。 */
    private static final Object GLOBAL_KEY = new Object();

    private static final Map<Object, Map<String, MenuItemProvider>> ITEM_PROVIDERS =
            new ConcurrentHashMap<Object, Map<String, MenuItemProvider>>();
    private static final Map<Object, MenuPlaceholderResolver> PLACEHOLDER_RESOLVERS =
            new ConcurrentHashMap<Object, MenuPlaceholderResolver>();
    private static final Map<Object, MenuTextRenderer> TEXT_RENDERERS =
            new ConcurrentHashMap<Object, MenuTextRenderer>();
    private static final Map<Object, MenuTitleDecorator> TITLE_DECORATORS =
            new ConcurrentHashMap<Object, MenuTitleDecorator>();
    private static final Map<Object, MenuTitleUpdater> TITLE_UPDATERS =
            new ConcurrentHashMap<Object, MenuTitleUpdater>();
    private static final Map<Object, MenuEconomyProvider> ECONOMY_PROVIDERS =
            new ConcurrentHashMap<Object, MenuEconomyProvider>();

    private MenuSpiRegistry() {
    }

    // ---------- 注册 ----------

    /** 按前缀注册自定义物品提供者（例如 {@code "ce"}、{@code "ia"}、{@code "mm"}）；传 {@code null} 移除。 */
    public static void registerItemProvider(Plugin plugin, String prefix, MenuItemProvider provider) {
        String normalized = normalizePrefix(prefix);
        if (normalized == null) {
            return;
        }
        Object key = scopeKey(plugin);
        if (provider == null) {
            Map<String, MenuItemProvider> byPrefix = ITEM_PROVIDERS.get(key);
            if (byPrefix != null) {
                byPrefix.remove(normalized);
            }
            return;
        }
        Map<String, MenuItemProvider> byPrefix = ITEM_PROVIDERS.get(key);
        if (byPrefix == null) {
            Map<String, MenuItemProvider> created = new ConcurrentHashMap<String, MenuItemProvider>();
            Map<String, MenuItemProvider> existing = ITEM_PROVIDERS.putIfAbsent(key, created);
            byPrefix = existing == null ? created : existing;
        }
        byPrefix.put(normalized, provider);
    }

    /** 注册外部占位符解析器（如 PlaceholderAPI）；传 {@code null} 移除。 */
    public static void registerPlaceholderResolver(Plugin plugin, MenuPlaceholderResolver resolver) {
        putOrRemove(PLACEHOLDER_RESOLVERS, scopeKey(plugin), resolver);
    }

    /** 注册文本渲染器覆盖默认实现；传 {@code null} 移除并恢复默认。 */
    public static void registerTextRenderer(Plugin plugin, MenuTextRenderer renderer) {
        putOrRemove(TEXT_RENDERERS, scopeKey(plugin), renderer);
    }

    /** 注册标题装饰器（位图底板拼接等）；传 {@code null} 移除。 */
    public static void registerTitleDecorator(Plugin plugin, MenuTitleDecorator decorator) {
        putOrRemove(TITLE_DECORATORS, scopeKey(plugin), decorator);
    }

    /** 注册动态标题更新器；传 {@code null} 移除。 */
    public static void registerTitleUpdater(Plugin plugin, MenuTitleUpdater updater) {
        putOrRemove(TITLE_UPDATERS, scopeKey(plugin), updater);
    }

    /** 注册经济提供者；传 {@code null} 移除。 */
    public static void registerEconomyProvider(Plugin plugin, MenuEconomyProvider provider) {
        putOrRemove(ECONOMY_PROVIDERS, scopeKey(plugin), provider);
    }

    // ---------- 查询 ----------

    /** 查找指定前缀的物品提供者（先查插件作用域，再回退全局默认）。 */
    public static MenuItemProvider itemProvider(Plugin plugin, String prefix) {
        String normalized = normalizePrefix(prefix);
        if (normalized == null) {
            return null;
        }
        if (plugin != null) {
            Map<String, MenuItemProvider> byPrefix = ITEM_PROVIDERS.get(plugin);
            if (byPrefix != null) {
                MenuItemProvider provider = byPrefix.get(normalized);
                if (provider != null) {
                    return provider;
                }
            }
        }
        Map<String, MenuItemProvider> global = ITEM_PROVIDERS.get(GLOBAL_KEY);
        return global == null ? null : global.get(normalized);
    }

    /** 查找外部占位符解析器（插件 → 全局默认 → {@code null}）。 */
    public static MenuPlaceholderResolver placeholderResolver(Plugin plugin) {
        return lookup(PLACEHOLDER_RESOLVERS, plugin);
    }

    /** 查找生效的文本渲染器（插件 → 全局默认 → {@link MenuTextRenderer#defaultRenderer()}，永不为 {@code null}）。 */
    public static MenuTextRenderer textRenderer(Plugin plugin) {
        MenuTextRenderer custom = customTextRenderer(plugin);
        return custom != null ? custom : MenuTextRenderer.defaultRenderer();
    }

    /** 查找显式注册的自定义文本渲染器（插件 → 全局默认 → {@code null}）。 */
    public static MenuTextRenderer customTextRenderer(Plugin plugin) {
        return lookup(TEXT_RENDERERS, plugin);
    }

    /** 查找标题装饰器（插件 → 全局默认 → {@code null}）。 */
    public static MenuTitleDecorator titleDecorator(Plugin plugin) {
        return lookup(TITLE_DECORATORS, plugin);
    }

    /** 查找动态标题更新器（插件 → 全局默认 → {@code null}）。 */
    public static MenuTitleUpdater titleUpdater(Plugin plugin) {
        return lookup(TITLE_UPDATERS, plugin);
    }

    /** 查找经济提供者（插件 → 全局默认 → {@code null}）。 */
    public static MenuEconomyProvider economyProvider(Plugin plugin) {
        return lookup(ECONOMY_PROVIDERS, plugin);
    }

    // ---------- 统一能力入口 ----------

    /**
     * 按物品表达式解析为新的 {@link ItemStack}。
     * <p>
     * 支持：
     * <ul>
     *   <li>{@code <prefix>:<id>}：交由已注册的 {@link MenuItemProvider} 解析；</li>
     *   <li>{@code head:<player|uuid|base64|url>} / {@code skull:<...>}：内置原生玩家头颅解析；</li>
     *   <li>{@code vanilla:<material>} / {@code minecraft:<material>} / 原版材质名：解析为原版物品。</li>
     * </ul>
     * 表达式中的占位符在 {@code ctx != null} 时会自动展开。找不到时返回 {@code null}。
     */
    public static ItemStack resolveItem(Plugin plugin, String expr, MenuContext ctx) {
        if (StringUtil.isBlank(expr)) {
            return null;
        }
        String expanded = expandIfNeeded(expr, ctx).trim();
        if (expanded.isEmpty()) {
            return null;
        }
        int colon = expanded.indexOf(':');
        if (colon > 0) {
            String prefix = normalizePrefix(expanded.substring(0, colon));
            String id = expanded.substring(colon + 1).trim();
            MenuItemProvider provider = itemProvider(plugin, prefix);
            if (provider != null) {
                try {
                    ItemStack resolved = provider.resolve(id, ctx);
                    return resolved == null ? null : resolved.clone();
                } catch (RuntimeException failure) {
                    MenuLog.warn(plugin, "自定义物品提供者 '" + prefix + "' 解析 '" + id + "' 失败：" + failure);
                    return null;
                }
            }
            if ("head".equals(prefix) || "skull".equals(prefix)) {
                return MenuItems.resolveHead(id);
            }
            if ("vanilla".equals(prefix) || "minecraft".equals(prefix)) {
                Material material = resolveVanillaMaterial(id);
                return material == null ? null : new ItemStack(material);
            }
            return null;
        }
        Material material = resolveVanillaMaterial(expanded);
        return material == null ? null : new ItemStack(material);
    }

    /**
     * 判断指定物品是否匹配给定物品表达式（支持已注册前缀提供者、内置 {@code head:} 与原版材质）。
     */
    public static boolean matchesItem(Plugin plugin, ItemStack stack, String expr, MenuContext ctx) {
        if (stack == null || stack.getType() == null || stack.getType() == Material.AIR || StringUtil.isBlank(expr)) {
            return false;
        }
        String expanded = expandIfNeeded(expr, ctx).trim();
        if (expanded.isEmpty()) {
            return false;
        }
        int colon = expanded.indexOf(':');
        if (colon > 0) {
            String prefix = normalizePrefix(expanded.substring(0, colon));
            String id = expanded.substring(colon + 1).trim();
            MenuItemProvider provider = itemProvider(plugin, prefix);
            if (provider != null) {
                try {
                    return provider.matches(stack, id, ctx);
                } catch (RuntimeException failure) {
                    MenuLog.warn(plugin, "自定义物品提供者 '" + prefix + "' 匹配 '" + id + "' 失败：" + failure);
                    return false;
                }
            }
            if ("head".equals(prefix) || "skull".equals(prefix)) {
                return MenuItems.matchesHead(stack, id);
            }
            if ("vanilla".equals(prefix) || "minecraft".equals(prefix)) {
                Material material = resolveVanillaMaterial(id);
                return material != null && stack.getType() == material;
            }
            return false;
        }
        Material material = resolveVanillaMaterial(expanded);
        return material != null && stack.getType() == material;
    }

    /**
     * 调用已注册的外部占位符解析器处理文本；未注册或解析异常时原样返回。
     */
    public static String resolvePlaceholders(Plugin plugin, Player viewer, String text, MenuContext ctx) {
        if (text == null || text.isEmpty()) {
            return text;
        }
        MenuPlaceholderResolver resolver = placeholderResolver(plugin);
        if (resolver == null) {
            return text;
        }
        try {
            String resolved = resolver.resolve(viewer, text, ctx);
            return resolved == null ? text : resolved;
        } catch (RuntimeException failure) {
            MenuLog.warn(plugin, "外部占位符解析失败：" + failure);
            return text;
        }
    }

    // ---------- 清理 ----------

    /** 清理指定插件注册的全部 SPI（{@code plugin == null} 时清理全局默认条目）。 */
    public static void clear(Plugin plugin) {
        Object key = scopeKey(plugin);
        ITEM_PROVIDERS.remove(key);
        PLACEHOLDER_RESOLVERS.remove(key);
        TEXT_RENDERERS.remove(key);
        TITLE_DECORATORS.remove(key);
        TITLE_UPDATERS.remove(key);
        ECONOMY_PROVIDERS.remove(key);
    }

    /** 清空全部插件与全局默认 SPI 注册（停机或测试收尾调用）。 */
    public static void clearAll() {
        ITEM_PROVIDERS.clear();
        PLACEHOLDER_RESOLVERS.clear();
        TEXT_RENDERERS.clear();
        TITLE_DECORATORS.clear();
        TITLE_UPDATERS.clear();
        ECONOMY_PROVIDERS.clear();
    }

    // ---------- 内部辅助 ----------

    private static Object scopeKey(Plugin plugin) {
        return plugin == null ? GLOBAL_KEY : plugin;
    }

    private static <T> void putOrRemove(Map<Object, T> map, Object key, T value) {
        if (value == null) {
            map.remove(key);
        } else {
            map.put(key, value);
        }
    }

    private static <T> T lookup(Map<Object, T> map, Plugin plugin) {
        if (plugin != null) {
            T value = map.get(plugin);
            if (value != null) {
                return value;
            }
        }
        return map.get(GLOBAL_KEY);
    }

    private static String normalizePrefix(String prefix) {
        if (prefix == null) {
            return null;
        }
        String trimmed = prefix.trim().toLowerCase(Locale.ROOT);
        while (trimmed.endsWith(":")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1).trim();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String expandIfNeeded(String expr, MenuContext ctx) {
        if (ctx == null || (expr.indexOf('{') < 0 && expr.indexOf('%') < 0)) {
            return expr;
        }
        String resolved = ctx.resolveText(expr);
        return resolved == null ? expr : resolved;
    }

    private static Material resolveVanillaMaterial(String raw) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("minecraft:")) {
            trimmed = trimmed.substring("minecraft:".length()).trim();
        }
        return Items.resolve(trimmed);
    }
}
