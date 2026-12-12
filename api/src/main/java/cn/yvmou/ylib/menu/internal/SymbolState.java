package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.ClickHandler;
import cn.yvmou.ylib.menu.ClickKind;
import cn.yvmou.ylib.menu.ClickType;
import cn.yvmou.ylib.menu.ItemDropHandler;
import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.MenuIconState;
import cn.yvmou.ylib.menu.PageSource;
import cn.yvmou.ylib.menu.Slot;
import cn.yvmou.ylib.menu.action.ActionPipeline;
import cn.yvmou.ylib.menu.action.ActionRouteMap;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 一个符号**声明出来的全部内容**：物品、动画帧、多态条件图标、定时刷新周期、占位符、显隐、
 * 直接槽位、点击回调/动作路由、分页数据源。
 * <p>
 * 这是 {@code declare()}（与 YAML 合并层）的产物，构建期产出后运行期只读，不存玩家态结果。
 */
public final class SymbolState {

    /** 符号在布局里写的那个名字（单字符或多字符）。 */
    private final String symbol;

    /** yml 覆盖用的键；没写 {@code item(...)} 时为符号本身。 */
    private String configKey;

    /** 静态物品（与 {@link #pageSource} 互斥）。 */
    private Items items;

    /** 符号级帧动画列表（未配条件态图标时按帧轮播）。 */
    private List<Items> frames = Collections.emptyList();

    /** 多态条件图标列表（自顶向下命中首个条件成立的项）。 */
    private final List<MenuIconState> conditionalIcons = new ArrayList<MenuIconState>();

    /** 定时刷新周期（tick）；{@code 0} 表示沿用菜单默认周期或不自动轮询。 */
    private int updateTicks;

    /** 分页数据源；不是分页符号时为 {@code null}。 */
    private PageSource pageSource;

    /** 占位符：名字 → 打开时求值的函数。 */
    private final Map<String, Function<MenuContext, String>> placeholders =
            new LinkedHashMap<String, Function<MenuContext, String>>();

    /** 显隐判断；{@code null} 表示总是显示。 */
    private Predicate<MenuContext> visible;

    /** 全量兜底回调，优先级最低。 */
    private ClickHandler fallbackClick;

    /** 精确 {@link ClickType} 回调（支持 {@code CONTROL_DROP} 等任意组合）。 */
    private final Map<ClickType, ClickHandler> exactTypeClicks =
            new LinkedHashMap<ClickType, ClickHandler>();

    /** 精确键位回调。 */
    private final Map<ClickKind, ClickHandler> kindClicks = new EnumMap<ClickKind, ClickHandler>(ClickKind.class);

    /** Shift+键位回调（只在单字符符号允许的范围内用两个组合）。 */
    private final Map<ClickKind, ClickHandler> shiftClicks = new EnumMap<ClickKind, ClickHandler>(ClickKind.class);

    /** 按 Bukkit 槽位号指定的回调，优先级最高。 */
    private final Map<Integer, ClickHandler> slotClicks = new LinkedHashMap<Integer, ClickHandler>();

    /** 符号级分键位声明式动作路由表。 */
    private ActionRouteMap actionRoutes = ActionRouteMap.EMPTY;

    /** 绑定 YAML 动作时的宿主插件（用于非 MenuView 场景回退）。 */
    private Plugin actionPlugin;

    /** 接收玩家拉进来的物品的回调；{@code null} 表示这一格不接收。 */
    private ItemDropHandler itemDrop;

    /** 显式声明的直接槽位下标列表（与 ASCII 布局互补）。 */
    private final List<Integer> directSlots = new ArrayList<Integer>();

    /** 这个符号在布局 0 占据的槽位；由 {@code MenuBuilder.build()} 在解析布局后回填。 */
    private List<Slot> slots = Collections.emptyList();

    /** 行为是否由 yml 的 {@code actions} 接管。 */
    private boolean actionsBound;

    /** 是否为混合模式下由 YAML 额外物化的静态符号（非 Java {@code declare()} 声明）。 */
    private boolean yamlDeclared;

    public SymbolState(String symbol) {
        this(symbol, symbol);
    }

    /** 配置键与符号名不同的声明：布局里用短符号（方便平铺），yml 覆盖时用可读的键。 */
    public SymbolState(String symbol, String configKey) {
        this.symbol = symbol;
        this.configKey = configKey;
    }

    // ---------- 声明（构建期） ----------

    public void configKey(String key) {
        this.configKey = key;
    }

    public void items(Items items) {
        this.items = items;
    }

    /**
     * yml 的物品覆盖：用合并后的 {@link Items} 换掉代码里那一份。
     */
    public void overrideItems(Items items) {
        this.items = items;
    }

    public void frames(List<Items> frames) {
        if (frames == null || frames.isEmpty()) {
            this.frames = Collections.emptyList();
            return;
        }
        List<Items> copy = new ArrayList<Items>(frames.size());
        for (Items frame : frames) {
            if (frame != null) {
                copy.add(frame);
            }
        }
        this.frames = copy.isEmpty() ? Collections.<Items>emptyList() : Collections.unmodifiableList(copy);
        if (this.items == null && !this.frames.isEmpty()) {
            this.items = this.frames.get(0);
        }
    }

    public void addConditionalIcon(MenuIconState iconState) {
        if (iconState != null) {
            this.conditionalIcons.add(iconState);
        }
    }

    public void conditionalIcons(List<MenuIconState> icons) {
        this.conditionalIcons.clear();
        if (icons != null) {
            for (MenuIconState icon : icons) {
                if (icon != null) {
                    this.conditionalIcons.add(icon);
                }
            }
        }
    }

    public void updateTicks(int ticks) {
        this.updateTicks = Math.max(0, ticks);
    }

    public void pageItems(PageSource source) {
        this.pageSource = source;
    }

    public void placeholder(String name, Function<MenuContext, String> value) {
        if (name == null || name.trim().isEmpty()) {
            throw new MenuConfigException("占位符名不能为空（符号 '" + symbol + "'）");
        }
        placeholders.put(name, value);
    }

    public void visible(Predicate<MenuContext> predicate) {
        this.visible = predicate;
    }

    public void fallbackClick(ClickHandler handler) {
        this.fallbackClick = handler;
    }

    public void exactTypeClick(ClickType type, ClickHandler handler) {
        if (type != null && handler != null) {
            exactTypeClicks.put(type, handler);
        }
    }

    /**
     * yml 里配了旧式 {@code actions} 时用它接管点击。
     */
    void actionClick(ClickHandler handler) {
        this.fallbackClick = handler;
        this.actionsBound = true;
    }

    /** 设置编程式或声明式分键位动作路由表（不清除已注册的代码回调）。 */
    public void actionRoutes(ActionRouteMap routes) {
        this.actionRoutes = routes == null ? ActionRouteMap.EMPTY : routes;
    }

    /**
     * YAML {@code actions} 完全接管本符号的点击行为：清空代码侧点击回调并绑定路由表。
     */
    public void bindActionRoutes(ActionRouteMap routes, Plugin plugin) {
        this.slotClicks.clear();
        this.exactTypeClicks.clear();
        this.kindClicks.clear();
        this.shiftClicks.clear();
        this.fallbackClick = null;
        this.actionRoutes = routes == null ? ActionRouteMap.EMPTY : routes;
        this.actionPlugin = plugin;
        this.actionsBound = !this.actionRoutes.isEmpty();
    }

    /** 这一格的行为是否由 yml 的 {@code actions} 接管。 */
    public boolean actionsBound() {
        return actionsBound;
    }

    public void kindClick(ClickKind kind, ClickHandler handler) {
        kindClicks.put(kind, handler);
    }

    public void shiftClick(ClickKind kind, ClickHandler handler) {
        shiftClicks.put(kind, handler);
    }

    public void slotClick(int slot, ClickHandler handler) {
        slotClicks.put(Integer.valueOf(slot), handler);
    }

    public void itemDrop(ItemDropHandler handler) {
        this.itemDrop = handler;
    }

    public void addDirectSlot(int slot) {
        Integer boxed = Integer.valueOf(slot);
        if (!directSlots.contains(boxed)) {
            directSlots.add(boxed);
        }
    }

    public void addDirectSlots(int... slots) {
        if (slots == null) {
            return;
        }
        for (int slot : slots) {
            addDirectSlot(slot);
        }
    }

    public void addDirectSlots(Collection<Integer> slots) {
        if (slots == null) {
            return;
        }
        for (Integer slot : slots) {
            if (slot != null) {
                addDirectSlot(slot.intValue());
            }
        }
    }

    public void yamlDeclared(boolean yamlDeclared) {
        this.yamlDeclared = yamlDeclared;
    }

    /** 回填这个符号占据的槽位；只在 {@code MenuBuilder.build()} 里调一次。 */
    public void slots(List<Slot> slots) {
        this.slots = Collections.unmodifiableList(new ArrayList<Slot>(slots));
    }

    // ---------- 读取（校验与渲染） ----------

    public String symbol() {
        return symbol;
    }

    public String configKey() {
        return configKey;
    }

    public Items items() {
        return items;
    }

    public List<Items> frames() {
        return frames;
    }

    public List<MenuIconState> conditionalIcons() {
        return Collections.unmodifiableList(conditionalIcons);
    }

    public int updateTicks() {
        return updateTicks;
    }

    public ActionRouteMap actionRoutes() {
        return actionRoutes;
    }

    public List<Integer> directSlots() {
        return Collections.unmodifiableList(directSlots);
    }

    public boolean isYamlDeclared() {
        return yamlDeclared;
    }

    public PageSource pageSource() {
        return pageSource;
    }

    /**
     * 分页符号每页条数 = 它在布局 0 里占的格数。
     */
    public int perPage() {
        return slots.size();
    }

    public Map<String, Function<MenuContext, String>> placeholders() {
        return Collections.unmodifiableMap(placeholders);
    }

    public Predicate<MenuContext> visible() {
        return visible;
    }

    public List<Slot> slots() {
        return slots;
    }

    public boolean isPaged() {
        return pageSource != null;
    }

    /** 是否声明了任何可渲染外观（静态物品 / 动画帧 / 条件态图标 / 分页数据源）。 */
    public boolean hasVisual() {
        if (items != null || !frames.isEmpty() || isPaged()) {
            return true;
        }
        for (MenuIconState icon : conditionalIcons) {
            if (icon.hasVisual()) {
                return true;
            }
        }
        return false;
    }

    /** 是否包含多帧动画（符号级帧或任意条件态图标帧）。 */
    public boolean hasAnimation() {
        if (frames.size() > 1) {
            return true;
        }
        for (MenuIconState icon : conditionalIcons) {
            if (icon.isAnimated()) {
                return true;
            }
        }
        return false;
    }

    /**
     * 计算本符号生效的定时刷新周期（tick）；返回 {@code 0} 表示无需定时刷新。
     */
    public int effectiveUpdateTicks(int menuDefaultUpdateTicks) {
        if (updateTicks > 0) {
            return updateTicks;
        }
        int minIconTicks = 0;
        for (MenuIconState icon : conditionalIcons) {
            int t = icon.updateTicks();
            if (t > 0 && (minIconTicks == 0 || t < minIconTicks)) {
                minIconTicks = t;
            }
        }
        if (minIconTicks > 0) {
            return minIconTicks;
        }
        if (menuDefaultUpdateTicks > 0) {
            return menuDefaultUpdateTicks;
        }
        if (hasAnimation()) {
            return 20;
        }
        return 0;
    }

    /**
     * 自顶向下求值多态条件图标：命中首个 {@code condition.test(ctx) == true} 的 {@link MenuIconState}；
     * 若均未命中且存在默认 {@link #items()} / {@link #frames()} 则返回默认态包装，否则返回 {@code null}（回退 {@code fillEmpty}）。
     */
    public MenuIconState resolveIcon(MenuContext ctx) {
        for (MenuIconState icon : conditionalIcons) {
            if (icon.matches(ctx)) {
                return icon;
            }
        }
        if (items != null || !frames.isEmpty()) {
            return new MenuIconState(null, null, items, frames, actionRoutes, updateTicks);
        }
        return null;
    }

    // ---------- 回调解析（渲染期之后、点击时） ----------

    /**
     * 按优先级挑出这次点击该跑的回调，挑不到返回 {@code null}。
     */
    public ClickHandler resolve(Slot slot, ClickType clickType) {
        return resolve(slot, clickType, -1, actionPlugin);
    }

    /**
     * 含数字热键下标与插件上下文的完整回调解析：
     * <ol>
     *   <li>按槽位号精确指定的回调；</li>
     *   <li>精确 {@link ClickType} 回调；</li>
     *   <li>{@link ClickKind} / Shift 组合回调；</li>
     *   <li>{@code onClick} 全量兜底回调；</li>
     *   <li>符号级 {@link ActionRouteMap} 分键位路由；</li>
     *   <li>均无命中则返回 {@code null}。</li>
     * </ol>
     */
    public ClickHandler resolve(Slot slot, ClickType clickType, int hotbarButton, Plugin plugin) {
        if (slot != null) {
            ClickHandler bySlot = slotClicks.get(Integer.valueOf(slot.index()));
            if (bySlot != null) {
                return bySlot;
            }
        }
        if (clickType != null) {
            ClickHandler exactType = exactTypeClicks.get(clickType);
            if (exactType != null) {
                return exactType;
            }
            Map<ClickKind, ClickHandler> table = clickType.shift() ? shiftClicks : kindClicks;
            ClickHandler exact = table.get(clickType.kind());
            if (exact != null) {
                return exact;
            }
            // Shift 组合没单独注册时，退化到「不带修饰键」的那一个：Shift+左键没写处理就当普通左键
            if (clickType.shift()) {
                ClickHandler plain = kindClicks.get(clickType.kind());
                if (plain != null) {
                    return plain;
                }
            }
        }
        if (fallbackClick != null) {
            return fallbackClick;
        }
        if (!actionRoutes.isEmpty()) {
            final ActionPipeline pipeline = actionRoutes.resolve(clickType, hotbarButton);
            if (pipeline != null && !pipeline.isEmpty()) {
                final Plugin effectivePlugin = plugin != null ? plugin : actionPlugin;
                return new ClickHandler() {
                    @Override
                    public void handle(Slot clickedSlot, MenuContext ctx) {
                        if (ctx != null) {
                            pipeline.run(effectivePlugin != null ? effectivePlugin : ctx.plugin(), ctx);
                        }
                    }
                };
            }
        }
        return null;
    }

    /** 有没有任何点击回调或声明式动作；没有的话这一格等同于空槽（点击只按 interaction 策略取消）。 */
    public boolean hasClick() {
        if (fallbackClick != null
                || !exactTypeClicks.isEmpty()
                || !kindClicks.isEmpty()
                || !shiftClicks.isEmpty()
                || !slotClicks.isEmpty()
                || !actionRoutes.isEmpty()) {
            return true;
        }
        for (MenuIconState icon : conditionalIcons) {
            if (icon.hasActions()) {
                return true;
            }
        }
        return false;
    }

    /** 接收物品的回调；{@code null} 表示这一格不接收。 */
    public ItemDropHandler itemDrop() {
        return itemDrop;
    }
}
