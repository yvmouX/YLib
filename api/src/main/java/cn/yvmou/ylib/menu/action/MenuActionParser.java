package cn.yvmou.ylib.menu.action;

import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * YAML 动作与分键位路由解析器及自定义 {@link ActionFactory} 按插件隔离注册表。
 * <p>
 * 支持的 YAML 写法：
 * <ul>
 *   <li>列表写法：{@code actions: [ ... ]}（自动归入 {@code all} 路由）；</li>
 *   <li>分键位 Map：{@code actions: { left: [...], right: [...], shift_left: [...], all: [...] }}；</li>
 *   <li>标准动作 Map：{@code { type: message, text: '&aHi' }}；</li>
 *   <li>简写动作 Map：{@code { message: '&aHi' }} / {@code { delay: 20 }} / {@code { open_menu: shop, args: { tab: vip } }}；</li>
 *   <li>简写字符串：{@code "close"} / {@code "refresh"} / {@code "message: &aHi"} / {@code "delay: 20"} / {@code "[sound] ui.button.click 0.7 1.2"}。</li>
 * </ul>
 */
public final class MenuActionParser {

    private static final Object GLOBAL_KEY = new Object();

    private static final Map<Object, Map<String, ActionFactory>> CUSTOM_FACTORIES =
            new ConcurrentHashMap<Object, Map<String, ActionFactory>>();

    private MenuActionParser() {
    }

    // ---------- 扩展注册与清理 ----------

    /** 按插件注册自定义动作工厂（{@code plugin == null} 为全局默认；{@code factory == null} 移除）。 */
    public static void register(Plugin plugin, String type, ActionFactory factory) {
        String normalized = normalizeType(type);
        if (normalized == null) {
            return;
        }
        Object scope = scopeKey(plugin);
        if (factory == null) {
            Map<String, ActionFactory> byType = CUSTOM_FACTORIES.get(scope);
            if (byType != null) {
                byType.remove(normalized);
            }
            return;
        }
        Map<String, ActionFactory> byType = CUSTOM_FACTORIES.get(scope);
        if (byType == null) {
            Map<String, ActionFactory> created = new ConcurrentHashMap<String, ActionFactory>();
            Map<String, ActionFactory> existing = CUSTOM_FACTORIES.putIfAbsent(scope, created);
            byType = existing == null ? created : existing;
        }
        byType.put(normalized, factory);
    }

    /** 查询指定类型对应的自定义动作工厂（插件作用域优先，回退全局默认）。 */
    public static ActionFactory factory(Plugin plugin, String type) {
        String normalized = normalizeType(type);
        if (normalized == null) {
            return null;
        }
        if (plugin != null) {
            Map<String, ActionFactory> byType = CUSTOM_FACTORIES.get(plugin);
            if (byType != null) {
                ActionFactory found = byType.get(normalized);
                if (found != null) {
                    return found;
                }
            }
        }
        Map<String, ActionFactory> global = CUSTOM_FACTORIES.get(GLOBAL_KEY);
        return global == null ? null : global.get(normalized);
    }

    /** 清理指定插件注册的全部自定义动作工厂。 */
    public static void clear(Plugin plugin) {
        CUSTOM_FACTORIES.remove(scopeKey(plugin));
    }

    /** 清空全部插件与全局自定义动作工厂。 */
    public static void clearAll() {
        CUSTOM_FACTORIES.clear();
    }

    // ---------- 解析入口 ----------

    /**
     * 解析 {@code actions} 配置节点为分键位路由表 {@link ActionRouteMap}。
     * 列表或单个动作简写自动归入 {@code all} 路由；键位 Map 自动拆分到对应键位路由。
     */
    public static ActionRouteMap parseRoutes(Plugin plugin, Object raw) {
        if (raw == null) {
            return ActionRouteMap.EMPTY;
        }
        if (raw instanceof ActionRouteMap) {
            return (ActionRouteMap) raw;
        }
        if (raw instanceof ActionPipeline) {
            return ActionRouteMap.ofAll((ActionPipeline) raw);
        }
        if (raw instanceof MenuAction) {
            return ActionRouteMap.ofAll(ActionPipeline.of((MenuAction) raw));
        }
        if (raw instanceof List || raw instanceof String) {
            return ActionRouteMap.ofAll(parsePipeline(plugin, raw));
        }
        Map<String, Object> map = toNormalizedMap(raw);
        if (map == null || map.isEmpty()) {
            return ActionRouteMap.EMPTY;
        }
        if (map.containsKey("type")) {
            return ActionRouteMap.ofAll(parsePipeline(plugin, map));
        }
        if (looksLikeRouteMap(plugin, map)) {
            ActionRouteMap.Builder builder = ActionRouteMap.builder();
            for (Map.Entry<String, Object> entry : map.entrySet()) {
                String routeKey = ActionRouteMap.normalizeRouteKey(entry.getKey());
                if (routeKey == null) {
                    MenuLog.warn(plugin, "无法识别的动作点击键位 '" + entry.getKey() + "'，已忽略");
                    continue;
                }
                ActionPipeline pipeline = parsePipeline(plugin, entry.getValue());
                if (!pipeline.isEmpty()) {
                    builder.route(routeKey, pipeline);
                }
            }
            return builder.build();
        }
        return ActionRouteMap.ofAll(parsePipeline(plugin, map));
    }

    /**
     * 解析单个动作或动作列表为 {@link ActionPipeline}（用于路由分支、生命周期事件、{@code if}/{@code chance} 子分支）。
     */
    public static ActionPipeline parsePipeline(Plugin plugin, Object raw) {
        if (raw == null) {
            return ActionPipeline.EMPTY;
        }
        if (raw instanceof ActionPipeline) {
            return (ActionPipeline) raw;
        }
        if (raw instanceof MenuAction) {
            return ActionPipeline.of((MenuAction) raw);
        }
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            if (list.isEmpty()) {
                return ActionPipeline.EMPTY;
            }
            List<MenuAction> actions = new ArrayList<MenuAction>(list.size());
            for (Object item : list) {
                MenuAction action = parseAction(plugin, item);
                if (action != null) {
                    actions.add(action);
                }
            }
            return ActionPipeline.of(actions);
        }
        MenuAction single = parseAction(plugin, raw);
        return single == null ? ActionPipeline.EMPTY : ActionPipeline.of(single);
    }

    /**
     * 解析单条动作定义（支持 {@code type: xxx} Map、简写 Map 与简写字符串）。
     * 单条无法识别时记警告并返回 {@code null}，不中断其余动作。
     */
    public static MenuAction parseAction(Plugin plugin, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof MenuAction) {
            return (MenuAction) raw;
        }
        if (raw instanceof String) {
            return parseStringShorthand(plugin, (String) raw);
        }
        Map<String, Object> map = toNormalizedMap(raw);
        if (map == null || map.isEmpty()) {
            return null;
        }

        // 1. 显式 type 字段
        Object explicitType = map.get("type");
        if (explicitType != null) {
            String type = normalizeType(String.valueOf(explicitType));
            return invokeFactory(plugin, type, map, String.valueOf(explicitType));
        }

        // 2. 简写 Map（如 {message: "&aHi"} / {delay: 20, require-open: false} / {open_menu: shop, args: {...}}）
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String candidateType = normalizeType(entry.getKey());
            if (candidateType != null && resolveFactory(plugin, candidateType) != null) {
                Map<String, Object> expanded = new LinkedHashMap<String, Object>();
                expanded.put("type", candidateType);
                Object primaryValue = entry.getValue();
                boolean flattenNested = shouldFlattenNestedMap(candidateType, primaryValue);
                if (flattenNested) {
                    Map<String, Object> nested = toNormalizedMap(primaryValue);
                    if (nested != null) {
                        expanded.putAll(nested);
                    }
                }
                for (Map.Entry<String, Object> other : map.entrySet()) {
                    if (!other.getKey().equals(entry.getKey())) {
                        expanded.put(other.getKey(), other.getValue());
                    }
                }
                if (!flattenNested) {
                    expanded.put(candidateType, primaryValue);
                    if (!expanded.containsKey("value")) {
                        expanded.put("value", primaryValue);
                    }
                }
                return invokeFactory(plugin, candidateType, expanded, entry.getKey());
            }
        }

        MenuLog.warn(plugin, "无法识别的动作配置（缺少 type 或已知动作简写键）: " + map);
        return null;
    }

    // ---------- 内部解析辅助 ----------

    private static MenuAction parseStringShorthand(Plugin plugin, String raw) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String trimmed = raw.trim();

        // 1. 方括号前缀写法："[message] &aHi" / "[close]"
        if (trimmed.startsWith("[")) {
            int endBracket = trimmed.indexOf(']');
            if (endBracket > 1) {
                String typeRaw = trimmed.substring(1, endBracket).trim();
                String type = normalizeType(typeRaw);
                String body = trimmed.substring(endBracket + 1).trim();
                return dispatchShorthand(plugin, type, body, typeRaw);
            }
        }

        // 2. 无参关键字写法："close" / "refresh" / "refresh_title" / "break" / "next_page" / "prev_page"
        String exactType = normalizeType(trimmed);
        if (exactType != null && resolveFactory(plugin, exactType) != null) {
            Map<String, Object> map = new LinkedHashMap<String, Object>(2);
            map.put("type", exactType);
            return invokeFactory(plugin, exactType, map, trimmed);
        }

        // 3. 冒号前缀写法："message: &aHi" / "delay: 20" / "sound: ui.button.click 0.7 1.2"
        int colon = trimmed.indexOf(':');
        if (colon > 0) {
            String typeRaw = trimmed.substring(0, colon).trim();
            String type = normalizeType(typeRaw);
            if (type != null && resolveFactory(plugin, type) != null) {
                String body = trimmed.substring(colon + 1).trim();
                return dispatchShorthand(plugin, type, body, typeRaw);
            }
        }

        MenuLog.warn(plugin, "无法识别的动作简写字符串: '" + raw + "'");
        return null;
    }

    private static MenuAction dispatchShorthand(Plugin plugin, String type, String body, String rawType) {
        Map<String, Object> map = new LinkedHashMap<String, Object>(4);
        map.put("type", type);
        if (body != null && !body.isEmpty()) {
            map.put(type, body);
            map.put("value", body);
        }
        return invokeFactory(plugin, type, map, rawType);
    }

    private static MenuAction invokeFactory(Plugin plugin, String normalizedType,
                                            Map<String, Object> map, String displayType) {
        ActionFactory factory = resolveFactory(plugin, normalizedType);
        if (factory == null) {
            MenuLog.warn(plugin, "未知的动作类型: '" + displayType + "'，已跳过");
            return null;
        }
        try {
            return factory.parse(plugin, map);
        } catch (RuntimeException failure) {
            MenuLog.warn(plugin, "动作 '" + displayType + "' 解析失败: " + failure);
            return null;
        }
    }

    private static ActionFactory resolveFactory(Plugin plugin, String normalizedType) {
        if (normalizedType == null) {
            return null;
        }
        ActionFactory custom = factory(plugin, normalizedType);
        return custom != null ? custom : BuiltinMenuActions.factoryOf(normalizedType);
    }

    private static boolean shouldFlattenNestedMap(String candidateType, Object primaryValue) {
        if (!(primaryValue instanceof Map)) {
            return false;
        }
        if ("if".equals(candidateType) || "condition".equals(candidateType) || "cond".equals(candidateType)) {
            return false;
        }
        if ("give_item".equals(candidateType) || "give".equals(candidateType)) {
            Map<?, ?> m = (Map<?, ?>) primaryValue;
            return m.containsKey("item") || m.containsKey("give_item") || m.containsKey("give-item") || m.containsKey("give");
        }
        return true;
    }

    private static boolean looksLikeRouteMap(Plugin plugin, Map<String, Object> map) {
        boolean hasRouteKey = false;
        for (String key : map.keySet()) {
            String route = ActionRouteMap.normalizeRouteKey(key);
            if (route != null) {
                hasRouteKey = true;
                continue;
            }
            String actionType = normalizeType(key);
            if (actionType != null && resolveFactory(plugin, actionType) != null) {
                return false;
            }
        }
        return hasRouteKey;
    }

    private static Map<String, Object> toNormalizedMap(Object raw) {
        if (raw instanceof ConfigurationSection) {
            return sectionToMap((ConfigurationSection) raw);
        }
        if (raw instanceof Map) {
            return normalizeMap((Map<?, ?>) raw);
        }
        return null;
    }

    private static Map<String, Object> sectionToMap(ConfigurationSection section) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (String key : section.getKeys(false)) {
            map.put(key, normalizeValue(section.get(key)));
        }
        return map;
    }

    private static Map<String, Object> normalizeMap(Map<?, ?> raw) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() != null) {
                map.put(String.valueOf(entry.getKey()), normalizeValue(entry.getValue()));
            }
        }
        return map;
    }

    private static Object normalizeValue(Object val) {
        if (val instanceof ConfigurationSection) {
            return sectionToMap((ConfigurationSection) val);
        }
        if (val instanceof Map) {
            return normalizeMap((Map<?, ?>) val);
        }
        if (val instanceof List) {
            List<?> list = (List<?>) val;
            List<Object> copy = new ArrayList<Object>(list.size());
            for (Object each : list) {
                copy.add(normalizeValue(each));
            }
            return copy;
        }
        return val;
    }

    private static Object scopeKey(Plugin plugin) {
        return plugin == null ? GLOBAL_KEY : plugin;
    }

    private static String normalizeType(String type) {
        if (StringUtil.isBlank(type)) {
            return null;
        }
        return type.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }
}
