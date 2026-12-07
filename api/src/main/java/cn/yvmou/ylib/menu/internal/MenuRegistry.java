package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.ClickContext;
import cn.yvmou.ylib.menu.ClickHandler;
import cn.yvmou.ylib.menu.ClickType;
import cn.yvmou.ylib.menu.MenuBuilder;
import cn.yvmou.ylib.menu.MenuConfig;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuDefinition;
import cn.yvmou.ylib.menu.MenuSession;
import cn.yvmou.ylib.menu.MenuTemplate;
import cn.yvmou.ylib.menu.MenuView;
import cn.yvmou.ylib.menu.Menus;
import org.bukkit.Bukkit;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryDragEvent;
import org.bukkit.event.inventory.InventoryMoveItemEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryPickupItemEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 注册表 + 事件派发：菜单框架唯一持有可变状态的地方。
 *
 * <h2>三张表</h2>
 * <ul>
 *   <li>{@link #DEFINITIONS}：模板类 → 不可变定义（注册期产出，之后只读）；</li>
 *   <li>{@link #VIEWS}：玩家 → 他此刻开着的那个 {@link MenuView}。归属判定**不靠它**——
 *       点击事件从 {@link InventoryHolder} 拿 {@link MenuView}（对象身份，不会认错别的插件的容器），
 *       这张表只用于「玩家退服时清 session」这种按玩家查的场景；</li>
 *   <li>监听器实例：按插件登记，避免重复注册。</li>
 * </ul>
 *
 * <h2>为什么归属判定必须靠 holder 身份</h2>
 * 标题会随标题占位符变化、也可能与别的插件的容器重名，因此它只能当展示数据，不能当身份。
 * {@link MenuView} 本身就是 holder，{@code event.getView().getTopInventory().getHolder()} 拿到它
 * 就等于「这个容器确定是本库的」。
 */
public final class MenuRegistry implements Listener {

    /** 菜单 ID（{@link MenuTemplate#menuId()}）→ 定义，按注册顺序保留。 */
    private static final Map<String, MenuDefinition> DEFINITIONS =
            new LinkedHashMap<String, MenuDefinition>();

    /**
     * 菜单 ID → 当初登记的那个实例。
     * <p>
     * 热重载要靠它重跑 {@code declare()}。存实例而不是类，是因为模板可以持有 Service 依赖，
     * 且同一模板类可按不同 {@code menuId()} 注册多个动态菜单实例。
     */
    private static final Map<String, MenuTemplate> TEMPLATES =
            new LinkedHashMap<String, MenuTemplate>();

    /** 玩家 → 他此刻开着的那个菜单视图。 */
    private static final Map<UUID, MenuView> VIEWS = new ConcurrentHashMap<UUID, MenuView>();

    /** 定义 → 登记它的插件。按定义的对象身份索引，用来定位调度器。 */
    private static final Map<MenuDefinition, Plugin> PLUGINS =
            new java.util.IdentityHashMap<MenuDefinition, Plugin>();

    /** 已登记事件监听器的插件 → 本框架自身的监听器实例（停机时精准注销，绝不误伤插件其他监听器）。 */
    private static final Map<Plugin, MenuRegistry> LISTENERS = new ConcurrentHashMap<Plugin, MenuRegistry>();

    /** {@code InventoryCloseEvent#getReason()}；老服务端上没有这个方法，因此探测一次并缓存。 */
    private static final java.lang.reflect.Method GET_REASON = findGetReason();

    private static java.lang.reflect.Method findGetReason() {
        try {
            return InventoryCloseEvent.class.getMethod("getReason");
        } catch (NoSuchMethodException missing) {
            return null;
        }
    }

    private MenuRegistry() {
    }

    // ---------- 注册 ----------

    /** 登记事件派发；同一个插件只登记一次。 */
    public static void init(Plugin plugin) {
        if (plugin == null) {
            throw new MenuConfigException("Menus.init(plugin) 的 plugin 是 null");
        }
        MenuRegistry listener = new MenuRegistry();
        if (LISTENERS.putIfAbsent(plugin, listener) != null) {
            return;
        }
        try {
            Bukkit.getPluginManager().registerEvents(listener, plugin);
        } catch (RuntimeException noServer) {
            // 单测里没有服务端：注册不了不该成为失败原因（界面本身不需要监听器也能构建）
            LISTENERS.remove(plugin, listener);
        }
    }

    private static String menuIdOf(MenuTemplate template) {
        if (template == null) {
            throw new MenuConfigException("MenuTemplate 是 null");
        }
        String raw = template.menuId();
        if (raw == null || raw.trim().isEmpty()) {
            throw new MenuConfigException("MenuTemplate.menuId() 不能为空: " + template.getClass().getName());
        }
        return raw.trim();
    }

    /** 扫描 {@code @MenuConfig}、解析、校验、读 yml，产出并缓存不可变定义。 */
    public static MenuDefinition register(Plugin plugin, MenuTemplate template) {
        if (template == null) {
            throw new MenuConfigException("Menus.register 的模板是 null");
        }
        String id = menuIdOf(template);
        MenuDefinition existing = DEFINITIONS.get(id);
        if (existing != null) {
            // 同一个 menuId 注册两次返回已登记定义
            return existing;
        }
        MenuDefinition definition = rebuild(plugin, template);
        TEMPLATES.put(id, template);
        DEFINITIONS.put(id, definition);
        if (plugin != null) {
            PLUGINS.put(definition, plugin);
        }
        return definition;
    }

    /** 注销指定模板，清理注册表并关闭仍在查看该定义的玩家视图。 */
    public static boolean unregister(MenuTemplate template) {
        return template != null && unregister(menuIdOf(template));
    }

    /** 按 menuId 注销菜单，清理注册表并关闭仍在查看该定义的玩家视图。 */
    public static boolean unregister(String menuId) {
        if (menuId == null || menuId.trim().isEmpty()) {
            return false;
        }
        String key = menuId.trim();
        MenuDefinition removed = DEFINITIONS.remove(key);
        TEMPLATES.remove(key);
        if (removed == null) {
            return false;
        }
        Plugin owner = PLUGINS.remove(removed);
        for (MenuView view : new ArrayList<MenuView>(VIEWS.values())) {
            if (view.definition() != removed) {
                continue;
            }
            Player viewer = view.viewer();
            if (viewer == null) {
                continue;
            }
            Runnable closeTask = new Runnable() {
                @Override
                public void run() {
                    if (VIEWS.get(viewer.getUniqueId()) == view) {
                        viewer.closeInventory();
                    }
                }
            };
            if (MenuScheduler.injected()) {
                MenuScheduler.runNextTick(owner, viewer, closeTask);
            } else {
                closeTask.run();
            }
        }
        return true;
    }

    /**
     * 跑一遍「声明 → 读 yml →（按文件里的布局）解析 → 合并 items」，产出定义并逐条记录 warning。
     * <p>
     * 注册与热重载共用这一条路径——两者的差别只在「产出之后要不要覆盖缓存」，
     * 分成两份实现的话，校验规则迟早会在其中一条上漂移。
     * <p>
     * <b>顺序不能换</b>：文件里的 {@code layout} 决定容器怎么切，而定义一旦 build 出来就定稿了，
     * 所以「读文件」必须排在 {@code build} 之前；物品覆盖反过来要在 build 之后（它改的是定义里的物品）。
     */
    private static MenuDefinition rebuild(Plugin plugin, MenuTemplate template) {
        MenuConfig config = template.getClass().getAnnotation(MenuConfig.class);
        MenuBuilder builder = new MenuBuilder();
        template.declare(builder);

        YamlConfiguration yaml = config == null ? null
                : MenuConfigLoader.readAll(plugin, template, builder.symbols(), config);
        String[] rows = yaml == null ? template.layout()
                : MenuConfigLoader.readLayout(yaml, config.path(), template, builder.symbols().keySet());
        MenuDefinition definition = builder.build(template, config, rows);
        if (yaml != null) {
            MenuConfigLoader.readItems(plugin, definition, yaml, config);
        }
        String logId = menuIdOf(template);
        for (String warning : definition.warnings()) {
            MenuLog.warn(logId + ": " + warning);
        }
        return definition;
    }

    // ---------- 热重载 ----------

    /**
     * 重读某个模板的配置并重建定义。
     * <p>
     * 已经开着这个菜单的玩家会被就地切到新定义上（容器大小不变时只是重画，不闪屏、不丢光标上的物品）；
     * 如果**布局行数改了**，容器大小在创建时就定稿了，切不过去 —— 那时记一条 warning，
     * 让那个界面保持旧定义直到玩家自己重开（而不是粗暴地关掉他的界面）。
     *
     * @return 新定义；这个模板没注册过则返回 {@code null}（重载不该凭空注册一个菜单）
     */
    public static MenuDefinition reload(Plugin plugin, MenuTemplate template) {
        if (template == null) {
            return null;
        }
        String id = menuIdOf(template);
        MenuDefinition previous = DEFINITIONS.get(id);
        if (previous == null) {
            return null;
        }
        MenuTemplate registered = TEMPLATES.containsKey(id) ? TEMPLATES.get(id) : template;
        Plugin owner = plugin != null ? plugin : PLUGINS.get(previous);

        MenuDefinition replacement = rebuild(owner, registered);
        DEFINITIONS.put(id, replacement);
        if (owner != null) {
            PLUGINS.put(replacement, owner);
        }
        if (previous != replacement) {
            PLUGINS.remove(previous);
        }
        reattach(previous, replacement);
        return replacement;
    }

    /**
     * 重载全部已注册的菜单。
     *
     * @return 重建成功的数量
     */
    public static int reloadAll(Plugin plugin) {
        List<MenuTemplate> snapshot = new ArrayList<MenuTemplate>(TEMPLATES.values());
        int reloaded = 0;
        for (MenuTemplate template : snapshot) {
            if (reload(plugin, template) != null) {
                reloaded++;
            }
        }
        return reloaded;
    }

    /** 把开着旧定义的界面切到新定义上；大小不一致的留着不动并提示重开（Folia 下走玩家实体线程）。 */
    private static void reattach(MenuDefinition previous, MenuDefinition replacement) {
        if (previous == replacement) {
            return;
        }
        Plugin owner = PLUGINS.get(replacement);
        for (MenuView view : new ArrayList<MenuView>(VIEWS.values())) {
            if (view.definition() != previous) {
                continue;
            }
            Player viewer = view.viewer();
            Runnable task = new Runnable() {
                @Override
                public void run() {
                    if (view.definition() != previous) {
                        return;
                    }
                    if (!view.reuse(replacement)) {
                        MenuLog.warn(replacement.key() + " 的布局行数变了（容器大小 " + previous.size()
                                + " → " + replacement.size() + "）：已经开着的那个界面只能关掉重开，"
                                + "它的容器大小在打开时就定稿了");
                    }
                }
            };
            if (MenuScheduler.injected() && viewer != null) {
                MenuScheduler.runNextTick(owner, viewer, task);
            } else {
                task.run();
            }
        }
    }

    /** 取定义；没注册过返回 {@code null}。 */
    public static MenuDefinition definitionOf(MenuTemplate template) {
        return template == null ? null : DEFINITIONS.get(menuIdOf(template));
    }

    /** 按 menuId 取定义；没注册过返回 {@code null}。 */
    public static MenuDefinition definitionOf(String menuId) {
        return (menuId == null || menuId.trim().isEmpty()) ? null : DEFINITIONS.get(menuId.trim());
    }

    private static MenuDefinition require(MenuTemplate template) {
        MenuDefinition definition = definitionOf(template);
        if (definition == null) {
            throw new MenuConfigException((template == null ? "null" : menuIdOf(template))
                    + " 还没注册：先在 onEnable 里调用 Menus.register(plugin, template)");
        }
        return definition;
    }

    /** 按「玩家 × 模板类」取 session（必要时新建）。 */
    public static MenuSession sessionOf(Class<?> menu, Player viewer) {
        return sessionOf(menu == null ? null : menu.getName(), viewer);
    }

    /** 按「玩家 × 模板实例」取 session（必要时新建）。 */
    public static MenuSession sessionOf(MenuTemplate template, Player viewer) {
        return sessionOf(template == null ? null : menuIdOf(template), viewer);
    }

    /** 按「玩家 × menuId」取 session（必要时新建），TTL 用模板声明的 sessionTtl；未注册的菜单在这里就报。 */
    public static MenuSession sessionOf(String menuId, Player viewer) {
        MenuDefinition definition = definitionOf(menuId);
        if (definition == null) {
            throw new MenuConfigException((menuId == null ? "null" : menuId)
                    + " 还没注册：先在 onEnable 里调用 Menus.register(plugin, template)");
        }
        return MenuSession.of(definition.key(), viewer, ttlOf(definition));
    }

    /** 全部已注册定义，按注册顺序。 */
    public static List<MenuDefinition> definitions() {
        return Collections.unmodifiableList(new ArrayList<MenuDefinition>(DEFINITIONS.values()));
    }

    // ---------- 打开 / 关闭 / 刷新 ----------

    public static MenuSession open(MenuTemplate template, Player viewer, Map<String, String> titleVars) {
        return open(require(template), viewer, titleVars);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer) {
        return open(definition, viewer, Collections.<String, String>emptyMap(), null);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars) {
        return open(definition, viewer, titleVars, null);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars,
                                   java.util.function.Consumer<MenuSession> state) {
        if (viewer == null) {
            throw new MenuConfigException("打开菜单的玩家是 null");
        }
        if (definition == null) {
            throw new MenuConfigException("打开菜单的定义是 null（模板注册过吗？）");
        }
        MenuSession session = MenuSession.of(definition.key(), viewer, ttlOf(definition));
        if (state != null) {
            state.accept(session);
        }
        Map<String, String> vars = titleVars == null ? Collections.<String, String>emptyMap() : titleVars;
        MenuView view = MenuView.create(definition, viewer, session, vars);
        VIEWS.put(viewer.getUniqueId(), view);
        MenuSession.markOpenFor(definition.key(), viewer.getUniqueId(), true);
        viewer.openInventory(view.inventory());
        return session;
    }

    public static void close(MenuTemplate template, Player viewer) {
        MenuDefinition definition = definitionOf(template);
        if (definition == null || viewer == null) {
            return;
        }
        MenuView view = VIEWS.get(viewer.getUniqueId());
        if (view != null && view.definition() == definition) {
            viewer.closeInventory();
        }
    }

    public static void refresh(MenuTemplate template, Player viewer) {
        MenuDefinition definition = definitionOf(template);
        if (definition == null || viewer == null) {
            return;
        }
        MenuView view = VIEWS.get(viewer.getUniqueId());
        if (view != null && view.definition() == definition) {
            view.refresh();
        }
    }

    public static void resetSession(MenuTemplate template, Player viewer) {
        MenuDefinition definition = definitionOf(template);
        if (definition != null && viewer != null) {
            MenuSession.dropFor(definition.key(), viewer.getUniqueId());
        }
    }

    /** 玩家此刻开着的菜单定义；没开着返回 {@code null}。 */
    public static MenuDefinition openingOf(Player viewer) {
        MenuView view = viewer == null ? null : VIEWS.get(viewer.getUniqueId());
        return view == null ? null : view.definition();
    }

    /** 玩家此刻开着的菜单视图；派发层用。 */
    public static MenuView viewOf(Player viewer) {
        return viewer == null ? null : VIEWS.get(viewer.getUniqueId());
    }

    /** 某个玩家当前所在容器归属的插件（「下一 tick 重画」这类需要调度器的操作用它）。 */
    public static Plugin pluginOf(Player viewer) {
        MenuView view = viewOf(viewer);
        return view == null ? null : PLUGINS.get(view.definition());
    }

    /** 定义 → 登记它的插件；注册时记下，没登记过返回 {@code null}。 */
    static Plugin pluginOfDefinition(MenuDefinition definition) {
        return definition == null ? null : PLUGINS.get(definition);
    }

    private static long ttlOf(MenuDefinition definition) {
        MenuConfig config = definition.config();
        return config == null ? 1800L : config.sessionTtl();
    }

    /** 卸载：清掉全部注册与 session（仅注销本框架自身 Listener，绝不误伤宿主插件其他监听器）。 */
    public static void shutdown() {
        for (MenuRegistry listener : new ArrayList<MenuRegistry>(LISTENERS.values())) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
                // 关服中：注册表已经不存在了
            }
        }
        LISTENERS.clear();
        DEFINITIONS.clear();
        TEMPLATES.clear();
        VIEWS.clear();
        PLUGINS.clear();
        MenuSession.clear();
        MenuScheduler.reset();
    }

    // ---------- 事件 ----------

    /**
     * 打开通知：{@link cn.yvmou.ylib.menu.OpenHandler} 在这里触发。
     * <p>
     * 用 {@code MONITOR}：这件事不改事件本身，只表示「玩家看到了这个界面」，放在最后跑才不会被
     * 别的插件的取消（打开事件被取消时界面其实没开）骗到。
     */
    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        MenuView view = viewOf(event.getView());
        if (view == null || !(event.getPlayer() instanceof Player)) {
            return;
        }
        if (view.definition().openHandler() != null) {
            try {
                view.definition().openHandler().handle((Player) event.getPlayer(), view.inventory(),
                        view.session());
            } catch (RuntimeException failure) {
                MenuLog.warn("onOpen 回调失败: " + view.definition().key() + " -> " + failure);
            }
        }
    }

    /** 关闭通知：{@link cn.yvmou.ylib.menu.CloseHandler} 在这里触发。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        MenuView view = viewOf(event.getView());
        if (view == null || !(event.getPlayer() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getPlayer();
        UUID id = player.getUniqueId();
        // 玩家可能立刻又开了一个菜单（换界面）：那时新视图已经登记，不能把它的登记抹掉
        MenuView current = VIEWS.get(id);
        if (current == view) {
            VIEWS.remove(id, view);
        }
        MenuSession.markOpenFor(view.definition().key(), id, false);

        if (view.definition().closeHandler() != null) {
            try {
                view.definition().closeHandler().handle(player, view.inventory(), closeReason(event),
                        view.session());
            } catch (RuntimeException failure) {
                MenuLog.warn("onClose 回调失败: " + view.definition().key() + " -> " + failure);
            }
        }
    }

    /**
     * 关闭原因。
     * <p>
     * 走反射取 {@code InventoryCloseEvent#getReason()}：那个方法是较新版本才加进 Bukkit 的，
     * 直接调用会把本库钉在某个版本上；而 {@link cn.yvmou.ylib.menu.CloseHandler} 的第三个参数
     * 本来就是 {@code Object}，取不到就传 {@code null}（「为什么关的」对绝大多数回调并不重要）。
     */
    private static Object closeReason(InventoryCloseEvent event) {
        if (GET_REASON == null) {
            return null;
        }
        try {
            return GET_REASON.invoke(event);
        } catch (ReflectiveOperationException unavailable) {
            return null;
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    /** 退服：清掉这个玩家的全部 session（{@code close()} 不再销毁它，所以必须有一个明确的回收点）。 */
    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        VIEWS.remove(event.getPlayer().getUniqueId());
        MenuSession.dropAll(event.getPlayer().getUniqueId());
    }

    /**
     * 点击：把点击翻译成回调，并按 {@code interaction} 策略决定事件取不取消。
     * <p>
     * 判定「点的是菜单还是玩家背包」用 {@code getClickedInventory() == topInventory}，
     * <b>不用</b> {@code rawSlot < size}——后者在 {@code getView().getTopInventory()} 与
     * {@code getInventory()} 语义不同的服务端 / 代理环境下会判错。
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onClick(InventoryClickEvent event) {
        MenuView view = viewOf(event.getView());
        if (view == null) {
            return;
        }
        Inventory top = topInventoryOf(event.getView());
        boolean inMenu = event.getClickedInventory() == top;
        ClickType clickType = ClickType.of(event.getClick());

        // 先无条件取消，再决定跑不跑回调：顺序反了，回调抛异常就会漏掉取消，物品能被拖走
        boolean cancelledByOther = event.isCancelled();
        if (shouldCancel(view, event, inMenu)) {
            event.setCancelled(true);
        }
        if (cancelledByOther || !inMenu) {
            return;
        }
        int slot = event.getSlot();
        MenuView.Rendered rendered = view.renderedAt(slot);
        if (rendered == null) {
            // 没渲染过 / 兜底填充物（含点不到符号的格子）→ 等同于点到空槽
            return;
        }
        ItemStack cursor = event.getCursor();
        if (rendered.itemHandler() != null && cursor != null && !cursor.getType().isAir()) {
            // 手上有物品：这一格是「接收」而不是「放下」。与 interaction 策略无关地拦下，
            // 否则 ALLOW_MOVE 下原版会把物品真放进去，再叠一次回调
            event.setCancelled(true);
            drop(view, rendered, cursor, new ClickContext(view, event, clickType, rendered.slot(),
                    rendered.state()));
            return;
        }
        // 点击回调在这里才解析：按键位分表的回调（onLeftClick / onRightClick / Shift 组合）
        // 只有拿着真实的 ClickType 才查得到，渲染期没有这个信息
        ClickHandler handler = rendered.state().resolve(rendered.slot(), clickType);
        if (handler == null) {
            return;
        }
        dispatch(view, event, clickType, rendered, handler);
    }

    /** 跑一次回调：异常只记日志，不让服务端的事件处理带崩。 */
    private void dispatch(MenuView view, InventoryClickEvent event, ClickType clickType,
                          MenuView.Rendered rendered, ClickHandler handler) {
        ClickContext context = new ClickContext(view, event, clickType, rendered.slot(), rendered.state());
        try {
            handler.handle(rendered.slot(), context);
        } catch (RuntimeException failure) {
            // 玩家看到的「点了没反应」如果没有日志就无从排查
            MenuLog.warn("菜单动作执行失败: " + view.definition().key()
                    + " slot=" + rendered.slot().index() + " (" + clickType + ") -> " + failure);
        }
    }

    /** 把一件物品交给「接收物品」那一格的回调；异常只记日志。 */
    private void drop(MenuView view, MenuView.Rendered rendered, ItemStack dropped, ClickContext context) {
        try {
            rendered.itemHandler().handle(rendered.slot(), context, dropped);
        } catch (RuntimeException failure) {
            MenuLog.warn("菜单接收物品的处理器执行失败: " + view.definition().key()
                    + " slot=" + rendered.slot().index() + " -> " + failure);
        }
    }

    /**
     * 这次点击要不要取消。
     *
     * @param inMenu 点击是否落在菜单容器上（而不是玩家背包）
     */
    private static boolean shouldCancel(MenuView view, InventoryClickEvent event, boolean inMenu) {
        switch (view.definition().interaction()) {
            case ALLOW_MOVE:
                // 自由整理：菜单区与背包都不拦。但玩家的背包点击本来就不需要拦
                return false;
            case ALLOW_TAKE:
                if (!inMenu) {
                    return false;
                }
                // 只允许拿走：手上拿着物品去点菜单，就是「放入」，拦下
                return event.getCursor() != null && !event.getCursor().getType().isAir();
            case READ_ONLY:
            default:
                // 菜单区一律拦；玩家背包里的 Shift 移入与双击吸取（COLLECT_TO_CURSOR）也必须拦，防止吸出菜单假物品
                return inMenu || event.isShiftClick()
                        || event.getAction() == InventoryAction.COLLECT_TO_CURSOR;
        }
    }

    /**
     * 拖拽：{@code READ_ONLY} 下只要碰到菜单区就取消；{@code ALLOW_TAKE} 只拦「往里放」；
     * {@code ALLOW_MOVE} 全放行。
     * <p>
     * 只拦点击不拦拖拽是这类框架最常见的漏洞：拖拽能把菜单物品分配到多个槽位。
     * <p>
     * 例外是**「接收物品」的格子**：拖拽只落在这一格上时交给它的回调（这正是「把物品拖进去」这个手势），
     * 同样取消原版分配——不然物品会被真的放进去，而这一格的语义是「接收」。
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onDrag(InventoryDragEvent event) {
        MenuView view = viewOf(event.getView());
        if (view == null) {
            return;
        }
        boolean touchesMenu = false;
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot >= 0 && rawSlot < view.definition().size()) {
                touchesMenu = true;
                break;
            }
        }
        if (!touchesMenu) {
            // 整段都落在玩家背包里的拖拽交给原版：他得先把物品拖起来
            return;
        }
        if (dropByDrag(view, event)) {
            event.setCancelled(true);
            return;
        }
        switch (view.definition().interaction()) {
            case ALLOW_MOVE:
                return;
            case ALLOW_TAKE:
                if (event.getOldCursor() == null || event.getOldCursor().getType().isAir()) {
                    return;
                }
                event.setCancelled(true);
                return;
            case READ_ONLY:
            default:
                event.setCancelled(true);
        }
    }

    /**
     * 拖拽落在**唯一一格**「接收物品」的菜单槽上时把物品交给它，返回是否接了。
     * <p>
     * 要求「只落在一格」：拖过好几格是「分配物品」的手势，把它当成「放进某一格」只会让玩家
     * 莫名其妙地改掉一格；那一格由原版决定，不是他的本意。
     */
    private boolean dropByDrag(MenuView view, InventoryDragEvent event) {
        ItemStack cursor = event.getOldCursor();
        if (cursor == null || cursor.getType().isAir()) {
            return false;
        }
        int target = -1;
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < 0 || rawSlot >= view.definition().size()) {
                continue;
            }
            if (target >= 0 && rawSlot != target) {
                return false;
            }
            target = rawSlot;
        }
        if (target < 0) {
            return false;
        }
        MenuView.Rendered rendered = view.renderedAt(target);
        if (rendered == null || rendered.itemHandler() == null) {
            return false;
        }
        // 拖拽不是点击：没有 InventoryClickEvent 可给，ClickContext 的 event / clickType 只能是 null
        drop(view, rendered, cursor, new ClickContext(view, null, null, rendered.slot(), rendered.state()));
        return true;
    }

    /**
     * 漏斗 / 其他容器想把菜单里的物品抽走：一律拦下。
     * <p>
     * 这条与 {@code interaction} 策略无关——{@link Interaction#ALLOW_MOVE} 说的是「**玩家**可以自由整理」，
     * 而不是「可以被别的容器掏空」。菜单物品本来就是插件凭空造出来的，被抽走只会变成无源之物。
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMoveItem(InventoryMoveItemEvent event) {
        if (isMenuInventory(event.getSource()) || isMenuInventory(event.getDestination())) {
            event.setCancelled(true);
        }
    }

    /**
     * 玩家丢弃的物品落到菜单上：拦下。
     * <p>
     * 丢弃不经过容器、也不触发点击事件，因此只拦点击是管不住它的；而菜单里的格子不该被玩家的物品占据。
     */
    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(InventoryPickupItemEvent event) {
        if (isMenuInventory(event.getInventory())) {
            event.setCancelled(true);
        }
    }

    private static boolean isMenuInventory(Inventory inventory) {
        return inventory != null && inventory.getHolder() instanceof MenuView;
    }

    /**
     * 跨版本获取 {@link InventoryView#getTopInventory()}。
     * <p>
     * MC 1.20.4 及之前 {@code InventoryView} 是抽象类（{@code invokevirtual}），
     * MC 1.21+ 改为接口（{@code invokeinterface}）。以 1.20.4 编译的库在声明
     * {@code api-version: '1.21'} 的插件或 1.21+ 测试环境中直接虚调用会抛出
     * {@link IncompatibleClassChangeError}；经由运行期解析的 {@link MethodHandle}
     * 自动适配类与接口两种字节码形态且可被 JIT 内联。
     */
    private static final MethodHandle VIEW_GET_TOP_INVENTORY = resolveViewGetTopInventory();

    private static MethodHandle resolveViewGetTopInventory() {
        try {
            Method method = InventoryView.class.getMethod("getTopInventory");
            return MethodHandles.publicLookup()
                    .unreflect(method)
                    .asType(MethodType.methodType(Inventory.class, Object.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    static Inventory topInventoryOf(InventoryView view) {
        if (view == null) {
            return null;
        }
        if (VIEW_GET_TOP_INVENTORY != null) {
            try {
                return (Inventory) VIEW_GET_TOP_INVENTORY.invokeExact((Object) view);
            } catch (Throwable ex) {
                throw new IllegalStateException("Failed to invoke InventoryView#getTopInventory", ex);
            }
        }
        return view.getTopInventory();
    }

    /** 认出视图归属的菜单；不是本库的容器返回 {@code null}。 */
    static MenuView viewOf(InventoryView view) {
        Inventory top = topInventoryOf(view);
        if (top == null) {
            return null;
        }
        InventoryHolder holder = top.getHolder();
        return holder instanceof MenuView ? (MenuView) holder : null;
    }
}
