package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuBuilder;
import cn.yvmou.ylib.menu.MenuConfig;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuContainerType;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.MenuDefinition;
import cn.yvmou.ylib.menu.MenuEventSpec;
import cn.yvmou.ylib.menu.MenuIconState;
import cn.yvmou.ylib.menu.MenuItemSpec;
import cn.yvmou.ylib.menu.MenuTemplate;
import cn.yvmou.ylib.menu.SymbolBinder;
import cn.yvmou.ylib.menu.action.ActionRouteMap;
import cn.yvmou.ylib.menu.action.MenuActionParser;
import cn.yvmou.ylib.menu.condition.MenuCondition;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import cn.yvmou.ylib.menu.spi.MenuBackground;
import cn.yvmou.ylib.menu.yaml.YamlMenuLoader;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Material;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;

/**
 * 配置文件层（{@code @MenuConfig} 混合模式）：代码给默认值，文件负责覆盖与扩展静态符号。
 * <p>
 * 支持全套 Menu v2 顶层键（{@code id}/{@code type}/{@code title}/{@code bedrock-title}/{@code title-update}/
 * {@code background}/{@code layout}/{@code layouts}/{@code items}/{@code icons}/{@code events}/{@code options}/{@code args}）、
 * {@link MenuItemSpec} 全属性、多态条件态 {@code icons}、帧动画与分键位 {@code actions}；
 * 同时完整保持既有默认骨架生成、{@code fillMissing} 幂等与非法布局整份回退契约。
 */
public final class MenuConfigLoader {

    /** 打进 jar 的只读内置配置前缀。 */
    private static final String RES_PREFIX = "res://";

    /** 单布局的键名。 */
    private static final String KEY_LAYOUT = "layout";

    /** 多布局的键名。 */
    private static final String KEY_LAYOUTS = "layouts";

    /** 全部合法顶层键集合。 */
    private static final Set<String> KNOWN_TOP_LEVEL_KEYS = new LinkedHashSet<String>(Arrays.asList(
            "version", "id", "type", "title", "bedrock-title", "title-update", "background",
            KEY_LAYOUT, KEY_LAYOUTS, "items", "icons", "events", "options", "args"
    ));

    private MenuConfigLoader() {
    }

    /**
     * 读取（必要时生成）某份菜单的配置文件。
     */
    public static YamlConfiguration readAll(Plugin plugin, MenuTemplate template,
                                            Map<String, SymbolState> symbols, MenuConfig config) {
        String path = pathOf(template, config);
        boolean fromJar = path.startsWith(RES_PREFIX);
        YamlConfiguration yaml = fromJar
                ? readFromJar(plugin, path.substring(RES_PREFIX.length()))
                : readFromDisk(plugin, template, symbols, path, config.generateDefault(), config.version());
        if (yaml == null) {
            return null;
        }

        int codeVersion = config.version();
        int fileVersion = yaml.getInt("version", codeVersion);

        if (fileVersion > codeVersion) {
            throw new MenuConfigException(path + " 的 version=" + fileVersion
                    + " 比代码的 version=" + codeVersion + " 新：请升级插件（或把 version 改回 "
                    + codeVersion + "）");
        }
        if (fileVersion < codeVersion) {
            migrate(plugin, template, path, yaml, config, fileVersion);
            yaml = fromJar ? readFromJar(plugin, path.substring(RES_PREFIX.length()))
                    : readFromDisk(plugin, template, symbols, path, false, config.version());
        }
        return yaml;
    }

    /**
     * 单布局覆盖读取（保留原有公开签名）。
     */
    public static String[] readLayout(Plugin plugin, YamlConfiguration yaml, String path, MenuTemplate template,
                                      Set<String> declared) {
        String[] defaults = template.layout();
        if (yaml == null || !yaml.contains(KEY_LAYOUT)) {
            return defaults;
        }
        String[] candidate = yaml.getStringList(KEY_LAYOUT).toArray(new String[0]);
        try {
            LayoutParser.Result parsed = LayoutParser.parse(candidate, template.columns());
            for (String symbol : parsed.slotsBySymbol().keySet()) {
                if (!declared.contains(symbol)) {
                    throw new MenuConfigException("符号 '" + symbol + "' 没有在代码里声明过"
                            + "（能用哪些符号由 declare() 决定，新增符号要动代码）");
                }
            }
            return candidate;
        } catch (MenuConfigException unusable) {
            MenuLog.warn(plugin, path + " 的 layout 用不了：" + unusable.getMessage() + "；已整份回退代码里的布局");
            return defaults;
        }
    }

    /**
     * 混合模式构建前准备：
     * <ol>
     *   <li>叠加 YAML 顶层元数据（{@code type}/{@code title}/{@code bedrock-title}/{@code title-update}/
     *       {@code background}/{@code options}/{@code args}/{@code events}）到 {@link MenuBuilder}；</li>
     *   <li>校验 {@code layouts} / {@code layout}（允许引用 YAML {@code items}/{@code icons} 中显式定义的静态符号，
     *       引用完全未知符号时仍整份回退代码布局并告警）；</li>
     *   <li>仅当 YAML 中未声明符号被生效布局引用或显式配置了 {@code slot}/{@code slots} 时才物化为额外静态符号。</li>
     * </ol>
     */
    public static List<String[]> prepareHybrid(Plugin plugin, MenuBuilder builder, YamlConfiguration yaml,
                                               String path, MenuTemplate template) {
        List<String[]> codeLayouts = template.layouts();
        if (codeLayouts == null || codeLayouts.isEmpty()) {
            codeLayouts = Collections.singletonList(template.layout());
        }
        if (yaml == null) {
            return codeLayouts;
        }

        applyTopLevelMetadata(plugin, builder, yaml, path);

        // 收集 YAML items / icons 节点中尚未在 Java declare() 声明的候选符号
        Map<String, ConfigurationSection> candidateYamlSymbols = new LinkedHashMap<String, ConfigurationSection>();
        collectYamlSymbolSections(builder, yaml.getConfigurationSection("items"), candidateYamlSymbols, plugin);
        collectYamlSymbolSections(builder, yaml.getConfigurationSection("icons"), candidateYamlSymbols, plugin);

        // 解析并校验候选布局（兼容多布局 layouts 与单布局 layout）
        MenuContainerType effectiveType = builder.containerType() != null
                ? builder.containerType()
                : (template.containerType() != null ? template.containerType() : MenuContainerType.CHEST);

        List<String[]> effectiveLayouts = codeLayouts;
        boolean hasYamlLayouts = yaml.contains(KEY_LAYOUTS) || yaml.contains(KEY_LAYOUT);
        if (hasYamlLayouts) {
            List<String[]> candidates = YamlMenuLoader.parseLayouts(yaml.get(KEY_LAYOUTS), yaml.get(KEY_LAYOUT));
            Set<String> allowedSymbols = new LinkedHashSet<String>(builder.symbols().keySet());
            allowedSymbols.addAll(candidateYamlSymbols.keySet());
            try {
                if (candidates.isEmpty()) {
                    throw new MenuConfigException("布局表是空的：至少要有一行");
                }
                for (String[] pageRows : candidates) {
                    LayoutParser.Result parsed = effectiveType.isChest()
                            ? LayoutParser.parse(pageRows, template.columns())
                            : LayoutParser.parse(pageRows, effectiveType);
                    for (String symbol : parsed.slotsBySymbol().keySet()) {
                        if (!allowedSymbols.contains(symbol)) {
                            throw new MenuConfigException("符号 '" + symbol + "' 没有在代码里声明过，也未在 YAML items/icons 中定义");
                        }
                    }
                }
                effectiveLayouts = candidates;
            } catch (MenuConfigException unusable) {
                MenuLog.warn(plugin, path + " 的 layout 用不了：" + unusable.getMessage() + "；已整份回退代码里的布局");
                effectiveLayouts = codeLayouts;
            }
        }

        // 收集生效布局中实际出现的符号
        Set<String> symbolsInEffectiveLayouts = new LinkedHashSet<String>();
        for (String[] pageRows : effectiveLayouts) {
            try {
                LayoutParser.Result parsed = effectiveType.isChest()
                        ? LayoutParser.parse(pageRows, template.columns())
                        : LayoutParser.parse(pageRows, effectiveType);
                symbolsInEffectiveLayouts.addAll(parsed.slotsBySymbol().keySet());
            } catch (MenuConfigException ignored) {
            }
        }

        // 仅当被布局引用或显式配置了 slot/slots 时，才将未在 Java 声明的 YAML 符号物化为额外静态符号
        for (Map.Entry<String, ConfigurationSection> entry : candidateYamlSymbols.entrySet()) {
            String key = entry.getKey();
            ConfigurationSection section = entry.getValue();
            List<Integer> directSlots = YamlMenuLoader.parseDirectSlots(plugin, section.get("slot"), section.get("slots"));
            if (symbolsInEffectiveLayouts.contains(key) || !directSlots.isEmpty()) {
                SymbolBinder binder = builder.extraSymbol(key, key);
                if (!directSlots.isEmpty()) {
                    binder.slots(directSlots);
                }
            }
        }

        return effectiveLayouts;
    }

    /** 把 yml 里的 items / icons 叠加到定义上；在 {@code MenuBuilder.build} 之后跑。 */
    public static void readItems(Plugin plugin, MenuDefinition definition, YamlConfiguration yaml,
                                 MenuConfig config) {
        if (yaml == null) {
            return;
        }
        String path = pathOf(definition.template(), config);
        mergeItemSection(plugin, definition, path, yaml.getConfigurationSection("items"), "items");
        mergeItemSection(plugin, definition, path, yaml.getConfigurationSection("icons"), "icons");
        // 升级友好：把代码里有、文件里还没有的键补进去（老配置文件因此不必手动改）
        fillMissing(plugin, definition, path, yaml, config.generateDefault());
        rejectUnknownTopLevelKeys(plugin, path, yaml);
    }

    /** {@code @MenuConfig.path} 的取值与检查；两条读取路径都要用。 */
    private static String pathOf(MenuTemplate template, MenuConfig config) {
        String path = config.path() == null ? "" : config.path().trim();
        if (path.isEmpty()) {
            throw new MenuConfigException(template.getClass().getName()
                    + " 的 @MenuConfig.path 是空的：不要配置文件就别标 @MenuConfig");
        }
        return path;
    }

    private static void applyTopLevelMetadata(Plugin plugin, MenuBuilder builder, YamlConfiguration yaml, String path) {
        String rawType = yaml.getString("type");
        if (!StringUtil.isBlank(rawType)) {
            MenuContainerType parsed = MenuContainerType.parse(rawType);
            if (parsed != null) {
                builder.containerType(parsed);
            } else {
                MenuLog.warn(plugin, path + " 无法识别容器类型 '" + rawType + "'，已忽略");
            }
        }
        if (yaml.contains("title")) {
            List<String> titles = YamlMenuLoader.parseTitleFrames(yaml.get("title"));
            if (!titles.isEmpty()) {
                builder.titleFrames(titles);
            }
        }
        if (yaml.contains("bedrock-title")) {
            builder.bedrockTitle(yaml.getString("bedrock-title"));
        }
        if (yaml.contains("title-update")) {
            builder.titleUpdate(yaml.getInt("title-update", 0));
        }
        if (yaml.contains("background")) {
            MenuBackground bg = YamlMenuLoader.parseBackground(yaml.get("background"));
            if (bg != null) {
                builder.background(bg);
            }
        }
        if (yaml.contains("args")) {
            Map<String, String> args = YamlMenuLoader.parseStringMap(yaml.get("args"));
            if (!args.isEmpty()) {
                builder.defaultArgs(args);
            }
        }
        if (yaml.contains("events")) {
            MenuEventSpec events = MenuEventSpec.parse(plugin, yaml.get("events"));
            if (!events.isEmpty()) {
                builder.events(events);
            }
        }
        ConfigurationSection options = yaml.getConfigurationSection("options");
        if (options != null) {
            if (options.contains("interaction")) {
                builder.interaction(YamlMenuLoader.parseInteraction(plugin, options.get("interaction")));
            }
            if (options.contains("update")) {
                builder.update(options.getInt("update", 0));
            }
            if (options.contains("delayed-refresh")) {
                builder.delayedRefresh(options.getBoolean("delayed-refresh", false));
            }
            if (options.contains("session-ttl")) {
                long ttl = options.getLong("session-ttl", 0L);
                if (ttl > 0L) {
                    builder.sessionTtl(ttl);
                }
            }
            if (options.contains("filler")) {
                Items filler = YamlMenuLoader.parseFillerItem(plugin, options.get("filler"));
                if (filler != null) {
                    builder.overrideFiller(filler);
                }
            }
        }
    }

    private static void collectYamlSymbolSections(MenuBuilder builder, ConfigurationSection root,
                                                  Map<String, ConfigurationSection> candidates,
                                                  Plugin plugin) {
        if (root == null) {
            return;
        }
        for (String key : root.getKeys(false)) {
            ConfigurationSection section = root.getConfigurationSection(key);
            if (section == null) {
                continue;
            }
            SymbolState existing = findExistingSymbol(builder, key);
            if (existing != null) {
                // 既有 Java 声明符号在 YAML 中附加了直接 slot/slots 时同步附加
                List<Integer> directSlots = YamlMenuLoader.parseDirectSlots(plugin, section.get("slot"), section.get("slots"));
                if (!directSlots.isEmpty()) {
                    existing.addDirectSlots(directSlots);
                }
                continue;
            }
            candidates.put(key, section);
        }
    }

    private static SymbolState findExistingSymbol(MenuBuilder builder, String key) {
        SymbolState byName = builder.symbols().get(key);
        if (byName != null) {
            return byName;
        }
        for (SymbolState state : builder.symbols().values()) {
            if (key.equals(state.configKey())) {
                return state;
            }
        }
        return null;
    }

    // ---------- 读文件 ----------

    private static YamlConfiguration readFromDisk(Plugin plugin, MenuTemplate template,
                                                  Map<String, SymbolState> symbols, String path,
                                                  boolean generateDefault, int version) {
        File file = fileOf(plugin, path);
        if (!file.isFile()) {
            if (!generateDefault) {
                return null;
            }
            writeDefaults(template, symbols, path, file, version);
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(file);
        } catch (Exception failure) {
            throw new MenuConfigException(path + " 读不出来: " + failure.getMessage(), failure);
        }
        return yaml;
    }

    private static YamlConfiguration readFromJar(Plugin plugin, String resource) {
        if (plugin == null) {
            return null;
        }
        InputStream stream = plugin.getResource(resource);
        if (stream == null) {
            return null;
        }
        YamlConfiguration yaml = new YamlConfiguration();
        try {
            yaml.load(new InputStreamReader(stream, StandardCharsets.UTF_8));
        } catch (Exception failure) {
            throw new MenuConfigException("jar 内置配置 " + resource + " 读不出来: "
                    + failure.getMessage(), failure);
        } finally {
            close(stream);
        }
        return yaml;
    }

    private static void close(InputStream stream) {
        try {
            stream.close();
        } catch (Exception ignored) {
        }
    }

    // ---------- 生成默认骨架 ----------

    private static void writeDefaults(MenuTemplate template, Map<String, SymbolState> symbols,
                                      String path, File file, int version) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("version", Integer.valueOf(version));
        writeLayout(yaml, template);

        for (SymbolState state : symbols.values()) {
            if (!isConfigurableItem(state)) {
                continue;
            }
            writeItem(yaml, "items." + state.configKey(), state.items());
        }

        File parent = file.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new MenuConfigException("创建目录失败: " + parent);
        }
        try {
            yaml.save(file);
        } catch (Exception failure) {
            throw new MenuConfigException("生成默认配置 " + path + " 失败: " + failure.getMessage(), failure);
        }
    }

    private static void writeLayout(YamlConfiguration yaml, MenuTemplate template) {
        yaml.set(KEY_LAYOUT, Arrays.asList(template.layout()));
    }

    // ---------- 合并 ----------

    private static void mergeItemSection(Plugin plugin, MenuDefinition definition, String path,
                                         ConfigurationSection items, String sectionName) {
        if (items == null) {
            return;
        }
        for (String key : items.getKeys(false)) {
            SymbolState state = definition.stateByConfigKey(key);
            if (state == null) {
                state = definition.stateOf(key);
            }
            if (state == null) {
                MenuLog.warn(plugin, "配置项 " + sectionName + "." + key + " 未在布局中使用，已忽略（" + path + "）");
                continue;
            }
            if (state.isPaged()) {
                MenuLog.warn(plugin, sectionName + "." + key + " 是分页符号：条目由数据决定，"
                        + "配置里的 material / name / lore 不生效（" + path + "）");
                continue;
            }
            ConfigurationSection section = items.getConfigurationSection(key);
            if (section == null) {
                MenuLog.warn(plugin, sectionName + "." + key + " 不是一段配置（缺 material / name / lore），已忽略（"
                        + path + "）");
                continue;
            }
            applyItem(plugin, state, section, path, sectionName, key);
            bindActions(plugin, state, section, path, sectionName, key);
            if (state.isYamlDeclared() && !state.hasVisual()) {
                MenuLog.warn(plugin, "符号 '" + state.symbol() + "' 未配置物品或条件态图标，它的槽位会留空（" + path + "）");
            }
        }
    }

    private static void fillMissing(Plugin plugin, MenuDefinition definition, String path,
                                    YamlConfiguration yaml, boolean generateDefault) {
        if (path.startsWith(RES_PREFIX)) {
            return;
        }
        boolean modified = false;
        int missing = 0;
        if (!yaml.contains(KEY_LAYOUT) && !yaml.contains(KEY_LAYOUTS)) {
            writeLayout(yaml, definition.template());
            modified = true;
            missing++;
        }
        for (SymbolState state : definition.symbols().values()) {
            if (state.isYamlDeclared() || !isConfigurableItem(state)) {
                continue;
            }
            if (yaml.contains("icons." + state.configKey())) {
                continue;
            }
            if (fillMissingItem(yaml, state)) {
                modified = true;
                missing++;
            }
        }
        if (!modified) {
            return;
        }
        if (!generateDefault) {
            MenuLog.warn(plugin, path + " 有 " + missing + " 个符号的配置项缺失，但 "
                    + "@MenuConfig(generateDefault = false)：本库不替你写这个文件");
            return;
        }
        File file = fileOf(plugin, path);
        try {
            yaml.save(file);
            MenuLog.warn(plugin, path + " 补齐了 " + missing + " 个新版本的配置项（已有的值都没动）");
        } catch (Exception failure) {
            MenuLog.warn(plugin, path + " 补齐配置项失败: " + failure.getMessage());
        }
    }

    private static boolean fillMissingItem(YamlConfiguration yaml, SymbolState state) {
        String base = "items." + state.configKey();
        Items items = state.items();

        if (!yaml.contains(base)) {
            writeItem(yaml, base, items);
            return true;
        }

        // 若管理员已改用 v2 多态条件图标 / 帧动画 / item 表达式覆写，不再回写旧版默认 material / name / lore
        if (yaml.contains(base + ".icons")
                || yaml.contains(base + ".states")
                || yaml.contains(base + ".frames")
                || yaml.contains(base + ".item")) {
            return false;
        }

        boolean modified = false;
        if (!items.dynamicMaterial() && items.material() != null && !yaml.contains(base + ".material")) {
            yaml.set(base + ".material", items.material().name());
            modified = true;
        }
        if (items.name() != null && !yaml.contains(base + ".name")) {
            yaml.set(base + ".name", items.name());
            modified = true;
        }
        if (!yaml.contains(base + ".lore")) {
            yaml.set(base + ".lore", loreOf(items));
            modified = true;
        }
        return modified;
    }

    private static void writeItem(YamlConfiguration yaml, String base, Items items) {
        if (!items.dynamicMaterial() && items.material() != null) {
            yaml.set(base + ".material", items.material().name());
        }
        if (items.name() != null) {
            yaml.set(base + ".name", items.name());
        }
        yaml.set(base + ".lore", loreOf(items));
    }

    private static boolean isConfigurableItem(SymbolState state) {
        if (state.isPaged()) {
            return false;
        }
        Items items = state.items();
        return items != null && items.rawStack() == null && !items.dynamicStack();
    }

    private static List<String> loreOf(Items items) {
        return items.lore() == null ? Collections.<String>emptyList()
                : new ArrayList<String>(items.lore());
    }

    /** 合并一格物品、多态条件图标、帧动画与定时周期。 */
    private static void applyItem(Plugin plugin, SymbolState state, ConfigurationSection section,
                                  String path, String sectionName, String key) {
        Items base = state.items();

        // 定时刷新周期
        if (section.contains("update")) {
            state.updateTicks(section.getInt("update", 0));
        } else if (section.contains("update-ticks")) {
            state.updateTicks(section.getInt("update-ticks", 0));
        }

        // 多态条件态 icons / states
        Object nestedIcons = section.contains("icons") ? section.get("icons") : section.get("states");
        if (nestedIcons instanceof List) {
            List<MenuIconState> parsedIcons = YamlMenuLoader.parseConditionalIcons(plugin, nestedIcons, null);
            if (!parsedIcons.isEmpty()) {
                state.conditionalIcons(parsedIcons);
            }
        }

        // 符号级显隐条件
        Object visibleRaw = section.get("visible");
        if (visibleRaw == null && state.conditionalIcons().isEmpty()) {
            visibleRaw = section.contains("condition") ? section.get("condition") : section.get("cond");
        }
        if (visibleRaw != null) {
            final MenuCondition cond = MenuConditions.parse(plugin, visibleRaw);
            state.visible(new Predicate<MenuContext>() {
                @Override
                public boolean test(MenuContext ctx) {
                    return cond.test(ctx);
                }
            });
        }

        if (base != null && base.rawStack() != null) {
            MenuLog.warn(plugin, sectionName + "." + key + " 对应的符号是 of(ItemStack) 直接接管的成品物品，"
                    + "配置覆盖不生效（" + path + "）");
            return;
        }
        if (base != null && base.dynamicStack()) {
            boolean hasVisualOverride = section.isString("material")
                    || section.isString("item")
                    || section.isString("name")
                    || (section.isList("lore") && !section.getStringList("lore").isEmpty());
            if (hasVisualOverride) {
                MenuLog.warn(plugin, sectionName + "." + key + " 对应的符号是 ofStack(函数) 动态生成的成品物品，"
                        + "配置里的 material / name / lore 不生效（" + path + "）");
            }
            return;
        }

        Map<String, Object> rawMap = YamlMenuLoader.toMap(section);
        if (rawMap == null || !YamlMenuLoader.hasVisualKeys(rawMap)) {
            if (base == null && state.conditionalIcons().isEmpty() && !state.isYamlDeclared()) {
                MenuLog.warn(plugin, sectionName + "." + key + " 对应的符号没有代码默认物品，无法合并（" + path + "）");
            }
            return;
        }

        // 对动态材质与未知原版材质保持既有清晰告警与精准回退语义
        Object matObj = rawMap.get("material");
        if (matObj instanceof String) {
            String material = ((String) matObj).trim();
            if (base != null && base.dynamicMaterial()) {
                MenuLog.warn(plugin, sectionName + "." + key + " 的材质由代码按数据算（of(函数)），"
                        + "配置里的 material 不生效（" + path + "）");
                rawMap.remove("material");
            } else if (!material.isEmpty()
                    && material.indexOf(':') < 0
                    && material.indexOf('{') < 0
                    && material.indexOf('%') < 0) {
                Material resolved = Items.resolve(material);
                if (resolved == null) {
                    MenuLog.warn(plugin, sectionName + "." + key + ".material 认不出来: "
                            + material + Items.suggest(material)
                            + "，先用代码默认材质（" + path + "）");
                    rawMap.remove("material");
                }
            }
        }

        List<Items> parsedFrames = MenuItemSpec.parseFrames(plugin, rawMap, base);
        if (!parsedFrames.isEmpty()) {
            state.overrideItems(parsedFrames.get(0));
            if (parsedFrames.size() > 1) {
                state.frames(parsedFrames);
            }
        }
    }

    /** 绑定 yml 的 {@code actions}（支持旧式列表与 v2 分键位路由 Map）。 */
    private static void bindActions(Plugin plugin, SymbolState state, ConfigurationSection section,
                                    String path, String sectionName, String key) {
        if (!section.contains("actions")) {
            return;
        }
        ActionRouteMap routes = MenuActionParser.parseRoutes(plugin, section.get("actions"));
        if (routes.isEmpty()) {
            return;
        }
        if (state.hasClick()) {
            MenuLog.warn(plugin, sectionName + "." + key + " 配了 actions，代码里的 onClick 被忽略（" + path + "）");
        }
        state.bindActionRoutes(routes, plugin);
    }

    /** 认不认识的顶层键：记一条警告（可能是旧版本留下的），不影响其余部分。 */
    private static void rejectUnknownTopLevelKeys(Plugin plugin, String path, YamlConfiguration yaml) {
        for (String key : yaml.getKeys(false)) {
            if (!KNOWN_TOP_LEVEL_KEYS.contains(key)) {
                MenuLog.warn(plugin, path + " 里有不认识的顶层键 " + key + "（不生效；可能是旧版本留下的）");
            }
        }
    }

    // ---------- 版本迁移 ----------

    private static void migrate(Plugin plugin, MenuTemplate template, String path,
                                YamlConfiguration yaml, MenuConfig config, int fileVersion) {
        String method = config.migrate();
        if (method == null || method.trim().isEmpty()) {
            MenuLog.warn(plugin, path + " 的 version=" + fileVersion + " 低于代码的 version=" + config.version()
                    + "，但没有声明 migrate：文件按原样读取");
            return;
        }
        invokeMigration(template, method.trim(), yaml);
        yaml.set("version", Integer.valueOf(config.version()));

        if (path.startsWith(RES_PREFIX)) {
            return;
        }
        File file = fileOf(plugin, path);
        File backup = new File(file.getParentFile(), file.getName() + ".v" + fileVersion + ".bak");
        try {
            java.nio.file.Files.copy(file.toPath(), backup.toPath(),
                    java.nio.file.StandardCopyOption.REPLACE_EXISTING);
            yaml.save(file);
        } catch (Exception failure) {
            throw new MenuConfigException(path + " 迁移后写回失败: " + failure.getMessage(), failure);
        }
        MenuLog.warn(plugin, path + " 已从 version=" + fileVersion + " 迁移到 " + config.version()
                + "，原文件备份为 " + backup.getName());
    }

    private static void invokeMigration(MenuTemplate template, String method, YamlConfiguration yaml) {
        Method found;
        try {
            found = template.getClass().getDeclaredMethod(method, YamlConfiguration.class);
        } catch (NoSuchMethodException missing) {
            throw new MenuConfigException(template.getClass().getName() + " 声明了 migrate=\"" + method
                    + "\"，但没有这个静态方法：期望签名是 static void " + method
                    + "(YamlConfiguration yaml)", missing);
        }
        try {
            found.setAccessible(true);
            found.invoke(null, yaml);
        } catch (ReflectiveOperationException failure) {
            throw new MenuConfigException(template.getClass().getName() + " 的迁移方法 " + method
                    + " 执行失败: " + failure.getCause(), failure);
        }
    }

    // ---------- 杂项 ----------

    private static File fileOf(Plugin plugin, String path) {
        String name = path.startsWith("/") || path.startsWith("\\") ? path.substring(1) : path;
        String lower = name.toLowerCase(Locale.ROOT);
        if (!lower.endsWith(".yml") && !lower.endsWith(".yaml")) {
            name = name + ".yml";
        }
        File folder = plugin == null ? new File(".") : plugin.getDataFolder();
        return new File(folder, name);
    }
}
