package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.bedrock.BedrockClients;
import cn.yvmou.ylib.menu.internal.LayoutParser;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import cn.yvmou.ylib.menu.internal.SymbolState;
import cn.yvmou.ylib.menu.spi.MenuBackground;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.spi.MenuTextRenderer;
import cn.yvmou.ylib.menu.spi.MenuTitleDecorator;
import cn.yvmou.ylib.menu.spi.MenuTitleUpdater;
import cn.yvmou.ylib.utils.LegacyCodes;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Function;

/**
 * 一次「打开」的**渲染结果与会话上下文**：一个玩家 + 一个菜单 = 一个 {@code MenuView}。
 * <p>
 * 支撑：
 * <ul>
 *   <li>多容器类型创建（箱子 / 漏斗 / 发射器 / 投掷器 / 潜影盒等）与基岩端自动分流；</li>
 *   <li>{@link MenuTextRenderer} / {@link MenuTitleDecorator} 位图底板与 {@link MenuTitleUpdater} 标题动态更新；</li>
 *   <li>多布局页同尺寸原地重绘与异尺寸无损重建容器（保留 {@code session}/{@code args} 并抑制伪 {@code onClose}）；</li>
 *   <li>多态条件图标 {@link MenuIconState}、帧动画轮播、局部 {@link #refreshSymbol(String)}/{@link #refreshSlots(int...)} 与定时刷新；</li>
 *   <li>全部 {@link MenuTaskHandle} 统一跟踪与 100% 生命周期回收（close/quit/reuse/switchLayout/unregister/shutdown）。</li>
 * </ul>
 */
public final class MenuView implements MenuControl, MenuContext, InventoryHolder {

    private MenuDefinition definition;
    private final Player viewer;
    private final MenuSession session;
    private final Map<String, String> titleVars;
    private final Map<String, String> args;
    private Inventory inventory;

    /** 当前生效的多布局页下标（0 起）。 */
    private int layoutIndex;

    /** 标题动画当前帧下标。 */
    private int titleFrameIndex;

    /** 符号名 → 动画帧下标。 */
    private final Map<String, Integer> symbolFrameIndices = new HashMap<String, Integer>();

    /** 槽位 → 渲染结果。以它而不是容器内容为准：从容器取出来的 ItemStack 已被 Bukkit 复制过。 */
    private final Map<Integer, Rendered> rendered = new HashMap<Integer, Rendered>();

    /** 本次渲染里每个分页符号只取一次数据。 */
    private final Map<String, List<ItemStack>> pageCache = new HashMap<String, List<ItemStack>>();

    /** 正在渲染的符号；占位符求值期间才有值。 */
    private SymbolState currentSymbol;

    /** 本视图调度出去的全部定时任务句柄（关闭/切布局/复用时统一 100% 取消）。 */
    private final List<MenuTaskHandle> taskHandles = new ArrayList<MenuTaskHandle>();

    /** {@code delayedRefresh(true)} 待执行的单次重画句柄（与周期任务分开追踪，避免长生命周期累积）。 */
    private volatile MenuTaskHandle pendingRefreshHandle;

    private boolean rendering;
    private boolean firingPageChange;
    private boolean refreshScheduled;
    private volatile boolean registeredInRegistry;
    private volatile boolean suppressingTransition;
    private final AtomicBoolean closed = new AtomicBoolean(false);

    // ---------- 类加载期一次性反射探测（零直接 Adventure 字节码依赖，纯 Spigot 懒加载安全） ----------

    private static final Class<?> COMPONENT_CLASS = findClass("net.kyori.adventure.text.Component");
    private static final boolean ADVENTURE_AVAILABLE = COMPONENT_CLASS != null;

    private static final Method CREATE_COMPONENT_INVENTORY = COMPONENT_CLASS == null
            ? null : findMethod(Bukkit.class, "createInventory", InventoryHolder.class, int.class, COMPONENT_CLASS);

    private static final Method CREATE_TYPE_COMPONENT_INVENTORY = COMPONENT_CLASS == null
            ? null : findMethod(Bukkit.class, "createInventory", InventoryHolder.class, InventoryType.class, COMPONENT_CLASS);

    private static final Method VIEW_SET_TITLE_COMPONENT = COMPONENT_CLASS == null
            ? null : findMethod(InventoryView.class, "setTitle", COMPONENT_CLASS);

    private static final Method VIEW_SET_TITLE_STRING =
            findMethod(InventoryView.class, "setTitle", String.class);

    private static final Method VIEW_GET_TOP_INVENTORY =
            findMethod(InventoryView.class, "getTopInventory");

    private static Class<?> findClass(String name) {
        try {
            return Class.forName(name);
        } catch (Throwable missing) {
            return null;
        }
    }

    private static Method findMethod(Class<?> owner, String name, Class<?>... params) {
        if (owner == null) {
            return null;
        }
        try {
            return owner.getMethod(name, params);
        } catch (Throwable missing) {
            return null;
        }
    }

    private MenuView(MenuDefinition definition, Player viewer, MenuSession session,
                     Map<String, String> titleVars, Map<String, String> args) {
        this.definition = definition;
        this.viewer = viewer;
        this.session = session;
        this.titleVars = titleVars == null || titleVars.isEmpty()
                ? Collections.<String, String>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, String>(titleVars));
        this.args = mergeArgs(definition.defaultArgs(), args);
        this.layoutIndex = clampLayoutIndex(definition, session == null ? 0 : session.layoutIndex());
        if (session != null && session.layoutIndex() != this.layoutIndex) {
            session.layoutIndex(this.layoutIndex);
        }
        ResolvedTitle initialTitle = resolveTitle(0);
        this.inventory = createInventory(this, definition.containerType(), activeLayout().size(),
                initialTitle.component, initialTitle.legacy);
    }

    private static Map<String, String> mergeArgs(Map<String, String> defaults, Map<String, String> callArgs) {
        boolean hasDefaults = defaults != null && !defaults.isEmpty();
        boolean hasCall = callArgs != null && !callArgs.isEmpty();
        if (!hasDefaults && !hasCall) {
            return Collections.emptyMap();
        }
        Map<String, String> merged = new LinkedHashMap<String, String>();
        if (hasDefaults) {
            merged.putAll(defaults);
        }
        if (hasCall) {
            merged.putAll(callArgs);
        }
        return Collections.unmodifiableMap(merged);
    }

    private static int clampLayoutIndex(MenuDefinition def, int index) {
        int count = Math.max(1, def.layoutCount());
        if (index < 0) {
            return 0;
        }
        return index >= count ? count - 1 : index;
    }

    private static Inventory createInventory(InventoryHolder holder, MenuContainerType containerType,
                                             int size, Object componentTitle, String fallbackTitle) {
        MenuContainerType type = containerType == null ? MenuContainerType.CHEST : containerType;
        String safeLegacy = fallbackTitle == null ? "" : fallbackTitle;
        if (!type.isChest()) {
            InventoryType bukkitType = type.bukkitType();
            if (bukkitType != null) {
                if (componentTitle != null && ADVENTURE_AVAILABLE && COMPONENT_CLASS.isInstance(componentTitle)
                        && CREATE_TYPE_COMPONENT_INVENTORY != null) {
                    try {
                        return (Inventory) CREATE_TYPE_COMPONENT_INVENTORY.invoke(null, holder, bukkitType, componentTitle);
                    } catch (Throwable ignored) {
                    }
                }
                return Bukkit.createInventory(holder, bukkitType, safeLegacy);
            }
        }

        if (componentTitle != null && ADVENTURE_AVAILABLE && COMPONENT_CLASS.isInstance(componentTitle)
                && CREATE_COMPONENT_INVENTORY != null) {
            try {
                return (Inventory) CREATE_COMPONENT_INVENTORY.invoke(null, holder, Integer.valueOf(size), componentTitle);
            } catch (Throwable ignored) {
            }
        }
        return Bukkit.createInventory(holder, size, safeLegacy);
    }

    /** 建一个渲染目标并把内容画出来（兼容既有 4 参签名）。 */
    public static MenuView create(MenuDefinition definition, Player viewer, MenuSession session,
                                  Map<String, String> titleVars) {
        return create(definition, viewer, session, titleVars, null);
    }

    /** 建一个带 {@code args} 的渲染目标、完成首次绘制并启动定时刷新引擎。 */
    public static MenuView create(MenuDefinition definition, Player viewer, MenuSession session,
                                  Map<String, String> titleVars, Map<String, String> args) {
        MenuView view = new MenuView(definition, viewer, session, titleVars, args);
        view.draw();
        view.startTimers();
        return view;
    }

    /** 懒加载 Adventure 标题桥接：纯 Bukkit / Spigot 无 Adventure 时绝不触发相关类加载。 */
    private static final class AdventureTitleBridge {
        private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer LEGACY =
                net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder()
                        .character(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.SECTION_CHAR)
                        .hexColors()
                        .useUnusualXRepeatedCharacterHexFormat()
                        .build();

        private static Object resolve(MenuTemplate template, Player viewer, Map<String, String> titleVars) {
            return template.componentTitle(viewer, titleVars);
        }

        private static String serialize(Object component) {
            return LEGACY.serialize((net.kyori.adventure.text.Component) component);
        }
    }

    private static final class ResolvedTitle {
        private final Object component;
        private final String legacy;

        ResolvedTitle(Object component, String legacy) {
            this.component = component;
            this.legacy = legacy == null ? "" : legacy;
        }
    }

    private ResolvedTitle resolveTitle(int frameIdx) {
        boolean bedrock = BedrockClients.isBedrock(viewer);
        Plugin owner = plugin();

        // 1. 保留既有 68 处 Java componentTitle(...) 覆写最高优先级（基岩端显式配置基岩回退标题时优先走基岩回退）
        boolean hasBedrockFallback = !StringUtil.isBlank(definition.bedrockTitle())
                || (definition.background() != null && !StringUtil.isBlank(definition.background().bedrockFallback()));
        boolean preferBedrockOverride = bedrock && hasBedrockFallback;
        if (ADVENTURE_AVAILABLE && !preferBedrockOverride) {
            Object directComponent = AdventureTitleBridge.resolve(definition.template(), viewer, titleVars);
            if (directComponent != null) {
                String legacy = COMPONENT_CLASS.isInstance(directComponent)
                        ? AdventureTitleBridge.serialize(directComponent)
                        : String.valueOf(directComponent);
                return new ResolvedTitle(directComponent, legacy);
            }
        }

        // 2. 选择原始标题模板（基岩自动回退 bedrockTitle / background.bedrockFallback 且跳过底板）
        String rawTitle;
        if (bedrock) {
            if (!StringUtil.isBlank(definition.bedrockTitle())) {
                rawTitle = definition.bedrockTitle();
            } else if (definition.background() != null
                    && !StringUtil.isBlank(definition.background().bedrockFallback())) {
                rawTitle = definition.background().bedrockFallback();
            } else {
                rawTitle = titleFrameAt(frameIdx);
            }
        } else {
            rawTitle = titleFrameAt(frameIdx);
        }

        String expanded = Placeholders.apply(rawTitle == null ? "" : rawTitle, titleVars);
        expanded = resolveText(expanded);

        MenuTextRenderer customRenderer = MenuSpiRegistry.customTextRenderer(owner);
        MenuTextRenderer renderer = customRenderer != null ? customRenderer : MenuTextRenderer.defaultRenderer();
        MenuBackground bg = bedrock ? null : definition.background();
        MenuTitleDecorator decorator = bedrock ? null : MenuSpiRegistry.titleDecorator(owner);

        String legacyTitle;
        try {
            String r = renderer.renderLegacy(viewer, expanded);
            legacyTitle = r == null ? LegacyCodes.toSection(expanded) : r;
        } catch (RuntimeException failure) {
            legacyTitle = LegacyCodes.toSection(expanded);
        }

        Object componentTitle = null;
        if (ADVENTURE_AVAILABLE) {
            try {
                componentTitle = renderer.renderComponent(viewer, expanded);
            } catch (RuntimeException ignored) {
                componentTitle = null;
            }
        }

        if (!bedrock && decorator != null) {
            try {
                Object decorated = decorator.decorate(viewer, componentTitle, legacyTitle, bg, this);
                if (decorated != null) {
                    if (decorated instanceof String) {
                        legacyTitle = (String) decorated;
                        componentTitle = null;
                    } else if (ADVENTURE_AVAILABLE && COMPONENT_CLASS.isInstance(decorated)) {
                        componentTitle = decorated;
                        legacyTitle = AdventureTitleBridge.serialize(decorated);
                    }
                }
            } catch (RuntimeException failure) {
                MenuLog.warn(owner, "MenuTitleDecorator 装饰标题失败: " + failure);
            }
        }

        return new ResolvedTitle(componentTitle, legacyTitle);
    }

    private String titleFrameAt(int frameIdx) {
        List<String> frames = definition.titleFrames();
        if (frames != null && !frames.isEmpty()) {
            return frames.get(positiveMod(frameIdx, frames.size()));
        }
        String fallback = definition.template().title();
        return fallback == null ? "" : fallback;
    }

    /**
     * 换一份定义并重画，用于热重载：把这个玩家开着的界面切到新定义上。
     *
     * @return 换成功了吗；{@code false} 表示新定义与当前容器类型或大小不一致
     */
    public boolean reuse(MenuDefinition replacement) {
        if (replacement == null || closed.get()) {
            return false;
        }
        int targetLayout = clampLayoutIndex(replacement, layoutIndex);
        if (replacement.containerType() != definition.containerType()
                || replacement.layoutAt(targetLayout).size() != activeLayout().size()) {
            return false;
        }
        cancelTasks();
        this.definition = replacement;
        this.layoutIndex = targetLayout;
        if (session != null) {
            session.layoutIndex(targetLayout);
        }
        draw();
        refreshTitle();
        startTimers();
        return true;
    }

    // ---------- 定时刷新与生命周期管理 ----------

    /** 启动（或重启）本视图的符号定时刷新、动画帧推进与标题定时刷新任务。 */
    public void startTimers() {
        cancelTasks();
        if (closed.get()) {
            return;
        }
        Plugin owner = plugin();

        // 1. 标题定时刷新（显式配置 titleUpdateTicks，或配置了多帧标题动画时默认 20 tick 轮播）
        int configuredTitlePeriod = definition.titleUpdateTicks();
        final int titlePeriod = configuredTitlePeriod > 0
                ? configuredTitlePeriod
                : (definition.titleFrames().size() > 1 ? 20 : 0);
        if (titlePeriod > 0) {
            MenuTaskHandle handle = MenuScheduler.runTimer(owner, viewer, new Runnable() {
                @Override
                public void run() {
                    if (isStaleOrClosed()) {
                        cancelTasks();
                        return;
                    }
                    if (definition.titleFrames().size() > 1) {
                        titleFrameIndex++;
                    }
                    refreshTitle();
                }
            }, titlePeriod, titlePeriod);
            trackTask(handle);
        }

        // 2. 符号级刷新与帧动画（按周期分组合并，减少调度任务数）
        LayoutParser.Result layout = activeLayout();
        Map<Integer, List<String>> symbolsByPeriod = new LinkedHashMap<Integer, List<String>>();
        int defaultUpdate = definition.defaultUpdateTicks();
        for (String sym : layout.slotsBySymbol().keySet()) {
            SymbolState state = definition.stateOf(sym);
            if (state == null) {
                continue;
            }
            int period = state.effectiveUpdateTicks(defaultUpdate);
            if (period <= 0) {
                continue;
            }
            Integer key = Integer.valueOf(period);
            List<String> group = symbolsByPeriod.get(key);
            if (group == null) {
                group = new ArrayList<String>();
                symbolsByPeriod.put(key, group);
            }
            group.add(sym);
        }

        for (Map.Entry<Integer, List<String>> entry : symbolsByPeriod.entrySet()) {
            final int period = entry.getKey().intValue();
            final List<String> groupSymbols = Collections.unmodifiableList(entry.getValue());
            MenuTaskHandle handle = MenuScheduler.runTimer(owner, viewer, new Runnable() {
                @Override
                public void run() {
                    if (isStaleOrClosed()) {
                        cancelTasks();
                        return;
                    }
                    for (String sym : groupSymbols) {
                        advanceFrame(sym);
                        refreshSymbol(sym);
                    }
                }
            }, period, period);
            trackTask(handle);
        }
    }

    /** 取消本视图持有的全部定时/延迟任务（幂等，可安全重复调用）。 */
    public void cancelTasks() {
        MenuTaskHandle pending = pendingRefreshHandle;
        pendingRefreshHandle = null;
        refreshScheduled = false;
        if (pending != null) {
            try {
                pending.cancel();
            } catch (RuntimeException ignored) {
            }
        }
        List<MenuTaskHandle> snapshot;
        synchronized (taskHandles) {
            if (taskHandles.isEmpty()) {
                return;
            }
            snapshot = new ArrayList<MenuTaskHandle>(taskHandles);
            taskHandles.clear();
        }
        for (MenuTaskHandle handle : snapshot) {
            if (handle != null) {
                try {
                    handle.cancel();
                } catch (RuntimeException ignored) {
                }
            }
        }
    }

    private void trackTask(MenuTaskHandle handle) {
        if (handle == null || handle == MenuTaskHandle.NOOP) {
            return;
        }
        if (closed.get()) {
            try {
                handle.cancel();
            } catch (RuntimeException ignored) {
            }
            return;
        }
        synchronized (taskHandles) {
            if (closed.get()) {
                try {
                    handle.cancel();
                } catch (RuntimeException ignored) {
                }
                return;
            }
            taskHandles.add(handle);
        }
    }

    private boolean isStaleOrClosed() {
        if (closed.get()) {
            return true;
        }
        if (registeredInRegistry && MenuRegistry.viewOf(viewer) != this) {
            markClosed();
            return true;
        }
        return false;
    }

    /** 标记本视图已登记至 {@link MenuRegistry}（供定时任务识别是否被覆盖）。 */
    public void markRegistered() {
        this.registeredInRegistry = true;
    }

    /** 标记视图关闭并 100% 取消全部任务；仅首次调用返回 {@code true}（用于 {@code onClose} 单次去重）。 */
    public boolean markClosed() {
        boolean first = closed.compareAndSet(false, true);
        cancelTasks();
        return first;
    }

    /** 当前是否处于异尺寸 {@link #switchLayout(int)} 容器切换过渡期（用于抑制伪 {@code onClose}/{@code onOpen}）。 */
    public boolean isSuppressingTransition() {
        return suppressingTransition;
    }

    // ---------- 渲染 ----------

    /** 重建容器内容。首次打开与 {@link MenuControl#refresh()} 都走它。 */
    private void draw() {
        if (rendering) {
            return;
        }
        rendering = true;
        try {
            inventory.clear();
            rendered.clear();
            pageCache.clear();
            int size = activeLayout().size();
            for (int index = 0; index < size; index++) {
                Rendered result = buildSlot(index);
                if (result == null) {
                    fillEmpty(index);
                } else {
                    inventory.setItem(index, result.stack());
                    rendered.put(Integer.valueOf(index), result);
                }
            }
        } finally {
            rendering = false;
            currentSymbol = null;
        }
    }

    /**
     * 算出某一格该摆什么；返回 {@code null} 表示这一格回落到 {@code fillEmpty}。
     */
    private Rendered buildSlot(int index) {
        LayoutParser.Result layout = activeLayout();
        String symbol = layout.symbolAt(index);
        if (symbol == null) {
            return null;
        }
        SymbolState state = definition.stateOf(symbol);
        if (state == null) {
            return null;
        }
        currentSymbol = state;
        try {
            if (state.visible() != null && !state.visible().test(this)) {
                return null;
            }
            Slot slot = slotAt(layout, state, index);
            if (state.isPaged()) {
                ItemStack stack = pagedStack(layout, state, index);
                return new Rendered(stack, state, slot, state.itemDrop(), null, 0);
            }

            int frameIdx = currentFrame(symbol);
            MenuIconState matchedIcon = null;
            Items targetItems = null;
            if (!state.conditionalIcons().isEmpty()) {
                matchedIcon = state.resolveIcon(this);
                if (matchedIcon == null) {
                    return null;
                }
                targetItems = matchedIcon.itemAtFrame(frameIdx);
            } else if (!state.frames().isEmpty()) {
                List<Items> frames = state.frames();
                targetItems = frames.get(positiveMod(frameIdx, frames.size()));
            } else {
                targetItems = state.items();
            }

            if (targetItems == null) {
                return null;
            }
            ItemStack stack = renderStaticItems(state, targetItems);
            return new Rendered(stack, state, slot, state.itemDrop(), matchedIcon, frameIdx);
        } finally {
            currentSymbol = null;
        }
    }

    /** 静态/条件态/动画帧物品渲染：每次重求值占位符并构造全新 {@link ItemStack}。 */
    private ItemStack renderStaticItems(SymbolState state, Items items) {
        Map<String, String> phValues = state.placeholders().isEmpty()
                ? Collections.<String, String>emptyMap()
                : placeholders(state);
        String name = items.name() == null ? null : resolveTextWith(items.name(), phValues);
        List<String> lore = null;
        if (items.lore() != null) {
            lore = new ArrayList<String>(items.lore().size());
            for (String line : items.lore()) {
                lore.add(resolveTextWith(line, phValues));
            }
        }
        ItemStack stack = items.render(this, name, lore, plugin());
        return items.isRealItem() ? stack : Items.markUiItem(stack);
    }

    /** 分页条目：按槽位在该符号里的下标取这一页的第 N 条。 */
    private ItemStack pagedStack(LayoutParser.Result layout, SymbolState state, int index) {
        List<ItemStack> page = pageOf(layout, state);
        int position = positionIn(slotsOfIn(layout, state), index);
        if (position < 0 || position >= page.size()) {
            return new ItemStack(Material.AIR);
        }
        ItemStack stack = page.get(position);
        return stack == null ? new ItemStack(Material.AIR) : stack;
    }

    /** 取这个分页符号当前页的条目；一次渲染只取一次。 */
    private List<ItemStack> pageOf(LayoutParser.Result layout, SymbolState state) {
        String symbol = state.symbol();
        List<ItemStack> cached = pageCache.get(symbol);
        if (cached != null) {
            return cached;
        }
        int perPage = slotsOfIn(layout, state).size();
        List<ItemStack> fetched;
        try {
            fetched = state.pageSource().fetch(viewer, session.page(), perPage);
        } catch (RuntimeException failure) {
            fetched = Collections.emptyList();
        }
        if (fetched == null) {
            fetched = Collections.emptyList();
        }
        if (fetched.size() > perPage) {
            MenuLog.warn(plugin(),
                    "符号 '" + symbol + "' 每页返回 " + fetched.size() + " 条，超出容量 "
                            + perPage + "，已截断（数据源没有按 perPage 切片）");
            fetched = new ArrayList<ItemStack>(fetched.subList(0, perPage));
        }
        pageCache.put(symbol, fetched);
        return fetched;
    }

    private SymbolState resolvePagedSymbol(SymbolState state) {
        if (state != null && state.isPaged()) {
            return state;
        }
        LayoutParser.Result layout = activeLayout();
        for (String sym : layout.slotsBySymbol().keySet()) {
            SymbolState candidate = definition.stateOf(sym);
            if (candidate != null && candidate.isPaged()) {
                return candidate;
            }
        }
        for (SymbolState candidate : definition.symbols().values()) {
            if (candidate.isPaged()) {
                return candidate;
            }
        }
        return null;
    }

    int pageSizeOf(SymbolState state) {
        SymbolState paged = resolvePagedSymbol(state);
        if (paged == null) {
            return -1;
        }
        return pageOf(activeLayout(), paged).size();
    }

    int perPageOf(SymbolState state) {
        LayoutParser.Result layout = activeLayout();
        if (state != null && state.isPaged()) {
            return slotsOfIn(layout, state).size();
        }
        SymbolState paged = resolvePagedSymbol(state);
        if (paged != null) {
            return slotsOfIn(layout, paged).size();
        }
        return state == null ? 0 : slotsOfIn(layout, state).size();
    }

    int pageCountOf(SymbolState state) {
        SymbolState paged = resolvePagedSymbol(state);
        if (paged == null) {
            return -1;
        }
        int total = paged.pageSource().total(viewer);
        if (total < 0) {
            return -1;
        }
        int perPage = Math.max(1, slotsOfIn(activeLayout(), paged).size());
        return Math.max(1, (total + perPage - 1) / perPage);
    }

    /** 兜底填充：没被任何符号占用的格子，以及不可见的符号腾出来的格子。 */
    private void fillEmpty(int index) {
        Items filler = definition.filler();
        if (filler == null) {
            inventory.setItem(index, new ItemStack(Material.AIR));
            return;
        }
        String name = filler.name() == null ? null : resolveText(filler.name());
        List<String> lore = null;
        if (filler.lore() != null) {
            lore = new ArrayList<String>(filler.lore().size());
            for (String line : filler.lore()) {
                lore.add(resolveText(line));
            }
        }
        ItemStack stack = filler.render(this, name, lore, plugin());
        inventory.setItem(index, filler.isRealItem() ? stack : Items.markUiItem(stack));
    }

    private Map<String, String> placeholders(SymbolState state) {
        Map<String, String> values = new LinkedHashMap<String, String>();
        for (Map.Entry<String, Function<MenuContext, String>> entry : state.placeholders().entrySet()) {
            String value;
            try {
                value = entry.getValue().apply(this);
            } catch (RuntimeException failure) {
                MenuLog.warn(plugin(),
                        "符号 '" + state.symbol() + "' 的占位符 {" + entry.getKey()
                                + "} 求值失败：" + failure);
                value = "";
            }
            values.put(entry.getKey(), value == null ? "" : value);
        }
        return values;
    }

    private int currentFrame(String symbol) {
        Integer value = symbolFrameIndices.get(symbol);
        return value == null ? 0 : value.intValue();
    }

    private void advanceFrame(String symbol) {
        int next = currentFrame(symbol) + 1;
        symbolFrameIndices.put(symbol, Integer.valueOf(next));
    }

    private static int positiveMod(int value, int size) {
        int mod = value % size;
        return mod < 0 ? mod + size : mod;
    }

    private LayoutParser.Result activeLayout() {
        return definition.layoutAt(clampLayoutIndex(definition, layoutIndex));
    }

    List<Slot> slotsOf(SymbolState state) {
        if (state == null) {
            return Collections.emptyList();
        }
        return slotsOfIn(activeLayout(), state);
    }

    private static List<Slot> slotsOfIn(LayoutParser.Result layout, SymbolState state) {
        List<Slot> inLayout = layout.slotsBySymbol().get(state.symbol());
        return inLayout != null ? inLayout : state.slots();
    }

    private static int positionIn(List<Slot> slots, int index) {
        for (int position = 0; position < slots.size(); position++) {
            if (slots.get(position).index() == index) {
                return position;
            }
        }
        return -1;
    }

    private static Slot slotAt(LayoutParser.Result layout, SymbolState state, int index) {
        List<Slot> slots = slotsOfIn(layout, state);
        for (Slot slot : slots) {
            if (slot.index() == index) {
                return slot;
            }
        }
        int cols = Math.max(1, layout.columns());
        return new Slot(index, index / cols, index % cols);
    }

    // ---------- 统一占位符展开 ----------

    /** 供 {@link ClickContext#resolveText(String)} 使用：附带当前点击符号的 {@code ph()} 求值。 */
    String resolveTextForSymbol(String raw, SymbolState state) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        if (state != null && !state.placeholders().isEmpty() && raw.indexOf('{') >= 0) {
            SymbolState prev = currentSymbol;
            currentSymbol = state;
            try {
                return resolveTextWith(raw, placeholders(state));
            } finally {
                currentSymbol = prev;
            }
        }
        return resolveText(raw);
    }

    @Override
    public String resolveText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        Map<String, String> phValues = (currentSymbol != null && !currentSymbol.placeholders().isEmpty()
                && raw.indexOf('{') >= 0)
                ? placeholders(currentSymbol)
                : Collections.<String, String>emptyMap();
        return resolveTextWith(raw, phValues);
    }

    /**
     * 统一展开顺序：{@code ph()} → {@code {arg.*}} / {@code {*}} → {@code {meta.*}} →
     * {@code {player}} / {@code {page}} / {@code {pages}} / {@code {layout}} / {@code {layouts}} →
     * {@link MenuSpiRegistry#resolvePlaceholders}。
     */
    private String resolveTextWith(String raw, Map<String, String> phValues) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String resolved = raw;
        if (resolved.indexOf('{') >= 0) {
            // 1. 符号级 ph() 最高优先级
            if (phValues != null && !phValues.isEmpty()) {
                resolved = Placeholders.apply(resolved, phValues);
            }
            // 2. 其余内置变量、meta.* 与 args
            if (resolved.indexOf('{') >= 0) {
                Map<String, String> vars = new LinkedHashMap<String, String>();
                // 最低优先级：内置变量
                if (viewer != null && viewer.getName() != null) {
                    vars.put("player", viewer.getName());
                }
                vars.put("page", String.valueOf(page() + 1));
                int pages = pageCount();
                vars.put("pages", pages > 0 ? String.valueOf(pages) : "?");
                vars.put("layout", String.valueOf(layoutIndex() + 1));
                vars.put("layouts", String.valueOf(Math.max(1, layoutCount())));

                // 次优先级：session meta.*
                if (session != null) {
                    for (String key : session.keys()) {
                        Object value = session.get(key);
                        if (value != null) {
                            vars.put("meta." + key, String.valueOf(value));
                        }
                    }
                }

                // 参数：arg.<key> 始终写入；裸 {key} 仅在不与内置占位符冲突时写入（与 MenuContext / ActionContext 一致）
                if (!args.isEmpty()) {
                    for (Map.Entry<String, String> entry : args.entrySet()) {
                        if (entry.getKey() != null && entry.getValue() != null) {
                            vars.put("arg." + entry.getKey(), entry.getValue());
                            if (!vars.containsKey(entry.getKey())) {
                                vars.put(entry.getKey(), entry.getValue());
                            }
                        }
                    }
                }
                resolved = Placeholders.apply(resolved, vars);
            }
        }
        return MenuSpiRegistry.resolvePlaceholders(plugin(), viewer, resolved, this);
    }

    // ---------- 派发层要用的读取 ----------

    /** 某一格的渲染结果；空位 / 不可见 / 没渲染过返回 {@code null}。 */
    public Rendered renderedAt(int index) {
        return rendered.get(Integer.valueOf(index));
    }

    /** 当前活跃布局页的容器大小（槽位数）。 */
    public int activeSize() {
        return activeLayout().size();
    }

    /** 当前活跃布局页的列数。 */
    public int activeColumns() {
        return activeLayout().columns();
    }

    @Override
    public MenuDefinition definition() {
        return definition;
    }

    @Override
    public MenuSession session() {
        return session;
    }

    /** 容器；给派发层打开用。 */
    public Inventory inventory() {
        return inventory;
    }

    @Override
    public Inventory getInventory() {
        return inventory;
    }

    /**
     * 渲染好的一格：物品、所属符号、槽位、接收物品回调以及命中的条件态图标与帧下标。
     */
    public static final class Rendered {

        private final ItemStack stack;
        private final SymbolState state;
        private final Slot slot;
        private final ItemDropHandler itemHandler;
        private final MenuIconState iconState;
        private final int frameIndex;

        Rendered(ItemStack stack, SymbolState state, Slot slot, ItemDropHandler itemHandler,
                 MenuIconState iconState, int frameIndex) {
            this.stack = stack;
            this.state = state;
            this.slot = slot;
            this.itemHandler = itemHandler;
            this.iconState = iconState;
            this.frameIndex = frameIndex;
        }

        public ItemStack stack() {
            return stack;
        }

        public SymbolState state() {
            return state;
        }

        public Slot slot() {
            return slot;
        }

        /** 这一格接收物品的回调；{@code null} 表示不接收。 */
        public ItemDropHandler itemHandler() {
            return itemHandler;
        }

        /** 本格命中的多态条件图标状态；非条件态符号时为 {@code null}。 */
        public MenuIconState iconState() {
            return iconState;
        }

        /** 本格渲染时使用的动画帧下标。 */
        public int frameIndex() {
            return frameIndex;
        }
    }

    // ---------- MenuControl ----------

    @Override
    public Player viewer() {
        return viewer;
    }

    @Override
    public void close() {
        viewer.closeInventory();
    }

    @Override
    public void refresh() {
        if (closed.get()) {
            return;
        }
        if (definition.delayedRefresh()) {
            if (refreshScheduled) {
                return;
            }
            refreshScheduled = true;
            MenuTaskHandle handle = MenuScheduler.runLater(plugin(), viewer, new Runnable() {
                @Override
                public void run() {
                    refreshScheduled = false;
                    pendingRefreshHandle = null;
                    if (!closed.get()) {
                        draw();
                    }
                }
            }, 1L);
            if (refreshScheduled && !closed.get()) {
                pendingRefreshHandle = handle;
            } else if (closed.get() && handle != null) {
                handle.cancel();
            }
            return;
        }
        draw();
    }

    @Override
    public void refreshSymbol(String symbol) {
        if (StringUtil.isBlank(symbol) || closed.get()) {
            return;
        }
        List<Slot> slots = activeLayout().slotsBySymbol().get(symbol);
        if (slots == null || slots.isEmpty()) {
            return;
        }
        SymbolState state = definition.stateOf(symbol);
        if (state != null && state.isPaged()) {
            pageCache.remove(symbol);
        }
        int[] indices = new int[slots.size()];
        for (int i = 0; i < slots.size(); i++) {
            indices[i] = slots.get(i).index();
        }
        refreshSlots(indices);
    }

    @Override
    public void refreshSlots(int... slots) {
        if (slots == null || slots.length == 0 || closed.get() || rendering) {
            return;
        }
        rendering = true;
        try {
            LayoutParser.Result layout = activeLayout();
            int size = layout.size();
            for (int index : slots) {
                if (index < 0 || index >= size) {
                    continue;
                }
                String sym = layout.symbolAt(index);
                if (sym != null) {
                    SymbolState state = definition.stateOf(sym);
                    if (state != null && state.isPaged()) {
                        pageCache.remove(sym);
                    }
                }
                Rendered result = buildSlot(index);
                if (result == null) {
                    rendered.remove(Integer.valueOf(index));
                    fillEmpty(index);
                } else {
                    inventory.setItem(index, result.stack());
                    rendered.put(Integer.valueOf(index), result);
                }
            }
        } finally {
            rendering = false;
            currentSymbol = null;
        }
    }

    @Override
    public void refreshTitle() {
        if (closed.get() || viewer == null) {
            return;
        }
        ResolvedTitle resolved = resolveTitle(titleFrameIndex);
        Plugin owner = plugin();
        MenuTitleUpdater updater = MenuSpiRegistry.titleUpdater(owner);
        if (updater != null) {
            try {
                if (updater.updateTitle(viewer, this, resolved.component, resolved.legacy)) {
                    return;
                }
            } catch (RuntimeException failure) {
                MenuLog.warn(owner, "MenuTitleUpdater 刷新标题失败: " + failure);
            }
        }
        updateOpenInventoryTitle(resolved);
    }

    private void updateOpenInventoryTitle(ResolvedTitle resolved) {
        InventoryView openView;
        try {
            openView = viewer.getOpenInventory();
        } catch (Throwable unavailable) {
            return;
        }
        if (openView == null) {
            return;
        }
        if (VIEW_GET_TOP_INVENTORY != null) {
            try {
                Object top = VIEW_GET_TOP_INVENTORY.invoke(openView);
                if (top != this.inventory) {
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        if (resolved.component != null && VIEW_SET_TITLE_COMPONENT != null
                && COMPONENT_CLASS != null && COMPONENT_CLASS.isInstance(resolved.component)) {
            try {
                VIEW_SET_TITLE_COMPONENT.invoke(openView, resolved.component);
                return;
            } catch (Throwable ignored) {
            }
        }
        if (VIEW_SET_TITLE_STRING != null) {
            try {
                VIEW_SET_TITLE_STRING.invoke(openView, resolved.legacy);
            } catch (Throwable ignored) {
            }
        }
    }

    @Override
    public void switchLayout(int index) {
        if (closed.get()) {
            return;
        }
        int count = definition.layoutCount();
        if (index < 0 || index >= count) {
            return;
        }
        int oldSize = activeLayout().size();
        int newSize = definition.layoutAt(index).size();

        this.layoutIndex = index;
        if (session != null) {
            session.layoutIndex(index);
        }
        cancelTasks();
        symbolFrameIndices.clear();

        if (newSize == oldSize) {
            draw();
            refreshTitle();
            startTimers();
            return;
        }

        // 异尺寸切布局：无损重建容器，保留 session / args，并抑制切换瞬间的伪 onClose / onOpen
        ResolvedTitle title = resolveTitle(titleFrameIndex);
        Inventory newInventory = createInventory(this, definition.containerType(), newSize,
                title.component, title.legacy);
        this.inventory = newInventory;
        draw();

        this.suppressingTransition = true;
        try {
            MenuRegistry.rebindView(viewer, this);
            viewer.openInventory(newInventory);
        } finally {
            this.suppressingTransition = false;
        }
        startTimers();
    }

    @Override
    public MenuSession open(Player other) {
        return Menus.open(definition, other);
    }

    @Override
    public boolean isOpen(Player other) {
        return other != null && MenuSession.isOpenFor(definition.key(), other.getUniqueId());
    }

    @Override
    public void resetSession(Player other) {
        if (other != null) {
            MenuSession.dropFor(definition.key(), other.getUniqueId());
        }
    }

    // ---------- 显式覆写 MenuControl / MenuContext 共享契约 ----------

    @Override
    public Map<String, String> args() {
        return args;
    }

    @Override
    public int layoutIndex() {
        return layoutIndex;
    }

    @Override
    public int layoutCount() {
        return definition.layoutCount();
    }

    @Override
    public Plugin plugin() {
        Plugin owner = MenuRegistry.pluginOfDefinition(definition);
        return owner != null ? owner : MenuRegistry.pluginOf(viewer);
    }

    // ---------- MenuContext（渲染期：没有点击、没有事件） ----------

    @Override
    public ClickType clickType() {
        return null;
    }

    @Override
    public InventoryClickEvent event() {
        return null;
    }

    @Override
    public MenuControl menu() {
        return this;
    }

    @Override
    public List<Slot> symbolSlots() {
        SymbolState state = currentSymbol;
        return state == null ? Collections.<Slot>emptyList() : slotsOf(state);
    }

    @Override
    public Slot slot() {
        return null;
    }

    @Override
    public int page() {
        return session.page();
    }

    @Override
    public void page(int page) {
        int previous = session.page();
        session.page(page);
        if (previous != page && !firingPageChange) {
            MenuEventSpec events = definition.events();
            if (events != null && !events.onPageChange().isEmpty()) {
                firingPageChange = true;
                try {
                    events.onPageChange().run(plugin(), this);
                } finally {
                    firingPageChange = false;
                }
            }
        }
    }

    @Override
    public int perPage() {
        return perPageOf(currentSymbol);
    }

    @Override
    public int pageSize() {
        return pageSizeOf(currentSymbol);
    }

    @Override
    public int pageCount() {
        return pageCountOf(currentSymbol);
    }

    @Override
    public int indexInSymbol(Slot slot) {
        SymbolState state = currentSymbol;
        if (state == null || slot == null) {
            return -1;
        }
        return positionIn(slotsOf(state), slot.index());
    }
}
