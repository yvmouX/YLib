package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.LayoutParser;
import cn.yvmou.ylib.menu.internal.SymbolState;
import cn.yvmou.ylib.menu.spi.MenuBackground;
import org.bukkit.Material;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 一个菜单的**不可变静态定义**：注册期产出一次，之后所有玩家、所有次打开共用同一份。
 * <p>
 * 支持单/多布局页、多容器类型、标题动画帧、基岩回退标题、位图底板、定时刷新周期、
 * 声明式生命周期事件与默认参数表；原 {@link #size()} / {@link #columns()} / {@link #symbolAt(int)} /
 * {@link #slotsOf(String)} 保持指向布局 0，零破坏性兼容既有调用方。
 */
public final class MenuDefinition {

    private final MenuTemplate template;
    private final MenuConfig config;
    private final MenuContainerType containerType;
    private final List<LayoutParser.Result> layouts;
    private final LayoutParser.Result layout;
    private final Map<String, SymbolState> symbols;
    private final Items filler;
    private final Interaction interaction;
    private final boolean delayedRefresh;
    private final OpenHandler openHandler;
    private final CloseHandler closeHandler;
    private final List<String> warnings;

    private final List<String> titleFrames;
    private final String bedrockTitle;
    private final MenuBackground background;
    private final int titleUpdateTicks;
    private final int defaultUpdateTicks;
    private final MenuEventSpec events;
    private final Map<String, String> defaultArgs;
    private final long sessionTtl;

    MenuDefinition(MenuTemplate template,
                   MenuContainerType containerType,
                   List<LayoutParser.Result> layouts,
                   Map<String, SymbolState> symbols,
                   Items filler,
                   Interaction interaction,
                   boolean delayedRefresh,
                   OpenHandler openHandler,
                   CloseHandler closeHandler,
                   List<String> warnings,
                   MenuConfig config,
                   List<String> titleFrames,
                   String bedrockTitle,
                   MenuBackground background,
                   int titleUpdateTicks,
                   int defaultUpdateTicks,
                   MenuEventSpec events,
                   Map<String, String> defaultArgs,
                   long sessionTtl) {
        this.template = template;
        this.config = config;
        this.containerType = containerType == null ? MenuContainerType.CHEST : containerType;
        this.layouts = Collections.unmodifiableList(new ArrayList<LayoutParser.Result>(layouts));
        this.layout = this.layouts.get(0);
        this.symbols = Collections.unmodifiableMap(new LinkedHashMap<String, SymbolState>(symbols));
        this.filler = filler;
        this.interaction = interaction;
        this.delayedRefresh = delayedRefresh;
        this.openHandler = openHandler;
        this.closeHandler = closeHandler;
        this.warnings = Collections.unmodifiableList(new ArrayList<String>(warnings));
        this.titleFrames = titleFrames == null || titleFrames.isEmpty()
                ? Collections.<String>emptyList()
                : Collections.unmodifiableList(new ArrayList<String>(titleFrames));
        this.bedrockTitle = bedrockTitle;
        this.background = background;
        this.titleUpdateTicks = Math.max(0, titleUpdateTicks);
        this.defaultUpdateTicks = Math.max(0, defaultUpdateTicks);
        this.events = events == null ? MenuEventSpec.EMPTY : events;
        this.defaultArgs = defaultArgs == null || defaultArgs.isEmpty()
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(defaultArgs));
        this.sessionTtl = sessionTtl > 0L ? sessionTtl : 1800L;
    }

    // ---------- 身份 ----------

    /**
     * 菜单唯一标识：作为注册表与 {@link MenuSession} 的表键。
     */
    public String key() {
        String id = template.menuId();
        return (id == null || id.trim().isEmpty()) ? template.getClass().getName() : id.trim();
    }

    public MenuTemplate template() {
        return template;
    }

    /** 模板上的 {@code @MenuConfig}；没标时为 {@code null}。 */
    public MenuConfig config() {
        return config;
    }

    /** 容器类型（默认 {@link MenuContainerType#CHEST}）。 */
    public MenuContainerType containerType() {
        return containerType;
    }

    // ---------- 布局（默认指向布局 0，兼容既有调用） ----------

    /** 布局 0 容器大小（槽位数）。 */
    public int size() {
        return layout.size();
    }

    /** 指定布局页的容器大小（槽位数）。 */
    public int size(int layoutIndex) {
        return layoutAt(layoutIndex).size();
    }

    public int columns() {
        return layout.columns();
    }

    /** 总布局页数（单布局菜单为 {@code 1}）。 */
    public int layoutCount() {
        return layouts.size();
    }

    /** 取指定布局页的解析结果（0 起）。 */
    public LayoutParser.Result layoutAt(int index) {
        return layouts.get(index);
    }

    /** 全部布局页解析结果的不可变视图。 */
    public List<LayoutParser.Result> layouts() {
        return layouts;
    }

    /** 布局 0 某个槽位上的符号；空位返回 {@code null}。 */
    public String symbolAt(int slot) {
        return layout.symbolAt(slot);
    }

    /** 指定布局页某个槽位上的符号；空位返回 {@code null}。 */
    public String symbolAt(int layoutIndex, int slot) {
        return layoutAt(layoutIndex).symbolAt(slot);
    }

    /** 布局 0 某个符号占据的槽位；没这个符号返回空表。 */
    public List<Slot> slotsOf(String symbol) {
        List<Slot> slots = layout.slotsBySymbol().get(symbol);
        return slots == null ? Collections.<Slot>emptyList() : slots;
    }

    /** 指定布局页某个符号占据的槽位；没这个符号返回空表。 */
    public List<Slot> slotsOf(int layoutIndex, String symbol) {
        List<Slot> slots = layoutAt(layoutIndex).slotsBySymbol().get(symbol);
        return slots == null ? Collections.<Slot>emptyList() : slots;
    }

    /** 某个符号的声明；没声明过返回 {@code null}。 */
    public SymbolState stateOf(String symbol) {
        return symbols.get(symbol);
    }

    /** 按 yml 的键找符号声明；找不到返回 {@code null}。 */
    public SymbolState stateByConfigKey(String configKey) {
        if (configKey == null) {
            return null;
        }
        for (SymbolState state : symbols.values()) {
            if (configKey.equals(state.configKey())) {
                return state;
            }
        }
        return null;
    }

    /** 全部符号声明，按声明的先后顺序。 */
    public Map<String, SymbolState> symbols() {
        return symbols;
    }

    // ---------- 策略与 v2 元数据 ----------

    public Items filler() {
        return filler;
    }

    public Interaction interaction() {
        return interaction;
    }

    public boolean delayedRefresh() {
        return delayedRefresh;
    }

    public OpenHandler openHandler() {
        return openHandler;
    }

    public CloseHandler closeHandler() {
        return closeHandler;
    }

    /** 标题动画帧列表（单标题时为单元素或空表）。 */
    public List<String> titleFrames() {
        return titleFrames;
    }

    /** 基岩版回退标题；可能为 {@code null}。 */
    public String bedrockTitle() {
        return bedrockTitle;
    }

    /** 菜单位图底板规格；可能为 {@code null}。 */
    public MenuBackground background() {
        return background;
    }

    /** 标题自动刷新周期（tick）；{@code 0} 表示不自动刷新。 */
    public int titleUpdateTicks() {
        return titleUpdateTicks;
    }

    /** 符号默认自动刷新周期（tick）；{@code 0} 表示不自动轮询。 */
    public int defaultUpdateTicks() {
        return defaultUpdateTicks;
    }

    /** 声明式生命周期事件规格（永不为 {@code null}）。 */
    public MenuEventSpec events() {
        return events;
    }

    /** 菜单默认参数只读映射。 */
    public Map<String, String> defaultArgs() {
        return defaultArgs;
    }

    /** 会话 TTL（秒）。 */
    public long sessionTtl() {
        return sessionTtl;
    }

    /** 注册期产生的非致命提醒（声明了却没进布局、符号没给物品……），由注册处逐条打日志。 */
    public List<String> warnings() {
        return warnings;
    }

    // ---------- 渲染辅助 ----------

    /** 布局 0 这个槽位是不是「兜底填充物」：没有任何符号占据它。 */
    public boolean isFillerSlot(int slot) {
        return layout.symbolAt(slot) == null;
    }

    /** 指定布局页的槽位是不是「兜底填充物」。 */
    public boolean isFillerSlot(int layoutIndex, int slot) {
        return layoutAt(layoutIndex).symbolAt(slot) == null;
    }

    /** 兜底填充物的一个成品；没设 {@code fillEmpty} 时为 {@link Material#AIR}。 */
    public ItemStack fillerStack() {
        if (filler == null) {
            return new ItemStack(Material.AIR);
        }
        return filler.render(filler.name(), filler.lore());
    }
}
