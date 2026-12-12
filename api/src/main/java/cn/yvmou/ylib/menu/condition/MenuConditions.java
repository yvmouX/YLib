package cn.yvmou.ylib.menu.condition;

import cn.yvmou.ylib.bedrock.BedrockClients;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.MenuItemSpec;
import cn.yvmou.ylib.menu.MenuSession;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.spi.MenuEconomyProvider;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.GameMode;
import org.bukkit.World;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 菜单条件解析与扩展注册中心（按插件隔离，{@code plugin == null} 为全局默认作用域）。
 * <p>
 * 内置条件：{@code all}（列表默认即 AND）、{@code any}、{@code not}、{@code permission}、
 * {@code compare}/{@code placeholder}、{@code level}/{@code exp}、{@code world}、{@code gamemode}、
 * {@code item}/{@code has_item}、{@code meta}、{@code arg}、{@code bedrock}、
 * {@code money}/{@code economy}、{@code chance}。
 */
public final class MenuConditions {

    private static final Object GLOBAL_KEY = new Object();

    private static final Map<Object, Map<String, ConditionFactory>> FACTORIES =
            new ConcurrentHashMap<Object, Map<String, ConditionFactory>>();

    private static final Map<String, Set<String>> AUX_KEYS = buildAuxKeys();

    private static final Set<String> BUILTIN_TYPES = new HashSet<String>(Arrays.asList(
            "all", "and",
            "any", "or",
            "not",
            "permission", "perm",
            "compare", "placeholder",
            "level", "exp",
            "world",
            "gamemode", "gm",
            "item", "has_item",
            "meta", "arg",
            "bedrock",
            "money", "economy", "balance",
            "chance"
    ));

    private MenuConditions() {
    }

    // ---------- 扩展注册与清理 ----------

    /** 按插件注册自定义条件工厂（{@code plugin == null} 为全局默认；{@code factory == null} 移除）。 */
    public static void register(Plugin plugin, String type, ConditionFactory factory) {
        String normalized = normalizeKey(type);
        if (normalized == null) {
            return;
        }
        Object scope = scopeKey(plugin);
        if (factory == null) {
            Map<String, ConditionFactory> byType = FACTORIES.get(scope);
            if (byType != null) {
                byType.remove(normalized);
            }
            return;
        }
        Map<String, ConditionFactory> byType = FACTORIES.get(scope);
        if (byType == null) {
            Map<String, ConditionFactory> created = new ConcurrentHashMap<String, ConditionFactory>();
            Map<String, ConditionFactory> existing = FACTORIES.putIfAbsent(scope, created);
            byType = existing == null ? created : existing;
        }
        byType.put(normalized, factory);
    }

    /** 查询指定类型对应的自定义条件工厂（插件作用域优先，回退全局默认）。 */
    public static ConditionFactory factory(Plugin plugin, String type) {
        String normalized = normalizeKey(type);
        if (normalized == null) {
            return null;
        }
        if (plugin != null) {
            Map<String, ConditionFactory> byType = FACTORIES.get(plugin);
            if (byType != null) {
                ConditionFactory found = byType.get(normalized);
                if (found != null) {
                    return found;
                }
            }
        }
        Map<String, ConditionFactory> global = FACTORIES.get(GLOBAL_KEY);
        return global == null ? null : global.get(normalized);
    }

    /** 清理指定插件注册的全部自定义条件工厂。 */
    public static void clear(Plugin plugin) {
        FACTORIES.remove(scopeKey(plugin));
    }

    /** 清空全部插件与全局自定义条件工厂。 */
    public static void clearAll() {
        FACTORIES.clear();
    }

    // ---------- 统一解析入口 ----------

    /**
     * 解析 YAML / Java 条件对象：支持 {@link String} 简写、单个 {@link Map}/{@link ConfigurationSection}、
     * 以及条件 {@link List}（列表默认即逻辑与 {@code all}）。
     */
    public static MenuCondition parse(Plugin plugin, Object raw) {
        if (raw == null) {
            return MenuCondition.ALWAYS_TRUE;
        }
        if (raw instanceof MenuCondition) {
            return (MenuCondition) raw;
        }
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue() ? MenuCondition.ALWAYS_TRUE : MenuCondition.ALWAYS_FALSE;
        }
        if (raw instanceof ConfigurationSection) {
            return parseMap(plugin, sectionToMap((ConfigurationSection) raw));
        }
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            if (list.isEmpty()) {
                return MenuCondition.ALWAYS_TRUE;
            }
            List<MenuCondition> parsed = new ArrayList<MenuCondition>(list.size());
            for (Object entry : list) {
                if (entry != null) {
                    parsed.add(parse(plugin, entry));
                }
            }
            return MenuCondition.allOf(parsed);
        }
        if (raw instanceof Map) {
            return parseMap(plugin, normalizeMap((Map<?, ?>) raw));
        }
        if (raw instanceof String) {
            return parseString(plugin, (String) raw);
        }
        MenuLog.warn(plugin, "无法识别的条件定义: " + raw);
        return MenuCondition.ALWAYS_FALSE;
    }

    // ---------- 编程式便捷构造 ----------

    /** 权限条件（支持前导 {@code !} 取反与占位符展开）。 */
    public static MenuCondition permission(final String node) {
        return permission(null, node);
    }

    /** 权限条件（携带插件上下文）。 */
    public static MenuCondition permission(final Plugin plugin, final String node) {
        if (StringUtil.isBlank(node)) {
            return MenuCondition.ALWAYS_TRUE;
        }
        final String trimmed = node.trim();
        final boolean inverted = trimmed.startsWith("!");
        final String permExpr = inverted ? trimmed.substring(1).trim() : trimmed;
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                Player viewer = ctx == null ? null : ctx.viewer();
                if (viewer == null) {
                    return false;
                }
                String resolved = resolve(plugin, ctx, permExpr).trim();
                boolean has = !resolved.isEmpty() && viewer.hasPermission(resolved);
                return inverted ? !has : has;
            }
        };
    }

    /** 占位符/值比较条件。 */
    public static MenuCondition compare(final Plugin plugin, final String left,
                                        final String operator, final String right) {
        final String normOp = ConditionEval.normalizeOperator(operator);
        final String safeLeft = left == null ? "" : left;
        final String safeRight = right == null ? "" : right;
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                String l = resolve(plugin, ctx, safeLeft);
                String r = resolve(plugin, ctx, safeRight);
                return ConditionEval.compare(l, normOp, r);
            }
        };
    }

    /** 基岩客户端检测条件。 */
    public static MenuCondition bedrock(final boolean expected) {
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                Player viewer = ctx == null ? null : ctx.viewer();
                return viewer != null && BedrockClients.isBedrock(viewer) == expected;
            }
        };
    }

    /** 概率条件（{@code 0..1}）。 */
    public static MenuCondition chance(final double probability) {
        final double clamped = Math.max(0.0D, Math.min(1.0D, probability));
        if (clamped <= 0.0D) {
            return MenuCondition.ALWAYS_FALSE;
        }
        if (clamped >= 1.0D) {
            return MenuCondition.ALWAYS_TRUE;
        }
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                return ThreadLocalRandom.current().nextDouble() < clamped;
            }
        };
    }

    // ---------- 字符串简写解析 ----------

    private static MenuCondition parseString(Plugin plugin, String raw) {
        if (StringUtil.isBlank(raw)) {
            return MenuCondition.ALWAYS_TRUE;
        }
        String trimmed = raw.trim();
        if (trimmed.startsWith("!") && !trimmed.startsWith("!=")) {
            String inner = trimmed.substring(1).trim();
            if (!inner.isEmpty()) {
                return parseString(plugin, inner).negate();
            }
        }
        if ("true".equalsIgnoreCase(trimmed)) {
            return MenuCondition.ALWAYS_TRUE;
        }
        if ("false".equalsIgnoreCase(trimmed)) {
            return MenuCondition.ALWAYS_FALSE;
        }
        if ("bedrock".equalsIgnoreCase(trimmed)) {
            return bedrock(true);
        }

        int colon = trimmed.indexOf(':');
        if (colon > 0) {
            String prefix = normalizeKey(trimmed.substring(0, colon));
            String body = trimmed.substring(colon + 1).trim();
            if (prefix != null && isKnownType(plugin, prefix)) {
                Map<String, Object> synthetic = new LinkedHashMap<String, Object>();
                synthetic.put(prefix, body);
                if (!"meta".equals(prefix) && !"arg".equals(prefix)) {
                    synthetic.put("value", body);
                }
                return dispatchType(plugin, prefix, synthetic);
            }
        }

        ConditionEval.ParsedExpression expr = ConditionEval.parseExpression(trimmed);
        if (expr != null) {
            return compare(plugin, expr.left(), expr.operator(), expr.right());
        }

        MenuLog.warn(plugin, "无法解析条件表达式: '" + raw + "'");
        return MenuCondition.ALWAYS_FALSE;
    }

    // ---------- Map 形态解析 ----------

    private static MenuCondition parseMap(Plugin plugin, Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return MenuCondition.ALWAYS_TRUE;
        }

        boolean negate = Boolean.TRUE.equals(parseBoolean(firstNonNull(map, "negate", "invert")));

        // 1. 显式 type 字段
        Object explicitTypeObj = map.get("type");
        if (explicitTypeObj != null) {
            String type = normalizeKey(String.valueOf(explicitTypeObj));
            if (type == null) {
                MenuLog.warn(plugin, "条件的 type 字段为空");
                return MenuCondition.ALWAYS_FALSE;
            }
            MenuCondition cond = dispatchType(plugin, type, map);
            return negate ? cond.negate() : cond;
        }

        // 2. {left, op, right} 隐式比较结构
        if (map.containsKey("left") && map.containsKey("right")) {
            MenuCondition cond = parseCompare(plugin, map);
            return negate ? cond.negate() : cond;
        }

        // 3. 区分「单主条件 + 辅助参数」与「多条件隐式 AND」
        List<String> primaryKeys = new ArrayList<String>();
        for (String key : map.keySet()) {
            String norm = normalizeKey(key);
            if (norm == null || "negate".equals(norm) || "invert".equals(norm)) {
                continue;
            }
            if (isKnownType(plugin, norm)) {
                primaryKeys.add(key);
            }
        }

        if (primaryKeys.size() == 1) {
            String primaryKey = primaryKeys.get(0);
            String primaryType = normalizeKey(primaryKey);
            boolean customFactory = factory(plugin, primaryType) != null;
            if (customFactory || allOtherKeysAreAux(map, primaryKey, primaryType)) {
                Object primaryVal = map.get(primaryKey);
                if (primaryVal instanceof Map && !isCombinatorType(primaryType)
                        && map.size() == 1 + (hasNegateKey(map) ? 1 : 0)) {
                    Map<String, Object> nested = normalizeMap((Map<?, ?>) primaryVal);
                    MenuCondition cond = dispatchType(plugin, primaryType, nested);
                    return negate ? cond.negate() : cond;
                }
                MenuCondition cond = dispatchType(plugin, primaryType, map);
                return negate ? cond.negate() : cond;
            }
        }

        // 多键按隐式 AND 组合
        List<MenuCondition> combined = new ArrayList<MenuCondition>();
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            String norm = normalizeKey(entry.getKey());
            if (norm == null || "negate".equals(norm) || "invert".equals(norm)) {
                continue;
            }
            Object val = entry.getValue();
            if (isKnownType(plugin, norm)) {
                if (val instanceof Map && !isCombinatorType(norm)) {
                    combined.add(dispatchType(plugin, norm, normalizeMap((Map<?, ?>) val)));
                } else {
                    Map<String, Object> single = new LinkedHashMap<String, Object>();
                    single.put(norm, val);
                    if (!"meta".equals(norm) && !"arg".equals(norm)) {
                        single.put("value", val);
                    }
                    combined.add(dispatchType(plugin, norm, single));
                }
            } else {
                MenuLog.warn(plugin, "无法识别的条件类型: '" + entry.getKey() + "'");
                combined.add(MenuCondition.ALWAYS_FALSE);
            }
        }
        MenuCondition result = MenuCondition.allOf(combined);
        return negate ? result.negate() : result;
    }

    private static MenuCondition dispatchType(Plugin plugin, String type, Map<String, Object> map) {
        ConditionFactory custom = factory(plugin, type);
        if (custom != null) {
            try {
                MenuCondition built = custom.parse(plugin, map);
                return built == null ? MenuCondition.ALWAYS_FALSE : built;
            } catch (RuntimeException failure) {
                MenuLog.warn(plugin, "自定义条件 '" + type + "' 解析失败: " + failure);
                return MenuCondition.ALWAYS_FALSE;
            }
        }
        if ("all".equals(type) || "and".equals(type)) {
            return parseAll(plugin, firstNonNull(map, "all", "and", "conditions", "list", "value"));
        }
        if ("any".equals(type) || "or".equals(type)) {
            return parseAny(plugin, firstNonNull(map, "any", "or", "conditions", "list", "value"));
        }
        if ("not".equals(type)) {
            Object inner = firstNonNull(map, "not", "condition", "value");
            return parse(plugin, inner).negate();
        }
        if ("permission".equals(type) || "perm".equals(type)) {
            return parsePermission(plugin, map);
        }
        if ("compare".equals(type) || "placeholder".equals(type)) {
            return parseCompare(plugin, map);
        }
        if ("level".equals(type)) {
            return parseNumericPlayerStat(plugin, map, "level", true);
        }
        if ("exp".equals(type)) {
            return parseNumericPlayerStat(plugin, map, "exp", false);
        }
        if ("world".equals(type)) {
            return parseWorld(plugin, map);
        }
        if ("gamemode".equals(type) || "gm".equals(type)) {
            return parseGameMode(plugin, map);
        }
        if ("item".equals(type) || "has_item".equals(type)) {
            return parseHasItem(plugin, map);
        }
        if ("meta".equals(type)) {
            return parseMeta(plugin, map);
        }
        if ("arg".equals(type)) {
            return parseArg(plugin, map);
        }
        if ("bedrock".equals(type)) {
            return parseBedrock(map);
        }
        if ("money".equals(type) || "economy".equals(type) || "balance".equals(type)) {
            return parseMoney(plugin, map);
        }
        if ("chance".equals(type)) {
            return parseChance(plugin, map);
        }
        MenuLog.warn(plugin, "未知的条件类型: '" + type + "'");
        return MenuCondition.ALWAYS_FALSE;
    }

    // ---------- 各内置条件解析器 ----------

    private static MenuCondition parseAll(Plugin plugin, Object raw) {
        if (raw instanceof List) {
            return parse(plugin, raw);
        }
        return parse(plugin, raw);
    }

    private static MenuCondition parseAny(Plugin plugin, Object raw) {
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            List<MenuCondition> children = new ArrayList<MenuCondition>(list.size());
            for (Object entry : list) {
                if (entry != null) {
                    children.add(parse(plugin, entry));
                }
            }
            return MenuCondition.anyOf(children);
        }
        if (raw == null) {
            return MenuCondition.ALWAYS_FALSE;
        }
        return parse(plugin, raw);
    }

    private static MenuCondition parsePermission(Plugin plugin, Map<String, Object> map) {
        Object raw = firstNonNull(map, "permission", "perm", "node", "value");
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            List<MenuCondition> all = new ArrayList<MenuCondition>(list.size());
            for (Object item : list) {
                if (item != null) {
                    all.add(permission(plugin, String.valueOf(item)));
                }
            }
            return MenuCondition.allOf(all);
        }
        if (raw == null) {
            return MenuCondition.ALWAYS_FALSE;
        }
        return permission(plugin, String.valueOf(raw));
    }

    private static MenuCondition parseCompare(Plugin plugin, Map<String, Object> map) {
        Object leftObj = firstNonNull(map, "left", "placeholder");
        Object rightObj = firstNonNull(map, "right", "value");
        if (leftObj != null && (map.containsKey("right") || map.containsKey("op") || map.containsKey("operator"))) {
            String op = stringOf(firstNonNull(map, "op", "operator"));
            return compare(plugin, String.valueOf(leftObj), op == null ? "==" : op,
                    rightObj == null ? "" : String.valueOf(rightObj));
        }
        Object exprObj = firstNonNull(map, "compare", "placeholder", "expression", "expr", "value");
        if (exprObj != null) {
            String exprText = String.valueOf(exprObj);
            ConditionEval.ParsedExpression parsed = ConditionEval.parseExpression(exprText);
            if (parsed != null) {
                return compare(plugin, parsed.left(), parsed.operator(), parsed.right());
            }
        }
        MenuLog.warn(plugin, "compare 条件缺少有效表达式或 left/right 参数: " + map);
        return MenuCondition.ALWAYS_FALSE;
    }

    private static MenuCondition parseNumericPlayerStat(final Plugin plugin, Map<String, Object> map,
                                                        String key, final boolean isLevel) {
        final String minExpr = stringOf(map.get("min"));
        final String maxExpr = stringOf(map.get("max"));
        if (minExpr != null || maxExpr != null) {
            return new MenuCondition() {
                @Override
                public boolean test(MenuContext ctx) {
                    Player viewer = ctx == null ? null : ctx.viewer();
                    if (viewer == null) {
                        return false;
                    }
                    double actual = isLevel ? viewer.getLevel() : viewer.getTotalExperience();
                    if (minExpr != null) {
                        Double minVal = ConditionEval.tryParseNumber(resolve(plugin, ctx, minExpr));
                        if (minVal == null || actual < minVal.doubleValue()) {
                            return false;
                        }
                    }
                    if (maxExpr != null) {
                        Double maxVal = ConditionEval.tryParseNumber(resolve(plugin, ctx, maxExpr));
                        if (maxVal == null || actual > maxVal.doubleValue()) {
                            return false;
                        }
                    }
                    return true;
                }
            };
        }

        Object rawVal = firstNonNull(map, key, "value", "amount");
        String explicitOp = stringOf(firstNonNull(map, "op", "operator"));
        final String op;
        final String targetExpr;
        if (rawVal instanceof Number) {
            op = ConditionEval.normalizeOperator(explicitOp == null ? ">=" : explicitOp);
            targetExpr = String.valueOf(rawVal);
        } else if (rawVal != null) {
            ConditionEval.ParsedExpression threshold = ConditionEval.parseThreshold(
                    String.valueOf(rawVal), explicitOp == null ? ">=" : explicitOp);
            op = explicitOp != null ? ConditionEval.normalizeOperator(explicitOp) : threshold.operator();
            targetExpr = threshold.right();
        } else {
            return MenuCondition.ALWAYS_FALSE;
        }

        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                Player viewer = ctx == null ? null : ctx.viewer();
                if (viewer == null) {
                    return false;
                }
                Double target = ConditionEval.tryParseNumber(resolve(plugin, ctx, targetExpr));
                if (target == null) {
                    return false;
                }
                double actual = isLevel ? viewer.getLevel() : viewer.getTotalExperience();
                return ConditionEval.compareNumeric(actual, op, target.doubleValue());
            }
        };
    }

    private static MenuCondition parseWorld(final Plugin plugin, Map<String, Object> map) {
        final List<String> targets = extractStringList(firstNonNull(map, "world", "worlds", "name", "value"));
        if (targets.isEmpty()) {
            return MenuCondition.ALWAYS_FALSE;
        }
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                Player viewer = ctx == null ? null : ctx.viewer();
                World world = viewer == null ? null : viewer.getWorld();
                if (world == null || world.getName() == null) {
                    return false;
                }
                String actual = world.getName();
                for (String pattern : targets) {
                    String resolved = resolve(plugin, ctx, pattern).trim();
                    if (actual.equalsIgnoreCase(resolved)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }

    private static MenuCondition parseGameMode(final Plugin plugin, Map<String, Object> map) {
        final List<String> targets = extractStringList(firstNonNull(map, "gamemode", "gm", "mode", "value"));
        if (targets.isEmpty()) {
            return MenuCondition.ALWAYS_FALSE;
        }
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                Player viewer = ctx == null ? null : ctx.viewer();
                GameMode current = viewer == null ? null : viewer.getGameMode();
                if (current == null) {
                    return false;
                }
                for (String pattern : targets) {
                    String resolved = normalizeGameMode(resolve(plugin, ctx, pattern));
                    if (current.name().equalsIgnoreCase(resolved)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }

    private static MenuCondition parseHasItem(final Plugin plugin, Map<String, Object> map) {
        Object itemObj = firstNonNull(map, "item", "has_item", "material", "expr", "value");
        if (itemObj == null) {
            MenuLog.warn(plugin, "has_item 条件缺少 item 表达式");
            return MenuCondition.ALWAYS_FALSE;
        }
        String rawExpr = String.valueOf(itemObj).trim();
        Object amountObj = firstNonNull(map, "amount", "count");
        String amountExpr = amountObj == null ? null : String.valueOf(amountObj).trim();

        // 支持简写 "DIAMOND 5" 或 "ce:pt:token 2"（未显式传 amount 时拆分末尾数量）
        if (amountExpr == null) {
            int lastSpace = rawExpr.lastIndexOf(' ');
            if (lastSpace > 0 && lastSpace < rawExpr.length() - 1) {
                String tail = rawExpr.substring(lastSpace + 1).trim();
                Double parsedTail = ConditionEval.tryParseNumber(tail);
                if (parsedTail != null && parsedTail.intValue() > 0) {
                    rawExpr = rawExpr.substring(0, lastSpace).trim();
                    amountExpr = String.valueOf(parsedTail.intValue());
                }
            }
        }
        final String expr = rawExpr;
        final String requiredExpr = amountExpr == null ? "1" : amountExpr;
        if (expr.isEmpty()) {
            return MenuCondition.ALWAYS_FALSE;
        }

        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                Player viewer = ctx == null ? null : ctx.viewer();
                if (viewer == null) {
                    return false;
                }
                PlayerInventory inventory = viewer.getInventory();
                if (inventory == null) {
                    return false;
                }
                Double reqNum = ConditionEval.tryParseNumber(resolve(plugin, ctx, requiredExpr));
                int required = reqNum == null ? 1 : Math.max(1, reqNum.intValue());
                Plugin owner = effectivePlugin(plugin, ctx);
                String resolvedExpr = resolve(plugin, ctx, expr);

                ItemStack[] contents = inventory.getStorageContents();
                if (contents == null) {
                    contents = inventory.getContents();
                }
                if (contents == null) {
                    return false;
                }
                int total = 0;
                for (ItemStack stack : contents) {
                    if (stack == null) {
                        continue;
                    }
                    if (MenuItemSpec.matchesExpr(owner, stack, resolvedExpr, ctx)) {
                        total += stack.getAmount();
                        if (total >= required) {
                            return true;
                        }
                    }
                }
                return false;
            }
        };
    }

    private static MenuCondition parseMeta(final Plugin plugin, Map<String, Object> map) {
        return parseKeyValueCondition(plugin, map, "meta", true);
    }

    private static MenuCondition parseArg(final Plugin plugin, Map<String, Object> map) {
        return parseKeyValueCondition(plugin, map, "arg", false);
    }

    private static MenuCondition parseKeyValueCondition(final Plugin plugin, Map<String, Object> map,
                                                        String primaryKey, final boolean isMeta) {
        String keyStr = stringOf(map.get("key"));
        Object primaryVal = map.get(primaryKey);
        String explicitOp = stringOf(firstNonNull(map, "op", "operator"));
        boolean hasExplicitExpected = map.containsKey("equals")
                || map.containsKey("value");

        String expectedExpr = null;
        if (map.containsKey("equals")) {
            expectedExpr = stringOf(map.get("equals"));
        } else if (hasExplicitExpected) {
            expectedExpr = stringOf(map.get("value"));
        }

        if (keyStr == null && primaryVal != null) {
            String raw = String.valueOf(primaryVal).trim();
            if (!hasExplicitExpected) {
                ConditionEval.ParsedExpression expr = ConditionEval.parseExpression(raw);
                if (expr != null) {
                    keyStr = expr.left();
                    explicitOp = expr.operator();
                    expectedExpr = expr.right();
                    hasExplicitExpected = true;
                } else {
                    keyStr = raw;
                }
            } else {
                keyStr = raw;
            }
        }

        if (StringUtil.isBlank(keyStr)) {
            return MenuCondition.ALWAYS_FALSE;
        }
        final String keyExpr = keyStr.trim();
        final boolean compareMode = hasExplicitExpected || explicitOp != null;
        final String op = ConditionEval.normalizeOperator(explicitOp == null ? "==" : explicitOp);
        final String expected = expectedExpr == null ? "" : expectedExpr;

        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                if (ctx == null) {
                    return false;
                }
                String resolvedKey = resolve(plugin, ctx, keyExpr).trim();
                Object rawActual;
                if (isMeta) {
                    MenuSession session = ctx.session();
                    rawActual = session == null ? null : session.get(resolvedKey);
                } else {
                    rawActual = ctx.arg(resolvedKey);
                }
                if (!compareMode) {
                    return isTruthy(rawActual);
                }
                String actual = rawActual == null ? "" : String.valueOf(rawActual);
                String target = resolve(plugin, ctx, expected);
                return ConditionEval.compare(actual, op, target);
            }
        };
    }

    private static MenuCondition parseBedrock(Map<String, Object> map) {
        Object val = firstNonNull(map, "bedrock", "value");
        Boolean expected = parseBoolean(val);
        return bedrock(expected == null ? true : expected.booleanValue());
    }

    private static MenuCondition parseMoney(final Plugin plugin, Map<String, Object> map) {
        Object rawAmount = firstNonNull(map, "amount", "money", "economy", "balance", "value");
        String currencyRaw = stringOf(map.get("currency"));
        String explicitOp = stringOf(firstNonNull(map, "op", "operator"));

        String amountText = rawAmount == null ? null : String.valueOf(rawAmount).trim();
        if (StringUtil.isBlank(amountText)) {
            return MenuCondition.ALWAYS_FALSE;
        }
        // 支持简写 "coins:100" 或 "coins:>=100"（避开 {...} / %...% 占位符内部冒号）
        if (currencyRaw == null) {
            int colon = ConditionEval.findTopLevelColon(amountText);
            if (colon > 0) {
                currencyRaw = amountText.substring(0, colon).trim();
                amountText = amountText.substring(colon + 1).trim();
            }
        }
        ConditionEval.ParsedExpression threshold = ConditionEval.parseThreshold(
                amountText, explicitOp == null ? ">=" : explicitOp);
        final String op = explicitOp != null ? ConditionEval.normalizeOperator(explicitOp) : threshold.operator();
        final String amountExpr = threshold.right();
        final String currencyExpr = currencyRaw;

        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                Player viewer = ctx == null ? null : ctx.viewer();
                if (viewer == null) {
                    return false;
                }
                Plugin owner = effectivePlugin(plugin, ctx);
                MenuEconomyProvider eco = MenuSpiRegistry.economyProvider(owner);
                if (eco == null) {
                    MenuLog.warn(owner, "money 条件求值失败：未注册 MenuEconomyProvider");
                    return false;
                }
                Double required = ConditionEval.tryParseNumber(resolve(plugin, ctx, amountExpr));
                if (required == null) {
                    return false;
                }
                String resolvedCurrency = currencyExpr == null ? null : resolve(plugin, ctx, currencyExpr).trim();
                if (resolvedCurrency != null && resolvedCurrency.isEmpty()) {
                    resolvedCurrency = null;
                }
                double balance = eco.balance(viewer, resolvedCurrency);
                return ConditionEval.compareNumeric(balance, op, required.doubleValue());
            }
        };
    }

    private static MenuCondition parseChance(final Plugin plugin, Map<String, Object> map) {
        final Object raw = firstNonNull(map, "chance", "probability", "prob", "rate", "value");
        if (raw == null) {
            return MenuCondition.ALWAYS_FALSE;
        }
        if (raw instanceof Number) {
            return chance(ConditionEval.parseProbability(raw));
        }
        final String text = String.valueOf(raw).trim();
        if (text.indexOf('{') < 0 && text.indexOf('%') == text.lastIndexOf('%') && (text.indexOf('%') < 0 || text.endsWith("%"))) {
            return chance(ConditionEval.parseProbability(text));
        }
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                String resolved = resolve(plugin, ctx, text);
                double prob = ConditionEval.parseProbability(resolved);
                if (prob <= 0.0D) {
                    return false;
                }
                if (prob >= 1.0D) {
                    return true;
                }
                return ThreadLocalRandom.current().nextDouble() < prob;
            }
        };
    }

    // ---------- 内部辅助 ----------

    private static boolean isCombinatorType(String normalized) {
        return "not".equals(normalized)
                || "all".equals(normalized) || "and".equals(normalized)
                || "any".equals(normalized) || "or".equals(normalized);
    }

    private static boolean isKnownType(Plugin plugin, String normalized) {
        return BUILTIN_TYPES.contains(normalized) || factory(plugin, normalized) != null;
    }

    private static boolean allOtherKeysAreAux(Map<String, Object> map, String primaryKey, String primaryType) {
        Set<String> allowed = AUX_KEYS.get(primaryType);
        for (String key : map.keySet()) {
            if (key.equals(primaryKey)) {
                continue;
            }
            String norm = normalizeKey(key);
            if ("negate".equals(norm) || "invert".equals(norm)) {
                continue;
            }
            if (allowed == null || !allowed.contains(norm)) {
                return false;
            }
        }
        return true;
    }

    private static boolean hasNegateKey(Map<String, Object> map) {
        return map.containsKey("negate") || map.containsKey("invert");
    }

    private static boolean isTruthy(Object val) {
        if (val == null) {
            return false;
        }
        if (val instanceof Boolean) {
            return ((Boolean) val).booleanValue();
        }
        if (val instanceof Number) {
            return ((Number) val).doubleValue() != 0.0D;
        }
        String text = String.valueOf(val).trim();
        return !text.isEmpty() && !"false".equalsIgnoreCase(text) && !"0".equals(text);
    }

    private static String normalizeGameMode(String raw) {
        if (raw == null) {
            return "";
        }
        String t = raw.trim().toUpperCase(Locale.ROOT);
        if ("0".equals(t) || "S".equals(t)) {
            return "SURVIVAL";
        }
        if ("1".equals(t) || "C".equals(t)) {
            return "CREATIVE";
        }
        if ("2".equals(t) || "A".equals(t)) {
            return "ADVENTURE";
        }
        if ("3".equals(t) || "SP".equals(t)) {
            return "SPECTATOR";
        }
        return t;
    }

    private static List<String> extractStringList(Object raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        List<String> result = new ArrayList<String>();
        if (raw instanceof List) {
            for (Object entry : (List<?>) raw) {
                if (entry != null) {
                    String s = String.valueOf(entry).trim();
                    if (!s.isEmpty()) {
                        result.add(s);
                    }
                }
            }
            return result;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return result;
        }
        if (text.indexOf(',') >= 0) {
            String[] parts = text.split(",");
            for (String part : parts) {
                String trimmed = part.trim();
                if (!trimmed.isEmpty()) {
                    result.add(trimmed);
                }
            }
        } else {
            result.add(text);
        }
        return result;
    }

    private static String resolve(Plugin plugin, MenuContext ctx, String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        if (ctx == null) {
            return text;
        }
        String resolved = ctx.resolveText(text);
        if (resolved == null) {
            resolved = text;
        }
        if (plugin != null && ctx.plugin() == null) {
            resolved = MenuSpiRegistry.resolvePlaceholders(plugin, ctx.viewer(), resolved, ctx);
        }
        return resolved == null ? "" : resolved;
    }

    private static Plugin effectivePlugin(Plugin plugin, MenuContext ctx) {
        return plugin != null ? plugin : (ctx == null ? null : ctx.plugin());
    }

    private static Object scopeKey(Plugin plugin) {
        return plugin == null ? GLOBAL_KEY : plugin;
    }

    private static String normalizeKey(String key) {
        if (StringUtil.isBlank(key)) {
            return null;
        }
        return key.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }

    private static Map<String, Object> sectionToMap(ConfigurationSection section) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (String key : section.getKeys(false)) {
            Object val = section.get(key);
            map.put(key, normalizeValue(val));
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

    private static Object firstNonNull(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null) {
                return value;
            }
            if (key.indexOf('_') >= 0) {
                value = map.get(key.replace('_', '-'));
                if (value != null) {
                    return value;
                }
            } else if (key.indexOf('-') >= 0) {
                value = map.get(key.replace('-', '_'));
                if (value != null) {
                    return value;
                }
            }
        }
        return null;
    }

    private static String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static Boolean parseBoolean(Object raw) {
        if (raw instanceof Boolean) {
            return (Boolean) raw;
        }
        if (raw instanceof String) {
            String trimmed = ((String) raw).trim();
            if ("true".equalsIgnoreCase(trimmed) || "yes".equalsIgnoreCase(trimmed)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(trimmed) || "no".equalsIgnoreCase(trimmed)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    private static Map<String, Set<String>> buildAuxKeys() {
        Map<String, Set<String>> m = new HashMap<String, Set<String>>();
        Set<String> moneyAux = new HashSet<String>(Arrays.asList("currency", "amount", "op", "operator", "value"));
        m.put("money", moneyAux);
        m.put("economy", moneyAux);
        m.put("balance", moneyAux);

        Set<String> itemAux = new HashSet<String>(Arrays.asList("amount", "count", "material", "expr", "value"));
        m.put("item", itemAux);
        m.put("has_item", itemAux);

        Set<String> kvAux = new HashSet<String>(Arrays.asList("key", "value", "equals", "op", "operator"));
        m.put("meta", kvAux);
        m.put("arg", kvAux);

        Set<String> numAux = new HashSet<String>(Arrays.asList("op", "operator", "min", "max", "value", "amount"));
        m.put("level", numAux);
        m.put("exp", numAux);

        Set<String> cmpAux = new HashSet<String>(Arrays.asList("left", "right", "op", "operator", "value", "expression", "expr"));
        m.put("compare", cmpAux);
        m.put("placeholder", cmpAux);

        Set<String> permAux = new HashSet<String>(Arrays.asList("node", "value"));
        m.put("permission", permAux);
        m.put("perm", permAux);

        Set<String> chanceAux = new HashSet<String>(Arrays.asList("probability", "prob", "rate", "value"));
        m.put("chance", chanceAux);
        return m;
    }
}
