package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.ServerType;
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
import cn.yvmou.ylib.runtime.SharedEventBridge;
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
import org.jetbrains.annotations.Nullable;

import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 菜单注册表与事件派发器（支持多插件隔离与共享运行时单监听器模式）。
 * <ul>
 *   <li>共享前置插件 {@code YLibPlugin} 运行时仅向 Bukkit 注册一份全局监听器（{@code boundPlugin == null}），
 *       避免 N 个业务插件重复注册导致事件 N 次触发；</li>
 *   <li>无 {@code YLibPlugin} 的独立单测环境下按插件分别注册监听器，每个监听器仅响应归属自己插件的视图；</li>
 *   <li>{@link #shutdown(Plugin)} 仅释放目标插件自身的菜单定义、视图、session、监听器与回调配置，
 *       对其他在线插件零影响。</li>
 * </ul>
 */
public final class MenuRegistry implements Listener {

    private static final Object REGISTRY_LOCK = new Object();

    /** 菜单 ID（{@link MenuTemplate#menuId()}）→ 定义，按注册顺序保留。 */
    private static final Map<String, MenuDefinition> DEFINITIONS =
            new LinkedHashMap<String, MenuDefinition>();

    /** 菜单 ID → 当初登记的那个模板实例。 */
    private static final Map<String, MenuTemplate> TEMPLATES =
            new LinkedHashMap<String, MenuTemplate>();

    /** 定义 → 登记它的插件（按对象身份索引）。 */
    private static final Map<MenuDefinition, Plugin> PLUGINS =
            new IdentityHashMap<MenuDefinition, Plugin>();

    /** 玩家 → 他此刻开着的那个菜单视图。 */
    private static final Map<UUID, MenuView> VIEWS = new ConcurrentHashMap<UUID, MenuView>();

    /** 独立模式下的按插件监听器表。 */
    private static final Map<Plugin, MenuRegistry> LISTENERS = new ConcurrentHashMap<Plugin, MenuRegistry>();

    /** 共享运行时模式下的全服唯一监听器（由 {@code YLibPlugin} 挂载）。 */
    private static volatile MenuRegistry sharedListener;

    /** {@code InventoryCloseEvent#getReason()}；老服务端上没有这个方法，探测一次并缓存。 */
    private static final Method GET_REASON = findGetReason();

    @Nullable
    private final Plugin boundPlugin;

    private static Method findGetReason() {
        try {
            return InventoryCloseEvent.class.getMethod("getReason");
        } catch (NoSuchMethodException missing) {
            return null;
        }
    }

    private MenuRegistry() {
        this(null);
    }

    private MenuRegistry(@Nullable Plugin boundPlugin) {
        this.boundPlugin = boundPlugin;
    }

    // ---------- 共享运行时监听器托管 ----------

    /** 由 {@code YLibPlugin#onEnable} 挂载全服唯一的菜单事件派发监听器。 */
    public static void attachSharedListener(Plugin runtimePlugin) {
        if (runtimePlugin == null) {
            return;
        }
        synchronized (REGISTRY_LOCK) {
            if (sharedListener != null) {
                return;
            }
            MenuRegistry listener = new MenuRegistry(null);
            try {
                Bukkit.getPluginManager().registerEvents(listener, runtimePlugin);
                sharedListener = listener;
            } catch (RuntimeException noServer) {
            }
        }
    }

    /** 由 {@code YLibPlugin#onDisable} 卸载全服共享菜单事件派发监听器。 */
    public static void detachSharedListener() {
        MenuRegistry listener;
        synchronized (REGISTRY_LOCK) {
            listener = sharedListener;
            sharedListener = null;
        }
        if (listener != null) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
            }
        }
    }

    // ---------- 注册 ----------

    /** 登记事件派发；共享运行时激活时无需重复注册，独立模式下按插件登记一次。 */
    public static void init(Plugin plugin) {
        if (plugin == null) {
            throw new MenuConfigException("Menus.init(plugin) 的 plugin 是 null");
        }
        if (sharedListener != null) {
            return;
        }
        MenuRegistry listener = new MenuRegistry(plugin);
        if (LISTENERS.putIfAbsent(plugin, listener) != null) {
            return;
        }
        try {
            Bukkit.getPluginManager().registerEvents(listener, plugin);
        } catch (RuntimeException noServer) {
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
        synchronized (REGISTRY_LOCK) {
            MenuDefinition existing = DEFINITIONS.get(id);
            if (existing != null) {
                Plugin existingOwner = PLUGINS.get(existing);
                if (existingOwner != null && plugin != null && !existingOwner.equals(plugin)) {
                    throw new MenuConfigException("菜单 ID 冲突: '" + id + "' 已被插件 "
                            + existingOwner.getName() + " 注册，无法由 " + plugin.getName() + " 重复注册");
                }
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
        MenuDefinition removed;
        Plugin owner;
        synchronized (REGISTRY_LOCK) {
            removed = DEFINITIONS.remove(key);
            TEMPLATES.remove(key);
            if (removed == null) {
                return false;
            }
            owner = PLUGINS.remove(removed);
        }
        closeViewsForDefinition(owner, removed, false);
        MenuSession.clearForMenuKeys(Collections.singletonList(removed.key()));
        return true;
    }

    private static void closeViewsForDefinition(@Nullable Plugin owner, @Nullable MenuDefinition removed, boolean shuttingDown) {
        if (removed == null) {
            return;
        }
        for (MenuView view : new ArrayList<MenuView>(VIEWS.values())) {
            if (view.definition() != removed) {
                continue;
            }
            Player viewer = view.viewer();
            if (viewer == null) {
                continue;
            }
            VIEWS.remove(viewer.getUniqueId(), view);
            Runnable closeTask = new Runnable() {
                @Override
                public void run() {
                    try {
                        viewer.closeInventory();
                    } catch (RuntimeException ignored) {
                    }
                }
            };
            if (shuttingDown) {
                closeViewOnShutdown(owner, viewer, closeTask);
            } else if (MenuScheduler.injected(owner)) {
                MenuScheduler.runNextTick(owner, viewer, closeTask);
            } else {
                closeTask.run();
            }
        }
    }

    /**
     * 插件卸载时关闭玩家界面：严禁调度到正在停用的 {@code owner} 插件（会被立即取消），
     * 在 Folia/Canvas 共享运行时下通过仍在线的 {@code YLibPlugin} 实体调度器安全切回实体线程，
     * 在 Paper/Spigot/单测环境下直接同步执行 {@code closeInventory()}。
     */
    private static void closeViewOnShutdown(@Nullable Plugin owner, Player viewer, Runnable closeTask) {
        ServerType serverType = ServerType.detectServerType();
        if (serverType == ServerType.FOLIA || serverType == ServerType.CANVAS) {
            Plugin shared = SharedEventBridge.getSharedPlugin();
            if (shared != null && shared != owner && isPluginEnabledSafe(shared)) {
                if (scheduleViaEntityScheduler(shared, viewer, closeTask)) {
                    return;
                }
            }
        }
        closeTask.run();
    }

    private static boolean isPluginEnabledSafe(Plugin plugin) {
        try {
            return plugin.isEnabled();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean scheduleViaEntityScheduler(Plugin sharedPlugin, Player viewer, final Runnable task) {
        try {
            Method getScheduler = viewer.getClass().getMethod("getScheduler");
            Object entityScheduler = getScheduler.invoke(viewer);
            if (entityScheduler == null) {
                return false;
            }
            Method runMethod = entityScheduler.getClass().getMethod(
                    "run", Plugin.class, Consumer.class, Runnable.class);
            Consumer<Object> adapter = new Consumer<Object>() {
                @Override
                public void accept(Object ignored) {
                    task.run();
                }
            };
            runMethod.invoke(entityScheduler, sharedPlugin, adapter, null);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static MenuDefinition rebuild(Plugin plugin, MenuTemplate template) {
        MenuConfig config = template.getClass().getAnnotation(MenuConfig.class);
        MenuBuilder builder = new MenuBuilder();
        template.declare(builder);

        YamlConfiguration yaml = config == null ? null
                : MenuConfigLoader.readAll(plugin, template, builder.symbols(), config);
        String[] rows = yaml == null ? template.layout()
                : MenuConfigLoader.readLayout(plugin, yaml, config.path(), template, builder.symbols().keySet());
        MenuDefinition definition = builder.build(template, config, rows);
        if (yaml != null) {
            MenuConfigLoader.readItems(plugin, definition, yaml, config);
        }
        String logId = menuIdOf(template);
        for (String warning : definition.warnings()) {
            MenuLog.warn(plugin, logId + ": " + warning);
        }
        return definition;
    }

    // ---------- 热重载 ----------

    public static MenuDefinition reload(Plugin plugin, MenuTemplate template) {
        if (template == null) {
            return null;
        }
        String id = menuIdOf(template);
        MenuDefinition previous;
        MenuDefinition replacement;
        Plugin owner;
        synchronized (REGISTRY_LOCK) {
            previous = DEFINITIONS.get(id);
            if (previous == null) {
                return null;
            }
            MenuTemplate registered = TEMPLATES.containsKey(id) ? TEMPLATES.get(id) : template;
            owner = plugin != null ? plugin : PLUGINS.get(previous);
            replacement = rebuild(owner, registered);
            DEFINITIONS.put(id, replacement);
            if (owner != null) {
                PLUGINS.put(replacement, owner);
            }
            if (previous != replacement) {
                PLUGINS.remove(previous);
            }
        }
        reattach(owner, previous, replacement);
        return replacement;
    }

    /**
     * 仅重载归属于 {@code plugin} 的菜单；传 {@code null} 时重载全部已注册菜单。
     */
    public static int reloadAll(@Nullable Plugin plugin) {
        List<MenuTemplate> snapshot = new ArrayList<MenuTemplate>();
        synchronized (REGISTRY_LOCK) {
            for (Map.Entry<String, MenuDefinition> entry : DEFINITIONS.entrySet()) {
                MenuDefinition def = entry.getValue();
                if (plugin != null && !plugin.equals(PLUGINS.get(def))) {
                    continue;
                }
                MenuTemplate tpl = TEMPLATES.get(entry.getKey());
                if (tpl != null) {
                    snapshot.add(tpl);
                }
            }
        }
        int reloaded = 0;
        for (MenuTemplate template : snapshot) {
            if (reload(plugin, template) != null) {
                reloaded++;
            }
        }
        return reloaded;
    }

    private static void reattach(@Nullable Plugin owner, MenuDefinition previous, MenuDefinition replacement) {
        if (previous == replacement) {
            return;
        }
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
                        MenuLog.warn(owner, replacement.key() + " 的布局行数变了（容器大小 " + previous.size()
                                + " → " + replacement.size() + "）：已经开着的那个界面只能关掉重开，"
                                + "它的容器大小在打开时就定稿了");
                    }
                }
            };
            if (MenuScheduler.injected(owner) && viewer != null) {
                MenuScheduler.runNextTick(owner, viewer, task);
            } else {
                task.run();
            }
        }
    }

    // ---------- 查询 ----------

    public static MenuDefinition definitionOf(MenuTemplate template) {
        if (template == null) {
            return null;
        }
        String id = menuIdOf(template);
        synchronized (REGISTRY_LOCK) {
            return DEFINITIONS.get(id);
        }
    }

    public static MenuDefinition definitionOf(String menuId) {
        if (menuId == null || menuId.trim().isEmpty()) {
            return null;
        }
        String key = menuId.trim();
        synchronized (REGISTRY_LOCK) {
            return DEFINITIONS.get(key);
        }
    }

    private static MenuDefinition require(MenuTemplate template) {
        MenuDefinition definition = definitionOf(template);
        if (definition == null) {
            throw new MenuConfigException((template == null ? "null" : menuIdOf(template))
                    + " 还没注册：先在 onEnable 里调用 Menus.register(plugin, template)");
        }
        return definition;
    }

    public static MenuSession sessionOf(Class<?> menu, Player viewer) {
        return sessionOf(menu == null ? null : menu.getName(), viewer);
    }

    public static MenuSession sessionOf(MenuTemplate template, Player viewer) {
        return sessionOf(template == null ? null : menuIdOf(template), viewer);
    }

    public static MenuSession sessionOf(String menuId, Player viewer) {
        MenuDefinition definition = definitionOf(menuId);
        if (definition == null) {
            throw new MenuConfigException((menuId == null ? "null" : menuId)
                    + " 还没注册：先在 onEnable 里调用 Menus.register(plugin, template)");
        }
        return MenuSession.of(definition.key(), viewer, ttlOf(definition));
    }

    public static List<MenuDefinition> definitions() {
        synchronized (REGISTRY_LOCK) {
            return Collections.unmodifiableList(new ArrayList<MenuDefinition>(DEFINITIONS.values()));
        }
    }

    public static List<MenuDefinition> definitions(@Nullable Plugin plugin) {
        if (plugin == null) {
            return definitions();
        }
        List<MenuDefinition> owned = new ArrayList<MenuDefinition>();
        synchronized (REGISTRY_LOCK) {
            for (MenuDefinition def : DEFINITIONS.values()) {
                if (plugin.equals(PLUGINS.get(def))) {
                    owned.add(def);
                }
            }
        }
        return Collections.unmodifiableList(owned);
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

    public static MenuDefinition openingOf(Player viewer) {
        MenuView view = viewer == null ? null : VIEWS.get(viewer.getUniqueId());
        return view == null ? null : view.definition();
    }

    public static MenuView viewOf(Player viewer) {
        return viewer == null ? null : VIEWS.get(viewer.getUniqueId());
    }

    public static Plugin pluginOf(Player viewer) {
        MenuView view = viewOf(viewer);
        return view == null ? null : pluginOfDefinition(view.definition());
    }

    public static Plugin pluginOfDefinition(MenuDefinition definition) {
        if (definition == null) {
            return null;
        }
        synchronized (REGISTRY_LOCK) {
            return PLUGINS.get(definition);
        }
    }

    private static long ttlOf(MenuDefinition definition) {
        MenuConfig config = definition.config();
        return config == null ? 1800L : config.sessionTtl();
    }

    // ---------- 隔离卸载与全量停机 ----------

    /**
     * 仅释放归属于 {@code plugin} 的菜单定义、打开视图、session、独立监听器以及日志/调度/动作配置，
     * 绝不影响其他插件。
     */
    public static void shutdown(@Nullable Plugin plugin) {
        if (plugin == null) {
            return;
        }
        MenuRegistry listener = LISTENERS.remove(plugin);
        if (listener != null) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
            }
        }
        List<MenuDefinition> removedDefs = new ArrayList<MenuDefinition>();
        Set<String> removedSessionKeys = new LinkedHashSet<String>();
        synchronized (REGISTRY_LOCK) {
            List<String> keysToRemove = new ArrayList<String>();
            for (Map.Entry<String, MenuDefinition> entry : DEFINITIONS.entrySet()) {
                if (plugin.equals(PLUGINS.get(entry.getValue()))) {
                    keysToRemove.add(entry.getKey());
                    removedDefs.add(entry.getValue());
                    removedSessionKeys.add(entry.getValue().key());
                }
            }
            for (String key : keysToRemove) {
                MenuDefinition def = DEFINITIONS.remove(key);
                TEMPLATES.remove(key);
                if (def != null) {
                    PLUGINS.remove(def);
                }
            }
        }
        MenuScheduler.clear(plugin);
        for (MenuDefinition def : removedDefs) {
            closeViewsForDefinition(plugin, def, true);
        }
        MenuSession.clearForMenuKeys(removedSessionKeys);
        MenuLog.clear(plugin);
        MenuActionsHolder.clear(plugin);
    }

    /** 停机 / 单测收尾：清掉全部插件的注册表、监听器与 session。 */
    public static void shutdownAll() {
        detachSharedListener();
        for (MenuRegistry listener : new ArrayList<MenuRegistry>(LISTENERS.values())) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
            }
        }
        LISTENERS.clear();
        synchronized (REGISTRY_LOCK) {
            DEFINITIONS.clear();
            TEMPLATES.clear();
            PLUGINS.clear();
        }
        VIEWS.clear();
        MenuSession.clear();
        MenuScheduler.reset();
        MenuLog.clearAll();
        MenuActionsHolder.clearAll();
    }

    // ---------- 事件 ----------

    private boolean handles(@Nullable MenuView view) {
        if (view == null) {
            return false;
        }
        if (boundPlugin == null) {
            return true;
        }
        Plugin owner = pluginOfDefinition(view.definition());
        return owner == null || boundPlugin.equals(owner);
    }

    @EventHandler(priority = EventPriority.MONITOR, ignoreCancelled = true)
    public void onOpen(InventoryOpenEvent event) {
        MenuView view = viewOf(event.getView());
        if (!handles(view) || !(event.getPlayer() instanceof Player)) {
            return;
        }
        if (view.definition().openHandler() != null) {
            try {
                view.definition().openHandler().handle((Player) event.getPlayer(), view.inventory(),
                        view.session());
            } catch (RuntimeException failure) {
                MenuLog.warn(pluginOfDefinition(view.definition()),
                        "onOpen 回调失败: " + view.definition().key() + " -> " + failure);
            }
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        MenuView view = viewOf(event.getView());
        if (!handles(view) || !(event.getPlayer() instanceof Player)) {
            return;
        }
        Player player = (Player) event.getPlayer();
        UUID id = player.getUniqueId();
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
                MenuLog.warn(pluginOfDefinition(view.definition()),
                        "onClose 回调失败: " + view.definition().key() + " -> " + failure);
            }
        }
    }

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

    @EventHandler(priority = EventPriority.MONITOR)
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        if (boundPlugin == null) {
            VIEWS.remove(uuid);
            MenuSession.dropAll(uuid);
            return;
        }
        MenuView current = VIEWS.get(uuid);
        if (current != null && handles(current)) {
            VIEWS.remove(uuid, current);
        }
        Set<String> ownedKeys = new LinkedHashSet<String>();
        synchronized (REGISTRY_LOCK) {
            for (MenuDefinition def : DEFINITIONS.values()) {
                if (boundPlugin.equals(PLUGINS.get(def))) {
                    ownedKeys.add(def.key());
                }
            }
        }
        MenuSession.dropForMenuKeys(ownedKeys, uuid);
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onClick(InventoryClickEvent event) {
        MenuView view = viewOf(event.getView());
        if (!handles(view)) {
            return;
        }
        Inventory top = topInventoryOf(event.getView());
        boolean inMenu = event.getClickedInventory() == top;
        ClickType clickType = ClickType.of(event.getClick());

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
            return;
        }
        ItemStack cursor = event.getCursor();
        if (rendered.itemHandler() != null && cursor != null && !cursor.getType().isAir()) {
            event.setCancelled(true);
            drop(view, rendered, cursor, new ClickContext(view, event, clickType, rendered.slot(),
                    rendered.state()));
            return;
        }
        ClickHandler handler = rendered.state().resolve(rendered.slot(), clickType);
        if (handler == null) {
            return;
        }
        dispatch(view, event, clickType, rendered, handler);
    }

    private void dispatch(MenuView view, InventoryClickEvent event, ClickType clickType,
                          MenuView.Rendered rendered, ClickHandler handler) {
        ClickContext context = new ClickContext(view, event, clickType, rendered.slot(), rendered.state());
        try {
            handler.handle(rendered.slot(), context);
        } catch (RuntimeException failure) {
            MenuLog.warn(pluginOfDefinition(view.definition()),
                    "菜单动作执行失败: " + view.definition().key()
                            + " slot=" + rendered.slot().index() + " (" + clickType + ") -> " + failure);
        }
    }

    private void drop(MenuView view, MenuView.Rendered rendered, ItemStack dropped, ClickContext context) {
        try {
            rendered.itemHandler().handle(rendered.slot(), context, dropped);
        } catch (RuntimeException failure) {
            MenuLog.warn(pluginOfDefinition(view.definition()),
                    "菜单接收物品的处理器执行失败: " + view.definition().key()
                            + " slot=" + rendered.slot().index() + " -> " + failure);
        }
    }

    private static boolean shouldCancel(MenuView view, InventoryClickEvent event, boolean inMenu) {
        switch (view.definition().interaction()) {
            case ALLOW_MOVE:
                return false;
            case ALLOW_TAKE:
                if (!inMenu) {
                    return false;
                }
                return event.getCursor() != null && !event.getCursor().getType().isAir();
            case READ_ONLY:
            default:
                return inMenu || event.isShiftClick()
                        || event.getAction() == InventoryAction.COLLECT_TO_CURSOR;
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = false)
    public void onDrag(InventoryDragEvent event) {
        MenuView view = viewOf(event.getView());
        if (!handles(view)) {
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
        drop(view, rendered, cursor, new ClickContext(view, null, null, rendered.slot(), rendered.state()));
        return true;
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onMoveItem(InventoryMoveItemEvent event) {
        if (isHandledMenuInventory(event.getSource()) || isHandledMenuInventory(event.getDestination())) {
            event.setCancelled(true);
        }
    }

    @EventHandler(priority = EventPriority.HIGH, ignoreCancelled = true)
    public void onPickup(InventoryPickupItemEvent event) {
        if (isHandledMenuInventory(event.getInventory())) {
            event.setCancelled(true);
        }
    }

    private boolean isHandledMenuInventory(Inventory inventory) {
        if (inventory == null) {
            return false;
        }
        InventoryHolder holder = inventory.getHolder();
        return holder instanceof MenuView && handles((MenuView) holder);
    }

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

    static MenuView viewOf(InventoryView view) {
        Inventory top = topInventoryOf(view);
        if (top == null) {
            return null;
        }
        InventoryHolder holder = top.getHolder();
        return holder instanceof MenuView ? (MenuView) holder : null;
    }
}
