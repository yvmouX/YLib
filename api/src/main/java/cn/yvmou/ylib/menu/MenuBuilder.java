package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.LayoutParser;
import cn.yvmou.ylib.menu.internal.SymbolState;
import cn.yvmou.ylib.menu.spi.MenuBackground;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * 声明式构建器：{@code declare(MenuBuilder b)} 里用它把布局里的符号、多容器/多布局参数与事件说清楚。
 */
public final class MenuBuilder {

    /** 符号 → 声明。 */
    private final Map<String, SymbolState> symbols = new LinkedHashMap<String, SymbolState>();

    /** 兜底填充物；没设时为 {@code null}（留空）。 */
    private Items filler;

    /** 事件策略，默认 {@link Interaction#READ_ONLY}。 */
    private Interaction interaction = Interaction.READ_ONLY;

    /** 是否把 {@code refresh()} 推迟到下一 tick。 */
    private boolean delayedRefresh;

    private OpenHandler openHandler;
    private CloseHandler closeHandler;

    // ---------- Menu v2 元数据 ----------

    private MenuContainerType containerType;
    private List<String[]> layouts;
    private MenuBackground background;
    private List<String> titleFrames;
    private String bedrockTitle;
    private Integer titleUpdateTicks;
    private Integer defaultUpdateTicks;
    private MenuEventSpec events;
    private Map<String, String> defaultArgs;
    private Long sessionTtl;
    private boolean allowUndefinedDotAsEmpty;

    /** 由 {@code Menus.register} 创建。 */
    public MenuBuilder() {
    }

    // ---------- 符号 ----------

    /** 单字符符号：布局里可以裸写。 */
    public SymbolBinder symbol(char symbol) {
        return symbol(String.valueOf(symbol));
    }

    /** 多字符符号：布局里必须用反引号包裹。 */
    public SymbolBinder symbol(String name) {
        return symbol(name, name);
    }

    /** 声明符号并显式指定配置键：布局里叫 {@code name}，yml 覆盖时叫 {@code configKey}。 */
    public SymbolBinder symbol(char symbol, String configKey) {
        return symbol(String.valueOf(symbol), configKey);
    }

    public SymbolBinder symbol(String name, String configKey) {
        validateSymbol(name, configKey);
        SymbolState existing = symbols.get(name);
        if (existing != null) {
            throw new MenuConfigException("符号 '" + name + "' 被重复声明");
        }
        SymbolState state = new SymbolState(name, configKey);
        symbols.put(name, state);
        return new SymbolBinder(state);
    }

    /**
     * 声明额外静态符号（供混合模式 YAML 补充未在代码 {@code declare()} 中声明的符号使用）。
     * 若符号已存在则返回对应绑定器；新建时自动标记为 YAML 声明符号（不触发代码缺失补齐）。
     */
    public SymbolBinder extraSymbol(String name) {
        return extraSymbol(name, name);
    }

    public SymbolBinder extraSymbol(String name, String configKey) {
        validateSymbol(name, configKey);
        SymbolState existing = symbols.get(name);
        if (existing != null) {
            return new SymbolBinder(existing);
        }
        SymbolState state = new SymbolState(name, configKey);
        state.yamlDeclared(true);
        symbols.put(name, state);
        return new SymbolBinder(state);
    }

    private static void validateSymbol(String name, String configKey) {
        if (name == null || name.isEmpty()) {
            throw new MenuConfigException("符号名不能为空");
        }
        if (name.indexOf('`') >= 0) {
            throw new MenuConfigException("符号名不能含反引号：" + name + "（反引号是布局表的词法边界）");
        }
        if (configKey == null || configKey.trim().isEmpty()) {
            throw new MenuConfigException("符号 '" + name + "' 的配置键不能为空");
        }
    }

    // ---------- 兜底、策略与 v2 元数据 ----------

    /** 所有未被符号占用的槽位的兜底物品；只允许设置一次。 */
    public void fillEmpty(Items.Builder item) {
        if (item == null) {
            throw new MenuConfigException("fillEmpty(...) 传了 null");
        }
        if (this.filler != null) {
            throw new MenuConfigException("fillEmpty 只能设置一次");
        }
        this.filler = item.build();
    }

    /** 允许配置层覆盖兜底填充物（不触发重复设置报错）。 */
    public MenuBuilder overrideFiller(Items filler) {
        this.filler = filler;
        return this;
    }

    /** 事件策略；默认 {@link Interaction#READ_ONLY}。 */
    public void interaction(Interaction mode) {
        if (mode == null) {
            throw new MenuConfigException("interaction(...) 传了 null");
        }
        this.interaction = mode;
    }

    /** 把 {@code refresh()} 推迟到下一 tick 执行。 */
    public void delayedRefresh(boolean enabled) {
        this.delayedRefresh = enabled;
    }

    /** 打开回调：{@code (viewer, inventory, session)}，每次打开触发一次。 */
    public void onOpen(OpenHandler handler) {
        this.openHandler = handler;
    }

    /** 关闭回调：{@code (viewer, inventory, reason, session)}，每次打开只触发一次。 */
    public void onClose(CloseHandler handler) {
        this.closeHandler = handler;
    }

    /** 设置容器类型（覆盖 {@link MenuTemplate#containerType()}）。 */
    public MenuBuilder containerType(MenuContainerType type) {
        this.containerType = type;
        return this;
    }

    /** 设置多布局页（覆盖 {@link MenuTemplate#layouts()}）。 */
    public MenuBuilder layouts(List<String[]> layouts) {
        if (layouts == null || layouts.isEmpty()) {
            this.layouts = null;
        } else {
            List<String[]> copy = new ArrayList<String[]>(layouts.size());
            for (String[] page : layouts) {
                if (page != null) {
                    copy.add(page.clone());
                }
            }
            this.layouts = copy.isEmpty() ? null : copy;
        }
        return this;
    }

    /** 设置多布局页（可变参数重载）。 */
    public MenuBuilder layouts(String[]... layouts) {
        if (layouts == null || layouts.length == 0) {
            this.layouts = null;
            return this;
        }
        return layouts(Arrays.asList(layouts));
    }

    /** 设置菜单位图底板规格。 */
    public MenuBuilder background(MenuBackground background) {
        this.background = background;
        return this;
    }

    /** 设置标题动画帧列表。 */
    public MenuBuilder titleFrames(List<String> titleFrames) {
        if (titleFrames == null || titleFrames.isEmpty()) {
            this.titleFrames = null;
        } else {
            this.titleFrames = new ArrayList<String>(titleFrames);
        }
        return this;
    }

    /** 设置标题动画帧（可变参数重载）。 */
    public MenuBuilder titleFrames(String... titleFrames) {
        if (titleFrames == null || titleFrames.length == 0) {
            this.titleFrames = null;
            return this;
        }
        return titleFrames(Arrays.asList(titleFrames));
    }

    /** 设置基岩版回退标题。 */
    public MenuBuilder bedrockTitle(String bedrockTitle) {
        this.bedrockTitle = bedrockTitle;
        return this;
    }

    /** 设置标题定时刷新周期（tick）。 */
    public MenuBuilder titleUpdate(int ticks) {
        this.titleUpdateTicks = Integer.valueOf(Math.max(0, ticks));
        return this;
    }

    /** 设置符号默认定时刷新周期（tick）。 */
    public MenuBuilder update(int ticks) {
        this.defaultUpdateTicks = Integer.valueOf(Math.max(0, ticks));
        return this;
    }

    /** 设置声明式生命周期事件规格。 */
    public MenuBuilder events(MenuEventSpec events) {
        this.events = events;
        return this;
    }

    /** 设置菜单默认参数表。 */
    public MenuBuilder defaultArgs(Map<String, String> defaultArgs) {
        if (defaultArgs == null || defaultArgs.isEmpty()) {
            this.defaultArgs = null;
        } else {
            this.defaultArgs = new LinkedHashMap<String, String>(defaultArgs);
        }
        return this;
    }

    /** 设置会话 TTL（秒）。 */
    public MenuBuilder sessionTtl(long seconds) {
        if (seconds > 0L) {
            this.sessionTtl = Long.valueOf(seconds);
        }
        return this;
    }

    /**
     * 是否将未声明的 {@code '.'} 视为纯空槽占位符（仅纯 YAML 菜单启用，避免影响既有 Java 模板校验）。
     */
    public MenuBuilder allowUndefinedDotAsEmpty(boolean enabled) {
        this.allowUndefinedDotAsEmpty = enabled;
        return this;
    }

    // ---------- 构建 ----------

    /** 用模板或构建器声明的布局构建（支持多布局）。 */
    public MenuDefinition build(MenuTemplate template, MenuConfig config) {
        if (this.layouts != null && !this.layouts.isEmpty()) {
            return build(template, config, this.layouts);
        }
        List<String[]> templateLayouts = template.layouts();
        if (templateLayouts != null && !templateLayouts.isEmpty()) {
            return build(template, config, templateLayouts);
        }
        return build(template, config, template.layout());
    }

    /** 单布局构建入口（保持既有签名不变）。 */
    public MenuDefinition build(MenuTemplate template, MenuConfig config, String[] rows) {
        return build(template, config, Collections.singletonList(rows));
    }

    /**
     * 多布局构建入口：解析全部布局页、叠加直接槽位、回填槽位、执行全部启动期校验，产出不可变 {@link MenuDefinition}。
     */
    public MenuDefinition build(MenuTemplate template, MenuConfig config, List<String[]> layoutPages) {
        if (layoutPages == null || layoutPages.isEmpty()) {
            throw new MenuConfigException("布局列表是空的：至少要有一个布局页");
        }

        MenuContainerType effectiveType = this.containerType != null
                ? this.containerType
                : (template.containerType() != null ? template.containerType() : MenuContainerType.CHEST);

        // 收集显式直接槽位
        Map<String, List<Integer>> directSlots = new LinkedHashMap<String, List<Integer>>();
        for (SymbolState state : symbols.values()) {
            if (!state.directSlots().isEmpty()) {
                directSlots.put(state.symbol(), state.directSlots());
            }
        }

        // 解析每一页布局并叠加直接槽位
        List<LayoutParser.Result> parsedLayouts = new ArrayList<LayoutParser.Result>(layoutPages.size());
        for (String[] pageRows : layoutPages) {
            LayoutParser.Result parsed = effectiveType.isChest()
                    ? LayoutParser.parse(pageRows, template.columns())
                    : LayoutParser.parse(pageRows, effectiveType);
            if (allowUndefinedDotAsEmpty && !symbols.containsKey(".")) {
                parsed = LayoutParser.withoutSymbol(parsed, ".");
            }
            if (!directSlots.isEmpty()) {
                parsed = LayoutParser.withDirectSlots(parsed, directSlots);
            }
            parsedLayouts.add(parsed);
        }

        // 校验 5：单字符符号与多字符符号互为前缀
        LayoutParser.checkPrefixConflict(symbols.keySet());

        // 校验 6：所有布局页中出现的每个符号都已声明
        Set<String> appearedSymbols = new LinkedHashSet<String>();
        for (LayoutParser.Result parsed : parsedLayouts) {
            for (String symbol : parsed.slotsBySymbol().keySet()) {
                if (!symbols.containsKey(symbol)) {
                    Slot first = parsed.slotsBySymbol().get(symbol).get(0);
                    throw new MenuConfigException("符号 '" + symbol + "' 未声明（首次出现在第"
                            + (first.row() + 1) + "行第" + (first.col() + 1) + "列）"
                            + LayoutParser.suggest(symbol, symbols.keySet()));
                }
                appearedSymbols.add(symbol);
            }
        }

        // 校验 8 / 9：声明了但没出现在任何布局页中 → 记 warning，不阻断
        LayoutParser.Result primaryLayout = parsedLayouts.get(0);
        List<String> warnings = new ArrayList<String>();
        for (Map.Entry<String, SymbolState> entry : symbols.entrySet()) {
            String sym = entry.getKey();
            if (!appearedSymbols.contains(sym)) {
                warnings.add("符号 '" + sym + "' 声明了但没有出现在布局中，已忽略");
                continue;
            }
            List<Slot> slotsInPrimary = primaryLayout.slotsBySymbol().get(sym);
            entry.getValue().slots(slotsInPrimary == null ? Collections.<Slot>emptyList() : slotsInPrimary);
        }

        // 校验 15／物品缺失：非 YAML 延迟合并符号既没有静态物品/帧/条件图标也没有分页数据源 → 记 warning
        for (SymbolState state : symbols.values()) {
            if (!state.isYamlDeclared() && !state.hasVisual()) {
                warnings.add("符号 '" + state.symbol() + "' 既没有 of(...) 也没有 pageItems(...)，"
                        + "它的槽位会留空");
            }
        }

        // 校验：ALLOW_MOVE 与 delayedRefresh 不能同时开
        if (interaction == Interaction.ALLOW_MOVE && delayedRefresh) {
            throw new MenuConfigException("ALLOW_MOVE 与 delayedRefresh(true) 不能同时使用："
                    + "允许整理时玩家可能正在拖一叠物品，重画会把光标上的那一叠弄丢");
        }

        List<String> effectiveTitles = this.titleFrames != null ? this.titleFrames : template.titleFrames();
        String effectiveBedrockTitle = this.bedrockTitle != null ? this.bedrockTitle : template.bedrockTitle();
        MenuBackground effectiveBackground = this.background != null ? this.background : template.background();
        int effectiveTitleUpdate = this.titleUpdateTicks != null
                ? this.titleUpdateTicks.intValue() : template.titleUpdateTicks();
        int effectiveDefaultUpdate = this.defaultUpdateTicks != null
                ? this.defaultUpdateTicks.intValue() : template.defaultUpdateTicks();
        MenuEventSpec effectiveEvents = MenuEventSpec.merge(template.events(), this.events);
        Map<String, String> effectiveArgs = mergeArgs(template.defaultArgs(), this.defaultArgs);
        long effectiveTtl = resolveSessionTtl(template, config, this.sessionTtl);

        return new MenuDefinition(
                template,
                effectiveType,
                parsedLayouts,
                symbols,
                filler,
                interaction,
                delayedRefresh,
                openHandler,
                closeHandler,
                warnings,
                config,
                effectiveTitles,
                effectiveBedrockTitle,
                effectiveBackground,
                effectiveTitleUpdate,
                effectiveDefaultUpdate,
                effectiveEvents,
                effectiveArgs,
                effectiveTtl);
    }

    private static Map<String, String> mergeArgs(Map<String, String> base, Map<String, String> override) {
        boolean hasBase = base != null && !base.isEmpty();
        boolean hasOverride = override != null && !override.isEmpty();
        if (!hasBase && !hasOverride) {
            return Collections.emptyMap();
        }
        Map<String, String> merged = new LinkedHashMap<String, String>();
        if (hasBase) {
            merged.putAll(base);
        }
        if (hasOverride) {
            merged.putAll(override);
        }
        return merged;
    }

    private static long resolveSessionTtl(MenuTemplate template, MenuConfig config, Long builderTtl) {
        if (builderTtl != null && builderTtl.longValue() > 0L) {
            return builderTtl.longValue();
        }
        if (config != null && config.sessionTtl() > 0L) {
            return config.sessionTtl();
        }
        long templateTtl = template.sessionTtl();
        return templateTtl > 0L ? templateTtl : 1800L;
    }

    /** 声明过的符号，按声明顺序。 */
    public Map<String, SymbolState> symbols() {
        return symbols;
    }

    /** 当前构建器生效的容器类型（未设置时返回 {@code null}）。 */
    public MenuContainerType containerType() {
        return containerType;
    }
}
