package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Color;
import org.bukkit.DyeColor;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 统一 YAML / 表达式物品与动画帧解析器（供配置层、条件/动作引擎与纯 YAML 菜单引擎共用）。
 */
public final class MenuItemSpec {

    /** 标量字段写为 YAML 列表时按动画帧轮播的键名集合。 */
    private static final List<String> ANIMATABLE_SCALAR_KEYS = Arrays.asList(
            "material", "item", "name", "display-name",
            "custom-model-data", "customModelData",
            "item-model", "itemModel",
            "skull", "head", "skull-owner",
            "color", "glow", "amount"
    );

    private MenuItemSpec() {
    }

    // ---------- 单帧物品解析 ----------

    /** 从 {@link ConfigurationSection} 解析物品定义并叠加到 {@code baseDefaults}。 */
    public static Items parseItem(Plugin plugin, ConfigurationSection raw, Items baseDefaults) {
        if (raw == null) {
            return baseDefaults;
        }
        return parseItem(plugin, sectionToMap(raw), baseDefaults);
    }

    /**
     * 从 {@link Map} 解析物品定义并叠加到 {@code baseDefaults}。
     * 支持：{@code material}/{@code item}（含 {@code ce:}/{@code head:}/{@code vanilla:} 前缀）、
     * {@code name}、{@code lore}、{@code amount}（整数或占位符串）、{@code custom-model-data}、
     * {@code item-model}、{@code hide-tooltip}、{@code glow}、{@code flags}（支持 {@code ALL}）、
     * {@code unbreakable}、{@code damage}/{@code durability}、{@code enchantments}、
     * {@code color}、{@code skull}/{@code head}、{@code potion-type}、{@code pdc}、{@code real-item}。
     */
    public static Items parseItem(Plugin plugin, Map<?, ?> raw, Items baseDefaults) {
        if (raw == null || raw.isEmpty()) {
            return baseDefaults;
        }
        Map<String, Object> map = normalizeMap(raw);

        Object matObj = firstNonNull(map, "material", "item");
        String matStr = scalarString(matObj);
        String skullStr = scalarString(firstNonNull(map, "skull", "head", "skull-owner"));

        Items.Builder builder;
        if (!StringUtil.isBlank(matStr)) {
            if (baseDefaults != null && baseDefaults.dynamicMaterial()) {
                MenuLog.warn(plugin, "物品的材质由代码动态决定（of(函数) / ofStack），配置里的 material 不生效");
                builder = Items.basedOn(baseDefaults);
            } else {
                builder = resolveMaterialBuilder(plugin, matStr, baseDefaults);
            }
        } else if (baseDefaults != null) {
            builder = Items.basedOn(baseDefaults);
        } else if (!StringUtil.isBlank(skullStr)) {
            builder = Items.of(Material.PLAYER_HEAD);
        } else {
            builder = Items.of(Material.PAPER);
        }

        // name
        Object nameObj = firstNonNull(map, "name", "display-name");
        String nameStr = scalarString(nameObj);
        if (nameStr != null) {
            builder.name(nameStr);
        }

        // lore
        Object loreObj = map.get("lore");
        if (loreObj != null) {
            List<String> loreLines = parseLore(loreObj);
            if (loreLines != null) {
                builder.lore(loreLines);
            }
        }

        // amount（整数或占位符串）
        Object amountObj = firstScalar(map.get("amount"));
        if (amountObj instanceof Number) {
            builder.amount(((Number) amountObj).intValue());
        } else if (amountObj != null) {
            String amountStr = String.valueOf(amountObj).trim();
            if (!amountStr.isEmpty()) {
                Integer parsedAmount = tryParseInt(amountStr);
                if (parsedAmount != null) {
                    builder.amount(parsedAmount.intValue());
                } else {
                    builder.amountPlaceholder(amountStr);
                }
            }
        }

        // custom-model-data
        Integer cmd = parseInt(firstScalar(firstNonNull(map, "custom-model-data", "customModelData")));
        if (cmd != null) {
            builder.customModelData(cmd.intValue());
        }

        // item-model
        String itemModel = scalarString(firstNonNull(map, "item-model", "itemModel"));
        if (!StringUtil.isBlank(itemModel)) {
            builder.itemModel(itemModel.trim());
        }

        // hide-tooltip
        Boolean hideTooltip = parseBoolean(firstNonNull(map, "hide-tooltip", "hideTooltip"));
        if (hideTooltip != null) {
            builder.hideTooltip(hideTooltip.booleanValue());
        }

        // glow
        Boolean glow = parseBoolean(firstScalar(map.get("glow")));
        if (glow != null) {
            builder.glow(glow.booleanValue());
        }

        // flags（支持 ALL）
        Object flagsObj = firstNonNull(map, "flags", "item-flags", "hide-flags");
        if (flagsObj != null) {
            ItemFlag[] parsedFlags = parseFlags(plugin, flagsObj);
            if (parsedFlags != null) {
                builder.flags(parsedFlags);
            }
        }

        // unbreakable
        Boolean unbreakable = parseBoolean(map.get("unbreakable"));
        if (unbreakable != null) {
            builder.unbreakable(unbreakable.booleanValue());
        }

        // damage / durability
        Integer damage = parseInt(firstNonNull(map, "damage", "durability"));
        if (damage != null) {
            builder.damage(damage.intValue());
        }

        // enchantments
        Object enchObj = firstNonNull(map, "enchantments", "enchants");
        if (enchObj != null) {
            Map<String, Integer> enchants = parseEnchantments(plugin, enchObj);
            if (!enchants.isEmpty()) {
                builder.enchantments(enchants);
            }
        }

        // color
        Object colorObj = firstScalar(map.get("color"));
        if (colorObj != null) {
            Integer rgb = parseColor(colorObj);
            if (rgb != null) {
                builder.color(rgb.intValue());
            } else {
                MenuLog.warn(plugin, "无法识别物品颜色 '" + colorObj + "'，已忽略");
            }
        }

        // skull / head
        if (!StringUtil.isBlank(skullStr)) {
            builder.skull(skullStr.trim());
        }

        // potion-type
        String potion = scalarString(firstNonNull(map, "potion-type", "potion", "potionType"));
        if (!StringUtil.isBlank(potion)) {
            builder.potion(potion.trim());
        }

        // pdc
        Object pdcObj = map.get("pdc");
        if (pdcObj != null) {
            Map<String, Object> pdcMap = asMap(pdcObj);
            if (pdcMap != null) {
                for (Map.Entry<String, Object> entry : pdcMap.entrySet()) {
                    if (!StringUtil.isBlank(entry.getKey())) {
                        builder.pdc(entry.getKey(), entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
                    }
                }
            }
        }

        // real-item
        Boolean realItem = parseBoolean(firstNonNull(map, "real-item", "realItem"));
        if (realItem != null) {
            builder.realItem(realItem.booleanValue());
        }

        return baseDefaults != null ? builder.resolve(baseDefaults) : builder.build();
    }

    // ---------- 动画帧列表解析 ----------

    /** 从 {@link ConfigurationSection} 解析动画帧列表（无动画时返回单元素列表）。 */
    public static List<Items> parseFrames(Plugin plugin, ConfigurationSection raw, Items baseDefaults) {
        if (raw == null) {
            return baseDefaults == null ? Collections.<Items>emptyList() : Collections.singletonList(baseDefaults);
        }
        return parseFrames(plugin, sectionToMap(raw), baseDefaults);
    }

    /**
     * 从 {@link Map} 解析动画帧列表。
     * 支持三种写法：
     * <ol>
     *   <li>显式 {@code frames: [ { ... }, { ... } ]}（每帧可继承外层共享字段与 {@code baseDefaults}）；</li>
     *   <li>标量字段列表轮播（如 {@code material: [EMERALD, DIAMOND]} / {@code name: ['A', 'B']} / {@code custom-model-data: [1, 2]}）；</li>
     *   <li>{@code lore-frames: [ [line1a, line1b], [line2a, line2b] ]}（或嵌套列表形式的 {@code lore}）。</li>
     * </ol>
     */
    public static List<Items> parseFrames(Plugin plugin, Map<?, ?> raw, Items baseDefaults) {
        if (raw == null || raw.isEmpty()) {
            return baseDefaults == null ? Collections.<Items>emptyList() : Collections.singletonList(baseDefaults);
        }
        Map<String, Object> map = normalizeMap(raw);

        // 1. 显式 frames 列表
        Object explicitFramesObj = map.get("frames");
        if (explicitFramesObj instanceof List) {
            List<?> rawFrames = (List<?>) explicitFramesObj;
            if (!rawFrames.isEmpty()) {
                Map<String, Object> sharedRaw = new LinkedHashMap<String, Object>(map);
                sharedRaw.remove("frames");
                Items sharedBase = sharedRaw.isEmpty() ? baseDefaults : parseItem(plugin, sharedRaw, baseDefaults);
                List<Items> frames = new ArrayList<Items>(rawFrames.size());
                for (Object entry : rawFrames) {
                    if (entry instanceof ConfigurationSection) {
                        Items frame = parseItem(plugin, (ConfigurationSection) entry, sharedBase);
                        if (frame != null) {
                            frames.add(frame);
                        }
                    } else if (entry instanceof Map) {
                        Items frame = parseItem(plugin, (Map<?, ?>) entry, sharedBase);
                        if (frame != null) {
                            frames.add(frame);
                        }
                    } else if (entry != null) {
                        Map<String, Object> single = new LinkedHashMap<String, Object>();
                        single.put("material", String.valueOf(entry));
                        Items frame = parseItem(plugin, single, sharedBase);
                        if (frame != null) {
                            frames.add(frame);
                        }
                    }
                }
                if (!frames.isEmpty()) {
                    return Collections.unmodifiableList(frames);
                }
            }
        }

        // 2. 标量列表字段与 lore-frames 自动展开
        Map<String, List<?>> animatedScalars = new LinkedHashMap<String, List<?>>();
        int frameCount = 0;
        for (String key : ANIMATABLE_SCALAR_KEYS) {
            Object val = map.get(key);
            if (val instanceof List) {
                List<?> list = (List<?>) val;
                if (!list.isEmpty()) {
                    animatedScalars.put(key, list);
                    if (list.size() > frameCount) {
                        frameCount = list.size();
                    }
                }
            }
        }

        List<?> loreFrames = extractLoreFrames(map);
        if (loreFrames != null && loreFrames.size() > frameCount) {
            frameCount = loreFrames.size();
        }

        if (frameCount == 0) {
            Items single = parseItem(plugin, map, baseDefaults);
            return single == null ? Collections.<Items>emptyList() : Collections.singletonList(single);
        }

        List<Items> result = new ArrayList<Items>(frameCount);
        for (int index = 0; index < frameCount; index++) {
            Map<String, Object> frameMap = new LinkedHashMap<String, Object>(map);
            frameMap.remove("lore-frames");
            frameMap.remove("loreFrames");
            for (Map.Entry<String, List<?>> entry : animatedScalars.entrySet()) {
                List<?> values = entry.getValue();
                frameMap.put(entry.getKey(), values.get(index % values.size()));
            }
            if (loreFrames != null && !loreFrames.isEmpty()) {
                frameMap.put("lore", loreFrames.get(index % loreFrames.size()));
            }
            Items parsed = parseItem(plugin, frameMap, baseDefaults);
            if (parsed != null) {
                result.add(parsed);
            }
        }
        return Collections.unmodifiableList(result);
    }

    // ---------- 物品表达式解析与匹配（供 M2 has_item / give_item / take_item 复用） ----------

    /**
     * 按物品表达式（如 {@code DIAMOND}、{@code vanilla:emerald}、{@code ce:pt:vip_box}、{@code head:{player}}）
     * 构造指定数量的 {@link ItemStack}；无法识别时返回 {@code null}。
     */
    public static ItemStack resolveExpr(Plugin plugin, String expr, int amount, MenuContext ctx) {
        ItemStack stack = MenuSpiRegistry.resolveItem(plugin, expr, ctx);
        if (stack == null) {
            return null;
        }
        if (amount > 0) {
            int maxStack = Math.max(1, stack.getMaxStackSize());
            stack.setAmount(Math.max(1, Math.min(amount, maxStack)));
        }
        return stack;
    }

    /**
     * 判断给定 {@link ItemStack} 是否匹配物品表达式（委托 {@link MenuSpiRegistry#matchesItem}）。
     */
    public static boolean matchesExpr(Plugin plugin, ItemStack stack, String expr, MenuContext ctx) {
        return MenuSpiRegistry.matchesItem(plugin, stack, expr, ctx);
    }

    /**
     * 解析 RGB 颜色（支持 {@code #RRGGBB}、{@code 0xRRGGBB}、{@code RRGGBB}、{@code R,G,B}、整数及颜色名）。
     */
    public static Integer parseColor(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof Number) {
            return Integer.valueOf(((Number) raw).intValue() & 0xFFFFFF);
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return null;
        }
        if (text.startsWith("#")) {
            return parseHexRgb(text.substring(1));
        }
        if (text.startsWith("0x") || text.startsWith("0X")) {
            return parseHexRgb(text.substring(2));
        }
        if (text.indexOf(',') >= 0) {
            String[] parts = text.split(",");
            if (parts.length == 3) {
                Integer r = tryParseInt(parts[0].trim());
                Integer g = tryParseInt(parts[1].trim());
                Integer b = tryParseInt(parts[2].trim());
                if (r != null && g != null && b != null) {
                    int cr = Math.max(0, Math.min(255, r.intValue()));
                    int cg = Math.max(0, Math.min(255, g.intValue()));
                    int cb = Math.max(0, Math.min(255, b.intValue()));
                    return Integer.valueOf((cr << 16) | (cg << 8) | cb);
                }
            }
            return null;
        }
        if (text.length() == 6) {
            Integer hex = parseHexRgb(text);
            if (hex != null) {
                return hex;
            }
        }
        try {
            DyeColor dye = DyeColor.valueOf(text.toUpperCase(Locale.ROOT));
            Color color = dye.getColor();
            return Integer.valueOf(color.asRGB());
        } catch (IllegalArgumentException ignored) {
        }
        return null;
    }

    // ---------- 内部解析辅助 ----------

    private static Items.Builder resolveMaterialBuilder(Plugin plugin, String matExpr, Items baseDefaults) {
        String trimmed = matExpr.trim();
        int colon = trimmed.indexOf(':');
        if (colon > 0) {
            String prefix = trimmed.substring(0, colon).trim().toLowerCase(Locale.ROOT);
            String id = trimmed.substring(colon + 1).trim();
            if (("vanilla".equals(prefix) || "minecraft".equals(prefix))
                    && MenuSpiRegistry.itemProvider(plugin, prefix) == null
                    && id.indexOf('{') < 0 && id.indexOf('%') < 0) {
                String cleanId = id.toLowerCase(Locale.ROOT).startsWith("minecraft:")
                        ? id.substring("minecraft:".length()).trim() : id;
                Material resolved = Items.resolve(cleanId);
                if (resolved != null) {
                    return Items.of(resolved);
                }
                MenuLog.warn(plugin, "无法识别原版材质 '" + trimmed + "'" + Items.suggest(cleanId) + "，已回退默认材质");
                return baseDefaults != null ? Items.basedOn(baseDefaults) : Items.of(Material.PAPER);
            }
            return Items.ofCustom(trimmed);
        }
        if (trimmed.indexOf('{') >= 0 || trimmed.indexOf('%') >= 0) {
            return Items.ofCustom(trimmed);
        }
        Material resolved = Items.resolve(trimmed);
        if (resolved != null) {
            return Items.of(resolved);
        }
        MenuLog.warn(plugin, "无法识别材质 '" + trimmed + "'" + Items.suggest(trimmed) + "，已回退默认材质");
        return baseDefaults != null ? Items.basedOn(baseDefaults) : Items.of(Material.PAPER);
    }

    private static List<?> extractLoreFrames(Map<String, Object> map) {
        Object explicit = firstNonNull(map, "lore-frames", "loreFrames");
        if (explicit instanceof List) {
            List<?> list = (List<?>) explicit;
            if (!list.isEmpty()) {
                return list;
            }
        }
        Object lore = map.get("lore");
        if (lore instanceof List) {
            List<?> list = (List<?>) lore;
            if (!list.isEmpty() && list.get(0) instanceof List) {
                return list;
            }
        }
        return null;
    }

    private static List<String> parseLore(Object loreObj) {
        if (loreObj instanceof List) {
            List<?> list = (List<?>) loreObj;
            if (!list.isEmpty() && list.get(0) instanceof List) {
                return parseLore(list.get(0));
            }
            List<String> lines = new ArrayList<String>(list.size());
            for (Object each : list) {
                lines.add(each == null ? "" : String.valueOf(each));
            }
            return lines;
        }
        if (loreObj instanceof String) {
            return Collections.singletonList((String) loreObj);
        }
        return null;
    }

    private static ItemFlag[] parseFlags(Plugin plugin, Object raw) {
        if (raw instanceof Boolean) {
            return ((Boolean) raw).booleanValue() ? ItemFlag.values() : new ItemFlag[0];
        }
        if (raw instanceof String) {
            String str = ((String) raw).trim();
            if ("ALL".equalsIgnoreCase(str) || "*".equals(str)) {
                return ItemFlag.values();
            }
            ItemFlag flag = resolveFlag(str);
            if (flag == null) {
                MenuLog.warn(plugin, "无法识别 ItemFlag '" + str + "'，已忽略");
                return null;
            }
            return new ItemFlag[]{flag};
        }
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            Set<ItemFlag> result = new LinkedHashSet<ItemFlag>();
            for (Object entry : list) {
                if (entry == null) {
                    continue;
                }
                String str = String.valueOf(entry).trim();
                if ("ALL".equalsIgnoreCase(str) || "*".equals(str)) {
                    return ItemFlag.values();
                }
                ItemFlag flag = resolveFlag(str);
                if (flag != null) {
                    result.add(flag);
                } else {
                    MenuLog.warn(plugin, "无法识别 ItemFlag '" + str + "'，已忽略");
                }
            }
            return result.toArray(new ItemFlag[result.size()]);
        }
        return null;
    }

    private static ItemFlag resolveFlag(String raw) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String upper = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        try {
            return ItemFlag.valueOf(upper);
        } catch (IllegalArgumentException ignored) {
        }
        if (!upper.startsWith("HIDE_")) {
            try {
                return ItemFlag.valueOf("HIDE_" + upper);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return null;
    }

    private static Map<String, Integer> parseEnchantments(Plugin plugin, Object raw) {
        Map<String, Integer> result = new LinkedHashMap<String, Integer>();
        Map<String, Object> asMap = asMap(raw);
        if (asMap != null) {
            for (Map.Entry<String, Object> entry : asMap.entrySet()) {
                if (StringUtil.isBlank(entry.getKey())) {
                    continue;
                }
                Integer level = parseInt(entry.getValue());
                result.put(entry.getKey().trim(), Integer.valueOf(level == null ? 1 : level.intValue()));
            }
            return result;
        }
        if (raw instanceof List) {
            for (Object each : (List<?>) raw) {
                if (each == null) {
                    continue;
                }
                String entry = String.valueOf(each).trim();
                if (entry.isEmpty()) {
                    continue;
                }
                String name = entry;
                int level = 1;
                boolean parsed = false;
                int colonSep = entry.lastIndexOf(':');
                if (colonSep > 0 && colonSep < entry.length() - 1) {
                    Integer tail = tryParseInt(entry.substring(colonSep + 1).trim());
                    if (tail != null) {
                        name = entry.substring(0, colonSep).trim();
                        level = tail.intValue();
                        parsed = true;
                    }
                }
                if (!parsed) {
                    int spaceSep = entry.lastIndexOf(' ');
                    if (spaceSep > 0 && spaceSep < entry.length() - 1) {
                        Integer tail = tryParseInt(entry.substring(spaceSep + 1).trim());
                        if (tail != null) {
                            name = entry.substring(0, spaceSep).trim();
                            level = tail.intValue();
                        }
                    }
                }
                if (!name.isEmpty()) {
                    result.put(name, Integer.valueOf(level));
                } else {
                    MenuLog.warn(plugin, "无法解析附魔配置 '" + entry + "'，已忽略");
                }
            }
        }
        return result;
    }

    private static Map<String, Object> sectionToMap(ConfigurationSection section) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (String key : section.getKeys(false)) {
            Object val = section.get(key);
            if (val instanceof ConfigurationSection) {
                map.put(key, sectionToMap((ConfigurationSection) val));
            } else {
                map.put(key, val);
            }
        }
        return map;
    }

    private static Map<String, Object> normalizeMap(Map<?, ?> raw) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (Map.Entry<?, ?> entry : raw.entrySet()) {
            if (entry.getKey() == null) {
                continue;
            }
            String key = String.valueOf(entry.getKey());
            Object val = entry.getValue();
            if (val instanceof ConfigurationSection) {
                map.put(key, sectionToMap((ConfigurationSection) val));
            } else {
                map.put(key, val);
            }
        }
        return map;
    }

    private static Map<String, Object> asMap(Object obj) {
        if (obj instanceof ConfigurationSection) {
            return sectionToMap((ConfigurationSection) obj);
        }
        if (obj instanceof Map) {
            return normalizeMap((Map<?, ?>) obj);
        }
        return null;
    }

    private static Object firstNonNull(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object value = map.get(key);
            if (value != null) {
                return value;
            }
        }
        return null;
    }

    private static Object firstScalar(Object raw) {
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            return list.isEmpty() ? null : list.get(0);
        }
        return raw;
    }

    private static String scalarString(Object raw) {
        Object val = firstScalar(raw);
        return val == null ? null : String.valueOf(val);
    }

    private static Integer parseInt(Object raw) {
        if (raw instanceof Number) {
            return Integer.valueOf(((Number) raw).intValue());
        }
        if (raw instanceof String) {
            return tryParseInt(((String) raw).trim());
        }
        return null;
    }

    private static Integer tryParseInt(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            return Integer.valueOf(Integer.parseInt(text));
        } catch (NumberFormatException ignored) {
            return null;
        }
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

    private static Integer parseHexRgb(String hex) {
        if (hex == null || hex.length() != 6) {
            return null;
        }
        try {
            return Integer.valueOf(Integer.parseInt(hex, 16) & 0xFFFFFF);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }
}
