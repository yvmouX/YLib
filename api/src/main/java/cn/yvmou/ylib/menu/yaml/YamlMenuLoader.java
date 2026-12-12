package cn.yvmou.ylib.menu.yaml;

import cn.yvmou.ylib.menu.Interaction;
import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuContainerType;
import cn.yvmou.ylib.menu.MenuDefinition;
import cn.yvmou.ylib.menu.MenuEventSpec;
import cn.yvmou.ylib.menu.MenuIconState;
import cn.yvmou.ylib.menu.MenuItemSpec;
import cn.yvmou.ylib.menu.action.ActionRouteMap;
import cn.yvmou.ylib.menu.action.MenuActionParser;
import cn.yvmou.ylib.menu.condition.MenuCondition;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.spi.MenuBackground;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.FileInputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 纯 YAML 菜单加载器（支持内存 {@link YamlConfiguration}、单文件与递归目录扫描，并向混合配置层复用通用解析逻辑）。
 */
public final class YamlMenuLoader {

    private static final Set<String> VISUAL_KEYS = new HashSet<String>(Arrays.asList(
            "material", "item", "name", "display-name", "lore", "lore-frames", "loreFrames",
            "frames", "amount", "custom-model-data", "customModelData", "item-model", "itemModel",
            "hide-tooltip", "hideTooltip", "glow", "flags", "item-flags", "hide-flags",
            "unbreakable", "damage", "durability", "enchantments", "enchants",
            "color", "skull", "head", "skull-owner", "potion-type", "potion", "potionType",
            "pdc", "real-item", "realItem"
    ));

    private YamlMenuLoader() {
    }

    // ---------- 公开加载入口 ----------

    /** 从内存 {@link YamlConfiguration} 解析并注册纯 YAML 菜单。 */
    public static MenuDefinition loadYaml(Plugin plugin, String id, YamlConfiguration yaml) {
        if (yaml == null) {
            throw new MenuConfigException("YamlConfiguration 不能为 null");
        }
        YamlMenuSpec spec = parse(plugin, id, yaml);
        YamlMenuTemplate template = new YamlMenuTemplate(plugin, spec, null, id);
        return MenuRegistry.registerYaml(plugin, template);
    }

    /** 从磁盘 YAML 文件按 UTF-8 解析并注册纯 YAML 菜单（支持后续热重载）。 */
    public static MenuDefinition loadFile(Plugin plugin, File file) {
        return loadFile(plugin, file, stripExtension(file == null ? null : file.getName()));
    }

    private static MenuDefinition loadFile(Plugin plugin, File file, String defaultId) {
        if (file == null || !file.isFile()) {
            throw new MenuConfigException("YAML 菜单文件不存在: " + (file == null ? "null" : file.getPath()));
        }
        YamlConfiguration yaml = loadUtf8Yaml(file);
        YamlMenuSpec spec = parse(plugin, defaultId, yaml);
        YamlMenuTemplate template = new YamlMenuTemplate(plugin, spec, file, defaultId);
        return MenuRegistry.registerYaml(plugin, template);
    }

    /**
     * 递归扫描目录下的所有 {@code .yml} / {@code .yaml} 菜单文件并逐一注册。
     * 单个文件解析或校验失败仅记录警告日志并隔离跳过，绝不影响同目录其余菜单的加载。
     */
    public static List<MenuDefinition> loadDirectory(Plugin plugin, File dir) {
        if (dir == null || !dir.isDirectory()) {
            return Collections.emptyList();
        }
        List<File> files = new ArrayList<File>();
        collectYamlFiles(dir, files);
        if (files.isEmpty()) {
            return Collections.emptyList();
        }
        Collections.sort(files, new Comparator<File>() {
            @Override
            public int compare(File a, File b) {
                return a.getPath().compareTo(b.getPath());
            }
        });
        List<MenuDefinition> loaded = new ArrayList<MenuDefinition>(files.size());
        for (File file : files) {
            String defaultId = relativeId(dir, file);
            try {
                MenuDefinition def = loadFile(plugin, file, defaultId);
                if (def != null) {
                    loaded.add(def);
                }
            } catch (RuntimeException failure) {
                MenuLog.warn(plugin, "加载 YAML 菜单失败 (" + defaultId + "): " + failure.getMessage());
            }
        }
        return Collections.unmodifiableList(loaded);
    }

    /** 将 {@link YamlConfiguration} 解析为不可变 {@link YamlMenuSpec}（不写入注册表）。 */
    public static YamlMenuSpec parse(Plugin plugin, String defaultId, YamlConfiguration yaml) {
        if (yaml == null) {
            throw new MenuConfigException("YamlConfiguration 不能为 null");
        }
        String rawId = yaml.getString("id");
        String id = !StringUtil.isBlank(rawId) ? rawId.trim() : (defaultId == null ? "" : defaultId.trim());
        if (id.isEmpty()) {
            throw new MenuConfigException("纯 YAML 菜单缺少 id（且未提供默认 ID）");
        }

        // 容器类型
        MenuContainerType containerType = MenuContainerType.CHEST;
        String rawType = yaml.getString("type");
        if (!StringUtil.isBlank(rawType)) {
            MenuContainerType parsedType = MenuContainerType.parse(rawType);
            if (parsedType != null) {
                containerType = parsedType;
            } else {
                MenuLog.warn(plugin, "菜单 '" + id + "' 无法识别容器类型 '" + rawType + "'，已回退 CHEST");
            }
        }

        // 标题 / 基岩标题 / 底板 / 刷新周期
        List<String> titleFrames = parseTitleFrames(yaml.get("title"));
        String bedrockTitle = stringOf(firstNonNull(yaml, "bedrock-title", "bedrock_title", "bedrockTitle"));
        int titleUpdateTicks = intOrDefault(firstNonNull(yaml, "title-update", "title_update", "titleUpdate"), 0);
        MenuBackground background = parseBackground(yaml.get("background"));

        // options
        Map<String, Object> options = toMap(yaml.get("options"));
        Interaction interaction = Interaction.READ_ONLY;
        Object rawInteraction = options != null ? options.get("interaction") : null;
        if (rawInteraction == null) {
            rawInteraction = yaml.get("interaction");
        }
        if (rawInteraction != null) {
            interaction = parseInteraction(plugin, rawInteraction);
        }

        int defaultUpdateTicks = intOrDefault(
                options != null ? firstNonNull(options, "update", "default-update", "default_update") : null,
                intOrDefault(yaml.get("update"), 0));
        boolean delayedRefresh = Boolean.TRUE.equals(parseBoolean(
                options != null ? firstNonNull(options, "delayed-refresh", "delayed_refresh", "delayedRefresh") : null));
        long sessionTtl = longOrDefault(
                options != null ? firstNonNull(options, "session-ttl", "session_ttl", "sessionTtl") : null,
                1800L);
        Object rawFiller = options != null ? firstNonNull(options, "filler", "fill-empty", "fill_empty") : null;
        Items filler = rawFiller == null ? null : parseFillerItem(plugin, rawFiller);

        int explicitRows = intOrDefault(
                options != null ? options.get("rows") : null,
                intOrDefault(yaml.get("rows"), 0));

        // args
        Map<String, String> defaultArgs = parseStringMap(yaml.get("args"));

        // layouts / layout
        List<String[]> layouts = parseLayouts(yaml.get("layouts"), yaml.get("layout"));
        if (layouts.isEmpty()) {
            int fallbackRows = containerType.minRows() == containerType.maxRows()
                    ? containerType.minRows() : explicitRows;
            if (fallbackRows >= containerType.minRows() && fallbackRows <= containerType.maxRows()) {
                layouts = Collections.singletonList(buildEmptyDotLayout(fallbackRows, containerType.columns()));
            } else {
                throw new MenuConfigException("YAML 菜单 '" + id + "' 缺少 layout / layouts 定义");
            }
        }

        // events
        MenuEventSpec events = MenuEventSpec.parse(plugin, yaml.get("events"));

        // symbols: 兼容 items 与 icons 顶层节点
        Map<String, YamlMenuSpec.SymbolSpec> symbolSpecs = new LinkedHashMap<String, YamlMenuSpec.SymbolSpec>();
        parseSymbolSection(plugin, yaml.getConfigurationSection("items"), symbolSpecs);
        parseSymbolSection(plugin, yaml.getConfigurationSection("icons"), symbolSpecs);

        return new YamlMenuSpec(
                id,
                containerType,
                titleFrames,
                bedrockTitle,
                background,
                titleUpdateTicks,
                defaultUpdateTicks,
                layouts,
                symbolSpecs,
                events,
                defaultArgs,
                interaction,
                delayedRefresh,
                sessionTtl,
                filler);
    }

    // ---------- 可复用的 YAML 结构解析器（同时供 MenuConfigLoader 混合模式复用） ----------

    /** 按 UTF-8 安全读取磁盘 YAML 文件。 */
    public static YamlConfiguration loadUtf8Yaml(File file) {
        YamlConfiguration yaml = new YamlConfiguration();
        InputStreamReader reader = null;
        try {
            reader = new InputStreamReader(new FileInputStream(file), StandardCharsets.UTF_8);
            yaml.load(reader);
            return yaml;
        } catch (Exception failure) {
            throw new MenuConfigException(file.getName() + " 读不出来: " + failure.getMessage(), failure);
        } finally {
            if (reader != null) {
                try {
                    reader.close();
                } catch (Exception ignored) {
                }
            }
        }
    }

    /** 解析标题（支持单字符串或帧列表）。 */
    public static List<String> parseTitleFrames(Object raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            List<String> frames = new ArrayList<String>(list.size());
            for (Object entry : list) {
                frames.add(entry == null ? "" : String.valueOf(entry));
            }
            return frames;
        }
        return Collections.singletonList(String.valueOf(raw));
    }

    /** 解析位图底板 {@code background} 配置。 */
    public static MenuBackground parseBackground(Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof MenuBackground) {
            return (MenuBackground) raw;
        }
        if (raw instanceof String) {
            String image = ((String) raw).trim();
            return image.isEmpty() ? null : new MenuBackground(image, 0, 0, null);
        }
        Map<String, Object> map = toMap(raw);
        if (map == null || map.isEmpty()) {
            return null;
        }
        String image = stringOf(firstNonNull(map, "image", "texture", "id", "glyph"));
        if (StringUtil.isBlank(image)) {
            return null;
        }
        int shift = intOrDefault(firstNonNull(map, "shift", "offset", "x"), 0);
        int backShift = intOrDefault(firstNonNull(map, "back-shift", "back_shift", "backShift", "reset"), 0);
        String bedrockFallback = stringOf(firstNonNull(map, "bedrock-fallback", "bedrock_fallback", "bedrockFallback"));
        return new MenuBackground(image.trim(), shift, backShift, bedrockFallback);
    }

    /** 解析 {@code layouts}（二维列表）或 {@code layout}（一维行列表）。 */
    public static List<String[]> parseLayouts(Object rawLayouts, Object rawSingleLayout) {
        if (rawLayouts instanceof List) {
            List<?> outer = (List<?>) rawLayouts;
            if (!outer.isEmpty()) {
                if (outer.get(0) instanceof List) {
                    List<String[]> pages = new ArrayList<String[]>(outer.size());
                    for (Object each : outer) {
                        if (each instanceof List) {
                            String[] rows = toRowArray((List<?>) each);
                            if (rows.length > 0) {
                                pages.add(rows);
                            }
                        }
                    }
                    if (!pages.isEmpty()) {
                        return pages;
                    }
                } else {
                    String[] single = toRowArray(outer);
                    if (single.length > 0) {
                        return Collections.singletonList(single);
                    }
                }
            }
        }
        if (rawSingleLayout instanceof List) {
            String[] single = toRowArray((List<?>) rawSingleLayout);
            if (single.length > 0) {
                return Collections.singletonList(single);
            }
        }
        return Collections.emptyList();
    }

    /** 解析直接槽位 {@code slot} / {@code slots}（支持整数、列表、逗号分隔与 {@code start-end} 区间）。 */
    public static List<Integer> parseDirectSlots(Plugin plugin, Object rawSlot, Object rawSlots) {
        Set<Integer> result = new LinkedHashSet<Integer>();
        collectSlots(plugin, rawSlot, result);
        collectSlots(plugin, rawSlots, result);
        return result.isEmpty() ? Collections.<Integer>emptyList() : new ArrayList<Integer>(result);
    }

    /** 解析多态条件态图标列表（{@code icons: [...]} 或 {@code states: [...]}）。 */
    public static List<MenuIconState> parseConditionalIcons(Plugin plugin, Object rawIconsList, Items baseDefaults) {
        if (!(rawIconsList instanceof List)) {
            return Collections.emptyList();
        }
        List<?> list = (List<?>) rawIconsList;
        List<MenuIconState> states = new ArrayList<MenuIconState>(list.size());
        for (Object element : list) {
            Map<String, Object> map = toMap(element);
            if (map == null || map.isEmpty()) {
                continue;
            }
            String stateId = stringOf(map.get("id"));
            Object condRaw = firstNonNull(map, "condition", "cond");
            MenuCondition condition = condRaw == null ? null : MenuConditions.parse(plugin, condRaw);
            int update = intOrDefault(firstNonNull(map, "update", "update-ticks", "update_ticks"), 0);
            ActionRouteMap actions = map.containsKey("actions")
                    ? MenuActionParser.parseRoutes(plugin, map.get("actions"))
                    : ActionRouteMap.EMPTY;

            List<Items> frames = Collections.emptyList();
            Items primary = baseDefaults;
            if (hasVisualKeys(map) || baseDefaults != null) {
                List<Items> parsed = MenuItemSpec.parseFrames(plugin, map, baseDefaults);
                if (!parsed.isEmpty()) {
                    primary = parsed.get(0);
                    if (parsed.size() > 1) {
                        frames = parsed;
                    }
                }
            }
            states.add(new MenuIconState(stateId, condition, primary, frames, actions, update));
        }
        return states;
    }

    /** 解析交互策略。 */
    public static Interaction parseInteraction(Plugin plugin, Object raw) {
        if (raw instanceof Interaction) {
            return (Interaction) raw;
        }
        String text = stringOf(raw);
        if (StringUtil.isBlank(text)) {
            return Interaction.READ_ONLY;
        }
        String norm = text.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        try {
            return Interaction.valueOf(norm);
        } catch (IllegalArgumentException unknown) {
            MenuLog.warn(plugin, "无法识别交互策略 interaction='" + text + "'，已回退 READ_ONLY");
            return Interaction.READ_ONLY;
        }
    }

    /** 判断配置 Map 是否声明了任意物品视觉/属性键（用于区分纯条件态容器与带默认物品的符号）。 */
    public static boolean hasVisualKeys(Map<String, Object> map) {
        if (map == null || map.isEmpty()) {
            return false;
        }
        for (String key : map.keySet()) {
            if (VISUAL_KEYS.contains(key)) {
                return true;
            }
        }
        return false;
    }

    /** 解析 {@code args} 字符串键值映射。 */
    public static Map<String, String> parseStringMap(Object raw) {
        Map<String, Object> map = toMap(raw);
        if (map == null || map.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> result = new LinkedHashMap<String, String>(map.size());
        for (Map.Entry<String, Object> entry : map.entrySet()) {
            if (!StringUtil.isBlank(entry.getKey())) {
                result.put(entry.getKey().trim(), entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
            }
        }
        return result;
    }

    /** 解析兜底填充物品（支持单字符串材质或完整物品 Map/Section）。 */
    public static Items parseFillerItem(Plugin plugin, Object raw) {
        if (raw == null) {
            return null;
        }
        if (raw instanceof String) {
            Map<String, Object> single = new LinkedHashMap<String, Object>(2);
            single.put("material", raw);
            single.put("name", " ");
            return MenuItemSpec.parseItem(plugin, single, null);
        }
        Map<String, Object> map = toMap(raw);
        return map == null ? null : MenuItemSpec.parseItem(plugin, map, null);
    }

    // ---------- 内部解析辅助 ----------

    private static void parseSymbolSection(Plugin plugin, ConfigurationSection section,
                                           Map<String, YamlMenuSpec.SymbolSpec> out) {
        if (section == null) {
            return;
        }
        for (String key : section.getKeys(false)) {
            ConfigurationSection itemSec = section.getConfigurationSection(key);
            if (itemSec == null) {
                Object raw = section.get(key);
                if (raw instanceof String) {
                    Map<String, Object> single = new LinkedHashMap<String, Object>(2);
                    single.put("material", raw);
                    Items item = MenuItemSpec.parseItem(plugin, single, null);
                    out.put(key, new YamlMenuSpec.SymbolSpec(
                            key, key, item, Collections.<Items>emptyList(),
                            Collections.<MenuIconState>emptyList(), ActionRouteMap.EMPTY,
                            0, Collections.<Integer>emptyList(), null));
                }
                continue;
            }
            Map<String, Object> map = toMap(itemSec);
            String explicitSymbol = stringOf(map.get("symbol"));
            String symbolName = !StringUtil.isBlank(explicitSymbol) ? explicitSymbol.trim() : key;
            int updateTicks = intOrDefault(firstNonNull(map, "update", "update-ticks", "update_ticks"), 0);
            List<Integer> directSlots = parseDirectSlots(plugin, map.get("slot"), map.get("slots"));
            ActionRouteMap actions = map.containsKey("actions")
                    ? MenuActionParser.parseRoutes(plugin, map.get("actions"))
                    : ActionRouteMap.EMPTY;

            Object nestedIcons = firstNonNull(map, "icons", "states");
            List<MenuIconState> conditionalIcons = parseConditionalIcons(plugin, nestedIcons, null);

            Object visibleRaw = map.get("visible");
            if (visibleRaw == null && conditionalIcons.isEmpty()) {
                visibleRaw = firstNonNull(map, "condition", "cond");
            }
            MenuCondition visibleCond = visibleRaw == null ? null : MenuConditions.parse(plugin, visibleRaw);

            Items primary = null;
            List<Items> frames = Collections.emptyList();
            if (hasVisualKeys(map)) {
                List<Items> parsedFrames = MenuItemSpec.parseFrames(plugin, map, null);
                if (!parsedFrames.isEmpty()) {
                    primary = parsedFrames.get(0);
                    if (parsedFrames.size() > 1) {
                        frames = parsedFrames;
                    }
                }
            }

            out.put(symbolName, new YamlMenuSpec.SymbolSpec(
                    symbolName, key, primary, frames, conditionalIcons,
                    actions, updateTicks, directSlots, visibleCond));
        }
    }

    private static void collectSlots(Plugin plugin, Object raw, Set<Integer> out) {
        if (raw == null) {
            return;
        }
        if (raw instanceof Number) {
            out.add(Integer.valueOf(((Number) raw).intValue()));
            return;
        }
        if (raw instanceof List) {
            for (Object entry : (List<?>) raw) {
                collectSlots(plugin, entry, out);
            }
            return;
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return;
        }
        String[] parts = text.split(",");
        for (String part : parts) {
            String token = part.trim();
            if (token.isEmpty()) {
                continue;
            }
            int dash = token.indexOf('-');
            if (dash > 0 && dash < token.length() - 1) {
                Integer start = tryParseInt(token.substring(0, dash).trim());
                Integer end = tryParseInt(token.substring(dash + 1).trim());
                if (start != null && end != null) {
                    int lo = Math.min(start.intValue(), end.intValue());
                    int hi = Math.max(start.intValue(), end.intValue());
                    for (int i = lo; i <= hi; i++) {
                        out.add(Integer.valueOf(i));
                    }
                    continue;
                }
            }
            Integer single = tryParseInt(token);
            if (single != null) {
                out.add(single);
            } else {
                MenuLog.warn(plugin, "无法解析槽位定义 '" + token + "'，已忽略");
            }
        }
    }

    private static String[] buildEmptyDotLayout(int rows, int columns) {
        StringBuilder row = new StringBuilder(columns);
        for (int c = 0; c < columns; c++) {
            row.append('.');
        }
        String line = row.toString();
        String[] layout = new String[rows];
        Arrays.fill(layout, line);
        return layout;
    }

    private static String[] toRowArray(List<?> list) {
        String[] rows = new String[list.size()];
        for (int i = 0; i < list.size(); i++) {
            Object item = list.get(i);
            rows[i] = item == null ? "" : String.valueOf(item);
        }
        return rows;
    }

    private static void collectYamlFiles(File dir, List<File> out) {
        File[] children = dir.listFiles();
        if (children == null) {
            return;
        }
        for (File child : children) {
            if (child.isDirectory()) {
                collectYamlFiles(child, out);
            } else if (child.isFile()) {
                String lower = child.getName().toLowerCase(Locale.ROOT);
                if (lower.endsWith(".yml") || lower.endsWith(".yaml")) {
                    out.add(child);
                }
            }
        }
    }

    private static String relativeId(File root, File file) {
        String rootPath = root.toPath().toAbsolutePath().normalize().toString();
        String filePath = file.toPath().toAbsolutePath().normalize().toString();
        String rel = filePath.startsWith(rootPath) ? filePath.substring(rootPath.length()) : file.getName();
        rel = rel.replace('\\', '/');
        while (rel.startsWith("/")) {
            rel = rel.substring(1);
        }
        return stripExtension(rel);
    }

    private static String stripExtension(String name) {
        if (name == null) {
            return "";
        }
        String lower = name.toLowerCase(Locale.ROOT);
        if (lower.endsWith(".yaml")) {
            return name.substring(0, name.length() - 5);
        }
        if (lower.endsWith(".yml")) {
            return name.substring(0, name.length() - 4);
        }
        return name;
    }

    public static Map<String, Object> toMap(Object raw) {
        if (raw instanceof ConfigurationSection) {
            ConfigurationSection section = (ConfigurationSection) raw;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (String key : section.getKeys(false)) {
                map.put(key, normalizeValue(section.get(key)));
            }
            return map;
        }
        if (raw instanceof Map) {
            Map<?, ?> src = (Map<?, ?>) raw;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (Map.Entry<?, ?> entry : src.entrySet()) {
                if (entry.getKey() != null) {
                    map.put(String.valueOf(entry.getKey()), normalizeValue(entry.getValue()));
                }
            }
            return map;
        }
        return null;
    }

    private static Object normalizeValue(Object val) {
        if (val instanceof ConfigurationSection) {
            return toMap(val);
        }
        if (val instanceof Map) {
            return toMap(val);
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

    private static Object firstNonNull(YamlConfiguration yaml, String... keys) {
        for (String key : keys) {
            if (yaml.contains(key)) {
                Object value = yaml.get(key);
                if (value != null) {
                    return value;
                }
            }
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

    private static String stringOf(Object val) {
        return val == null ? null : String.valueOf(val);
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

    private static int intOrDefault(Object raw, int fallback) {
        if (raw instanceof Number) {
            return ((Number) raw).intValue();
        }
        if (raw instanceof String) {
            Integer parsed = tryParseInt(((String) raw).trim());
            if (parsed != null) {
                return parsed.intValue();
            }
        }
        return fallback;
    }

    private static long longOrDefault(Object raw, long fallback) {
        if (raw instanceof Number) {
            return ((Number) raw).longValue();
        }
        if (raw instanceof String) {
            try {
                return Long.parseLong(((String) raw).trim());
            } catch (NumberFormatException ignored) {
            }
        }
        return fallback;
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
}
