package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.ActionKind;
import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuConfig;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuDefinition;
import cn.yvmou.ylib.menu.MenuTemplate;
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
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 配置文件层：代码给默认值，文件负责覆盖。
 *
 * <h2>覆盖规则（写死，不留含糊）</h2>
 * <b>配置优先于代码，覆盖粒度是「符号」，不是「槽位」。</b>
 * <table>
 *   <caption>合并语义</caption>
 *   <tr><th>情况</th><th>行为</th></tr>
 *   <tr><td>yml 缺某个符号</td><td>用代码默认值</td></tr>
 *   <tr><td>yml 缺某个字段（只写了 name）</td><td>该字段用代码默认值，其余字段合并</td></tr>
 *   <tr><td>yml 有布局里不存在的符号</td><td>忽略 + 启动 warning</td></tr>
 *   <tr><td>布局里有符号但 yml 没有</td><td>用代码默认值，不报错</td></tr>
 *   <tr><td>yml {@code version} &lt; 代码 {@code version}</td><td>跑迁移链，升版后<b>备份原文件</b>再写回</td></tr>
 *   <tr><td>yml {@code version} &gt; 代码 {@code version}</td><td><b>拒绝加载该文件</b>，提示升级插件</td></tr>
 *   <tr><td>yml 语法错误</td><td>启动失败并打印原因（<b>不静默降级</b>）</td></tr>
 * </table>
 *
 * <h2>「配置脏数据」与「代码写错」两种错误分开处理</h2>
 * 材质名认不出来、符号不在布局里这类属于**配置**问题：记警告、那一项回退默认值，界面照常能开
 * （一个键打错不该让整个菜单的自定义全丢）。而布局解析不了、perPage 与槽位数不匹配属于**代码**
 * 问题，在注册期就已经抛了。
 */
public final class MenuConfigLoader {

    /** 打进 jar 的只读内置配置前缀。 */
    private static final String RES_PREFIX = "res://";

    /** 布局的键名：与 {@code items} 并列的顶层键。 */
    private static final String KEY_LAYOUT = "layout";

    private MenuConfigLoader() {
    }

    /**
     * 读取（必要时生成）某份菜单的配置文件。
     * <p>
     * <b>读文件必须排在 {@code MenuBuilder.build} 之前</b>：文件里的 {@code layout} 决定容器怎么切，
     * 而定义一旦 build 出来就定稿了。因此本类拆成「先读」与「后合并 items」两段
     * （{@link #readItems}），{@code MenuRegistry} 按这个顺序调。
     *
     * @param plugin  宿主插件（定位 dataFolder、读 jar 内资源）
     * @param template 模板实例（迁移时可能要调用它身上的方法）
     * @param symbols 代码里声明过的符号（生成默认骨架时要按它写 items）
     * @param config  模板类上的注解
     * @return 可读的配置；没有可读的文件时返回 {@code null}（全部用代码默认值）
     */
    public static YamlConfiguration readAll(Plugin plugin, MenuTemplate template,
                                            Map<String, SymbolState> symbols, MenuConfig config) {
        String path = pathOf(template, config);
        boolean fromJar = path.startsWith(RES_PREFIX);
        YamlConfiguration yaml = fromJar
                ? readFromJar(plugin, path.substring(RES_PREFIX.length()))
                : readFromDisk(plugin, template, symbols, path, config.generateDefault(), config.version());
        if (yaml == null) {
            return null;     // 没有可读的文件：全部用代码默认值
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
            // 迁移完之后按新版本重新读一次，保证「迁移产物」与「后续读取」看到的是同一份
            yaml = fromJar ? readFromJar(plugin, path.substring(RES_PREFIX.length()))
                    : readFromDisk(plugin, template, symbols, path, false, config.version());
        }
        return yaml;
    }

    /**
     * 文件里的布局覆盖。
     * <p>
     * <b>整份校验、整份回退</b>：行数与每行的格数一起决定容器大小与分页容量，只认一半的布局
     * 没有任何意义——回退到代码里那份至少还是一个自洽的界面。这与「材质名写错只回退那一项」
     * 是同一条政策：代码写错当场抛，配置脏数据回退 + 警告，界面永远开得起来。
     *
     * @param yaml     {@link #readAll} 读到的配置；{@code null} 表示没有文件
     * @param declared 代码里声明过的符号名；布局里出现没声明过的符号属于配置写错（新增符号要动代码）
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

    /** 把 yml 里的 items 叠加到定义上；在 {@code MenuBuilder.build} 之后跑。 */
    public static void readItems(Plugin plugin, MenuDefinition definition, YamlConfiguration yaml,
                                 MenuConfig config) {
        if (yaml == null) {
            return;
        }
        String path = pathOf(definition.template(), config);
        mergeItems(plugin, definition, path, yaml);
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

    // ---------- 读文件 ----------

    /** 读磁盘上的配置；{@code generateDefault} 时缺文件会先生成一份默认骨架。 */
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
            // 语法错误一律抛：静默降级会让「我明明改了配置」变成一场排查噩梦
            throw new MenuConfigException(path + " 读不出来: " + failure.getMessage(), failure);
        }
        return yaml;
    }

    /** 读 jar 内的只读内置配置；没有就返回 {@code null}（全部用代码默认值）。 */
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
            // 关不上就算了，这里不是致命路径
        }
    }

    // ---------- 生成默认骨架 ----------

    /**
     * 按代码默认值生成一份配置。
     * <p>
     * 生成出来的是**能直接改的文件**：布局与每个符号的当前默认值都写上。
     * 收的是 {@code symbols} 而不是已解析的定义——读文件要发生在解析布局之前（布局本身在文件里）。
     */
    private static void writeDefaults(MenuTemplate template, Map<String, SymbolState> symbols,
                                      String path, File file, int version) {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("version", Integer.valueOf(version));
        writeLayout(yaml, template);

        for (SymbolState state : symbols.values()) {
            if (!isConfigurableItem(state)) {
                // 分页符号与成品物品（of(ItemStack) / ofStack）没有可覆盖的外观，写出来只会让人以为改了有用
                continue;
            }
            // 与「给老文件补键」共用同一段写入逻辑，两处的字段因此不可能漂移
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

    /**
     * 把代码里的布局写成一个**真键**：文件里这一份会覆盖代码，整份写坏则整份回退。
     * <p>
     * 生成的文件里没有注释（本库不往菜单配置里写说明），因此「本文件优先」这条只能靠文档交代——
     * 改完代码里的布局却没生效时，第一嫌疑就是文件里还留着旧的那一份。
     */
    private static void writeLayout(YamlConfiguration yaml, MenuTemplate template) {
        yaml.set(KEY_LAYOUT, Arrays.asList(template.layout()));
    }

    // ---------- 合并 ----------

    /** 把 yml 里的 items 叠加到定义上：写了的以文件为准，缺的回落代码默认值。 */
    private static void mergeItems(Plugin plugin, MenuDefinition definition, String path, YamlConfiguration yaml) {
        ConfigurationSection items = yaml.getConfigurationSection("items");
        if (items == null) {
            return;
        }
        Set<String> seen = new LinkedHashSet<String>();
        for (String key : items.getKeys(false)) {
            seen.add(key);
            SymbolState state = definition.stateByConfigKey(key);
            if (state == null) {
                MenuLog.warn(plugin, "配置项 items." + key + " 未在布局中使用，已忽略（" + path + "）");
                continue;
            }
            if (state.isPaged()) {
                MenuLog.warn(plugin, "items." + key + " 是分页符号：条目由数据决定，"
                        + "配置里的 material / name / lore 不生效（" + path + "）");
                continue;
            }
            ConfigurationSection section = items.getConfigurationSection(key);
            if (section == null) {
                MenuLog.warn(plugin, "items." + key + " 不是一段配置（缺 material / name / lore），已忽略（"
                        + path + "）");
                continue;
            }
            applyItem(plugin, definition, state, section, path, key);
            bindActions(plugin, state, section, path, key);
        }
        // 布局里没配的符号：用代码默认值，不报错（这是最正常的情况）
    }

    /**
     * 升级友好：把**代码里有、文件里还没有**的符号键补进文件。
     *
     * <h2>为什么值得写盘</h2>
     * 「缺的键回落代码默认值」保证了**运行**没问题，但服主打开文件看不到那一项——
     * 于是「这个菜单支持改哪些东西」只能靠翻文档。插件升级新增一个按钮时尤其明显：
     * 老配置文件里根本没有它的影子。
     *
     * <h2>三条自我约束</h2>
     * <ul>
     *   <li><b>只加不改</b>：文件里已有的键一律不碰——用户改过的值、用户写的注释全都留着；</li>
     *   <li><b>没变化就不写盘</b>：文件已完整时直接返回，免得每次启动 mtime 都变、
     *       让服主以为配置被动过；</li>
     *   <li><b>只在 {@code generateDefault = true} 时补</b>：那个开关的语义是「这个文件由 YLib 管」，
     *       关掉它表示文件由运维 / 版本控制提供，库不该往里写东西。</li>
     * </ul>
     *
     * @param generateDefault 来自 {@code @MenuConfig}；为 {@code false} 时只看不写
     */
    private static void fillMissing(Plugin plugin, MenuDefinition definition, String path,
                                    YamlConfiguration yaml, boolean generateDefault) {
        if (path.startsWith(RES_PREFIX)) {
            return;      // jar 内置只读配置：不落地、也不回写
        }
        boolean modified = false;
        int missing = 0;
        // 老文件里没有 layout：补上代码里那一份。与 items 同一条政策——
        // 「文件里看得见这个可改项」比「文件的键恰好跟代码一致」更重要；
        // 代价是补进去之后它就成为覆盖层（删掉这个键就交还给代码）。
        if (!yaml.contains(KEY_LAYOUT)) {
            writeLayout(yaml, definition.template());
            modified = true;
            missing++;
        }
        for (SymbolState state : definition.symbols().values()) {
            if (!isConfigurableItem(state)) {
                // 分页符号与成品物品（of(ItemStack) / ofStack）没有可覆盖的外观（与生成骨架时的口径一致）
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
            // 写不进去不算致命：运行期用的是代码默认值，界面照常
            MenuLog.warn(plugin, path + " 补齐配置项失败: " + failure.getMessage());
        }
    }

    /** 补一个符号缺失的键；返回是否真的动了文件。 */
    private static boolean fillMissingItem(YamlConfiguration yaml, SymbolState state) {
        String base = "items." + state.configKey();
        Items items = state.items();

        // 整项缺失：连键带默认值一起写进去
        if (!yaml.contains(base)) {
            writeItem(yaml, base, items);
            return true;
        }

        // 项在、个别字段缺：只补缺的那些（仅补代码里确实有默认值的字段，避免写入 null 导致每次启动重复补齐）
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

    /** 把一个符号的默认外观写进 yaml；生成骨架与补键共用。 */
    private static void writeItem(YamlConfiguration yaml, String base, Items items) {
        // 动态材质的格子**不写** material 键：写死一个就等于把它钉住，而那正是代码里想避免的
        if (!items.dynamicMaterial() && items.material() != null) {
            yaml.set(base + ".material", items.material().name());
        }
        if (items.name() != null) {
            yaml.set(base + ".name", items.name());
        }
        yaml.set(base + ".lore", loreOf(items));
    }

    /** 是否有可通过配置文件覆盖的外观（分页符号、of(ItemStack) 与 ofStack 动态成品物品均不可覆盖）。 */
    private static boolean isConfigurableItem(SymbolState state) {
        if (state.isPaged()) {
            return false;
        }
        Items items = state.items();
        return items != null && items.rawStack() == null && !items.dynamicStack();
    }

    /** 空 lore 写成空列表（写入 {@code null} 会让 YAML 里整个键消失）。 */
    private static List<String> loreOf(Items items) {
        return items.lore() == null ? Collections.<String>emptyList()
                : new ArrayList<String>(items.lore());
    }

    /** 合并一格物品：逐个字段「文件里有就用文件，没有就回落代码默认值」。 */
    private static void applyItem(Plugin plugin, MenuDefinition definition, SymbolState state,
                                  ConfigurationSection section, String path, String key) {
        Items base = state.items();
        if (base == null) {
            MenuLog.warn(plugin, "items." + key + " 对应的符号没有代码默认物品，无法合并（" + path + "）");
            return;
        }
        if (base.rawStack() != null) {
            MenuLog.warn(plugin, "items." + key + " 对应的符号是 of(ItemStack) 直接接管的成品物品，"
                    + "配置覆盖不生效（" + path + "）");
            return;
        }
        if (base.dynamicStack()) {
            boolean hasVisualOverride = section.isString("material")
                    || section.isString("name")
                    || (section.isList("lore") && !section.getStringList("lore").isEmpty());
            if (hasVisualOverride) {
                MenuLog.warn(plugin, "items." + key + " 对应的符号是 ofStack(函数) 动态生成的成品物品，"
                        + "配置里的 material / name / lore 不生效（" + path + "）");
            }
            return;
        }

        // 从**代码默认值那一份**起步（不是只取它的材质）：这样文件没写的字段天然回落到默认值
        Items.Builder builder = Items.basedOn(base);
        if (section.isString("material")) {
            String material = section.getString("material");
            if (base.dynamicMaterial()) {
                // 动态材质的格子：材质是数据而不是外观，写死它等于把「跟着数据变」这件事关掉
                MenuLog.warn(plugin, "items." + key + " 的材质由代码按数据算（of(函数)），"
                        + "配置里的 material 不生效（" + path + "）");
            } else {
                Material resolved = Items.resolve(material);
                // 认不出来 → 用代码默认材质并警告，而不是整条不生效：一个名字打错不该丢掉整格的文案
                if (resolved == null) {
                    MenuLog.warn(plugin, "items." + key + ".material 认不出来: " + material + Items.suggest(material)
                            + "，先用代码默认材质（" + path + "）");
                } else {
                    // 只把材质这一项标成「文件给的」；名字 / lore 仍走同一套回落规则
                    builder = Items.of(resolved);
                }
            }
        }
        if (section.isString("name")) {
            builder.name(section.getString("name"));
        }
        if (section.isList("lore")) {
            List<String> lore = section.getStringList("lore");
            builder.lore(lore.toArray(new String[lore.size()]));
        }
        state.overrideItems(builder.resolve(base));
    }

    /**
     * 绑定 yml 的 {@code actions}：一旦配了，它**完全接管**这一格的点击行为。
     */
    private static void bindActions(Plugin plugin, SymbolState state, ConfigurationSection section,
                                    String path, String key) {
        if (!section.isList("actions")) {
            return;
        }
        List<ActionSpec> specs = parseActions(plugin, section, path, key);
        if (specs.isEmpty()) {
            return;
        }
        if (state.hasClick()) {
            MenuLog.warn(plugin, "items." + key + " 配了 actions，代码里的 onClick 被忽略（" + path + "）");
        }
        state.actionClick(ActionBinder.bind(specs, MenuActionsHolder.get(plugin)));
    }

    /** 解析 {@code actions} 列表；单条坏掉只跳过那一条并记警告，不让整个插件启动失败。 */
    private static List<ActionSpec> parseActions(Plugin plugin, ConfigurationSection section, String path, String key) {
        List<ActionSpec> specs = new ArrayList<ActionSpec>();
        List<?> raw = section.getList("actions");
        if (raw == null) {
            return specs;
        }
        for (Object element : raw) {
            if (!(element instanceof java.util.Map)) {
                MenuLog.warn(plugin, "items." + key + ".actions 里有一项不是「type: ...」这种写法，已跳过（"
                        + path + "）");
                continue;
            }
            java.util.Map<?, ?> map = (java.util.Map<?, ?>) element;
            Object type = map.get("type");
            ActionKind kind = ActionKind.parse(type == null ? null : String.valueOf(type));
            if (kind == null) {
                MenuLog.warn(plugin, "items." + key + ".actions 里有认不出来的 type: " + type
                        + "（可用：" + ActionKind.describeAll() + "）（" + path + "）");
                continue;
            }
            String parameter = kind.parameter();
            String argument = parameter == null ? null : string(map.get(parameter));
            if (parameter != null && (argument == null || argument.isEmpty())) {
                MenuLog.warn(plugin, "items." + key + ".actions 的 " + kind.name().toLowerCase(java.util.Locale.ROOT)
                        + " 缺参数 " + parameter + "，已跳过（" + path + "）");
                continue;
            }
            specs.add(new ActionSpec(kind, argument, 0));
        }
        return specs;
    }

    private static String string(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    /** 认不认识的顶层键：记一条警告（可能是旧版本留下的），不影响其余部分。 */
    private static void rejectUnknownTopLevelKeys(Plugin plugin, String path, YamlConfiguration yaml) {
        Set<String> known = new LinkedHashSet<String>(Arrays.asList("version", KEY_LAYOUT, "items"));
        for (String key : yaml.getKeys(false)) {
            if (!known.contains(key)) {
                MenuLog.warn(plugin, path + " 里有不认识的顶层键 " + key + "（不生效；可能是旧版本留下的）");
            }
        }
    }

    // ---------- 版本迁移 ----------

    /**
     * 跑迁移链并写回文件。
     * <p>
     * 迁移前先把原文件备份成 {@code <名字>.v<旧版本>.bak}：迁移一旦写错，服主至少还能拿回原文件。
     * 迁移函数由 {@link MenuConfig#migrate()} 指名，签名是
     * {@code static void 名字(YamlConfiguration yaml)}——不带实例是因为它操作的是文件内容，
     * 而不是某个菜单实例的状态。
     */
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
            // 内置只读配置：迁移结果不落地，只在本进程内生效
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

    /** 调用模板类上的迁移函数；找不到 / 签名不对都当场抛（那是代码 bug）。 */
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
        String lower = name.toLowerCase(java.util.Locale.ROOT);
        if (!lower.endsWith(".yml") && !lower.endsWith(".yaml")) {
            name = name + ".yml";
        }
        File folder = plugin == null ? new File(".") : plugin.getDataFolder();
        return new File(folder, name);
    }
}
