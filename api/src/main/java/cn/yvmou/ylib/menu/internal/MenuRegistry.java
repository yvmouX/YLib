package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.ServerType;
import cn.yvmou.ylib.menu.ClickContext;
import cn.yvmou.ylib.menu.ClickHandler;
import cn.yvmou.ylib.menu.ClickType;
import cn.yvmou.ylib.menu.MenuBuilder;
import cn.yvmou.ylib.menu.MenuConfig;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.MenuControl;
import cn.yvmou.ylib.menu.MenuDefinition;
import cn.yvmou.ylib.menu.MenuEventSpec;
import cn.yvmou.ylib.menu.MenuSession;
import cn.yvmou.ylib.menu.MenuTemplate;
import cn.yvmou.ylib.menu.MenuView;
import cn.yvmou.ylib.menu.Slot;
import cn.yvmou.ylib.menu.action.MenuActionParser;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.yaml.YamlMenuTemplate;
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
 * 菜单注册表与事件派发器（支持多插件隔离、共享运行时单监听器、纯 YAML 菜单与生命周期事件）。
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

    static {
        MenuActionsHolder.registerOpener(new MenuActionsHolder.MenuOpener() {
            @Override
            public boolean open(Plugin plugin, Player viewer, String menuId, Map<String, String> args) {
                return openById(plugin, viewer, menuId, args);
            }
        });
    }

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
            MenuDefinition definition = rebuild(plugin, template, false);
            TEMPLATES.put(id, template);
            DEFINITIONS.put(id, definition);
            if (plugin != null) {
                PLUGINS.put(definition, plugin);
            }
            return definition;
        }
    }

    /**
     * 注册或热更新纯 YAML 菜单模板：同一插件重复加载同 ID 时无缝替换定义并重绘已打开视图。
     */
    public static MenuDefinition registerYaml(Plugin plugin, YamlMenuTemplate template) {
        if (template == null) {
            throw new MenuConfigException("YamlMenuTemplate 是 null");
        }
        String id = menuIdOf(template);
        MenuDefinition previous;
        MenuDefinition replacement;
        synchronized (REGISTRY_LOCK) {
            previous = DEFINITIONS.get(id);
            if (previous != null) {
                Plugin existingOwner = PLUGINS.get(previous);
                if (existingOwner != null && plugin != null && !existingOwner.equals(plugin)) {
                    throw new MenuConfigException("菜单 ID 冲突: '" + id + "' 已被插件 "
                            + existingOwner.getName() + " 注册，无法由 " + plugin.getName() + " 重复注册");
                }
            }
            replacement = rebuild(plugin, template, false);
            TEMPLATES.put(id, template);
            DEFINITIONS.put(id, replacement);
            if (plugin != null) {
                PLUGINS.put(replacement, plugin);
            }
            if (previous != null && previous != replacement) {
                PLUGINS.remove(previous);
            }
        }
        if (previous != null) {
            reattach(plugin, previous, replacement);
        }
        return replacement;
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
            view.markClosed();
            final Player viewer = view.viewer();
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

    private static MenuDefinition rebuild(Plugin plugin, MenuTemplate template, boolean reloading) {
        if (reloading && template instanceof YamlMenuTemplate) {
            ((YamlMenuTemplate) template).reloadFromSource();
        }
        MenuConfig config = template.getClass().getAnnotation(MenuConfig.class);
        MenuBuilder builder = new MenuBuilder();
        template.declare(builder);

        YamlConfiguration yaml = config == null ? null
                : MenuConfigLoader.readAll(plugin, template, builder.symbols(), config);
        MenuDefinition definition;
        if (yaml != null) {
            List<String[]> layoutPages = MenuConfigLoader.prepareHybrid(
                    plugin, builder, yaml, config.path(), template);
            definition = builder.build(template, config, layoutPages);
            MenuConfigLoader.readItems(plugin, definition, yaml, config);
        } else {
            definition = builder.build(template, config);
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
        return reloadById(plugin, menuIdOf(template), template);
    }

    /** 按 menuId 热重载单个菜单（同时支持 {@code @MenuConfig} 模板与纯 YAML 磁盘菜单）。 */
    public static MenuDefinition reload(Plugin plugin, String menuId) {
        if (menuId == null || menuId.trim().isEmpty()) {
            return null;
        }
        return reloadById(plugin, menuId.trim(), null);
    }

    private static MenuDefinition reloadById(@Nullable Plugin plugin, String id, @Nullable MenuTemplate fallback) {
        MenuDefinition previous;
        MenuDefinition replacement;
        Plugin owner;
        synchronized (REGISTRY_LOCK) {
            previous = DEFINITIONS.get(id);
            if (previous == null) {
                return null;
            }
            MenuTemplate registered = TEMPLATES.containsKey(id) ? TEMPLATES.get(id) : fallback;
            if (registered == null) {
                return null;
            }
            owner = plugin != null ? plugin : PLUGINS.get(previous);
            replacement = rebuild(owner, registered, true);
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
        List<String> ids = new ArrayList<String>();
        synchronized (REGISTRY_LOCK) {
            for (Map.Entry<String, MenuDefinition> entry : DEFINITIONS.entrySet()) {
                MenuDefinition def = entry.getValue();
                if (plugin != null && !plugin.equals(PLUGINS.get(def))) {
                    continue;
                }
                if (TEMPLATES.containsKey(entry.getKey())) {
                    ids.add(entry.getKey());
                }
            }
        }
        int reloaded = 0;
        for (String id : ids) {
            if (reloadById(plugin, id, null) != null) {
                reloaded++;
            }
        }
        return reloaded;
    }

    private static void reattach(@Nullable final Plugin owner, final MenuDefinition previous,
                                 final MenuDefinition replacement) {
        if (previous == replacement) {
            return;
        }
        for (final MenuView view : new ArrayList<MenuView>(VIEWS.values())) {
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
                        MenuLog.warn(owner, replacement.key() + " 的布局行数或容器类型变了（容器大小 " + previous.size()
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

    private static MenuDefinition resolveTarget(@Nullable Plugin preferredOwner, String menuId) {
        if (menuId == null || menuId.trim().isEmpty()) {
            return null;
        }
        String key = menuId.trim();
        synchronized (REGISTRY_LOCK) {
            MenuDefinition exact = DEFINITIONS.get(key);
            if (exact != null) {
                return exact;
            }
            MenuDefinition fallback = null;
            for (MenuDefinition candidate : DEFINITIONS.values()) {
                if (candidate.template() != null
                        && key.equals(candidate.template().getClass().getSimpleName())) {
                    if (preferredOwner != null && preferredOwner.equals(PLUGINS.get(candidate))) {
                        return candidate;
                    }
                    if (fallback == null) {
                        fallback = candidate;
                    }
                }
            }
            return fallback;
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

    private static MenuDefinition requireId(String menuId) {
        MenuDefinition definition = resolveTarget(null, menuId);
        if (definition == null) {
            throw new MenuConfigException((menuId == null ? "null" : menuId)
                    + " 还没注册：请先通过 Menus.register / Menus.loadYaml 注册菜单");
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

    /** 由 {@link MenuActionsHolder} 默认 {@code open_menu} 钩子调用，支持按 ID / 简单类名与 {@code args} 打开。 */
    private static boolean openById(@Nullable Plugin plugin, Player viewer, String menuId, Map<String, String> args) {
        MenuDefinition definition = resolveTarget(plugin, menuId);
        if (definition == null) {
            return false;
        }
        open(definition, viewer, Collections.<String, String>emptyMap(), args, null);
        return true;
    }

    public static MenuSession open(String menuId, Player viewer) {
        return open(requireId(menuId), viewer, Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(), null);
    }

    public static MenuSession open(String menuId, Player viewer, Map<String, String> args) {
        return open(requireId(menuId), viewer, Collections.<String, String>emptyMap(), args, null);
    }

    public static MenuSession open(MenuTemplate template, Player viewer, Map<String, String> titleVars) {
        return open(require(template), viewer, titleVars, null, null);
    }

    public static MenuSession open(MenuTemplate template, Player viewer, Map<String, String> titleVars,
                                   Map<String, String> args, Consumer<MenuSession> state) {
        return open(require(template), viewer, titleVars, args, state);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer) {
        return open(definition, viewer, Collections.<String, String>emptyMap(), null, null);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars) {
        return open(definition, viewer, titleVars, null, null);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars,
                                   Consumer<MenuSession> state) {
        return open(definition, viewer, titleVars, null, state);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars,
                                   Map<String, String> args, Consumer<MenuSession> state) {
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
        Map<String, String> safeVars = titleVars == null ? Collections.<String, String>emptyMap() : titleVars;
        Map<String, String> mergedArgs = mergeArgs(definition.defaultArgs(), args);

        // 打开前 events.open 准入校验：不通过则执行 openDeny 且绝不打开容器
        MenuEventSpec events = definition.events();
        if (events != null && events.openCondition() != null) {
            Plugin owner = pluginOfDefinition(definition);
            MenuContext preOpen = new PreOpenContext(definition, viewer, session, mergedArgs, owner);
            if (!events.canOpen(preOpen)) {
                if (!events.openDeny().isEmpty()) {
                    events.openDeny().run(owner, preOpen);
                }
                return session;
            }
        }

        MenuView view = MenuView.create(definition, viewer, session, safeVars, mergedArgs);
        MenuView previous = VIEWS.put(viewer.getUniqueId(), view);
        if (previous != null && previous != view) {
            previous.cancelTasks();
        }
        view.markRegistered();
        MenuSession.markOpenFor(definition.key(), viewer.getUniqueId(), true);
        viewer.openInventory(view.inventory());
        return session;
    }

    /** 异尺寸切布局重建容器时重新绑定玩家当前视图。 */
    public static void rebindView(Player viewer, MenuView view) {
        if (viewer == null || view == null) {
            return;
        }
        VIEWS.put(viewer.getUniqueId(), view);
        view.markRegistered();
        MenuSession.markOpenFor(view.definition().key(), viewer.getUniqueId(), true);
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
        return definition.sessionTtl();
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

    // ---------- 隔离卸载与全量停机 ----------

    /**
     * 仅释放归属于 {@code plugin} 的菜单定义、打开视图、session、独立监听器以及日志/调度/动作/SPI/条件注册表。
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
        MenuSpiRegistry.clear(plugin);
        MenuConditions.clear(plugin);
        MenuActionParser.clear(plugin);
    }

    /** 停机 / 单测收尾：清掉全部插件的注册表、监听器、任务句柄与扩展注册表。 */
    public static void shutdownAll() {
        detachSharedListener();
        for (MenuRegistry listener : new ArrayList<MenuRegistry>(LISTENERS.values())) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
            }
        }
        LISTENERS.clear();
        for (MenuView view : new ArrayList<MenuView>(VIEWS.values())) {
            view.markClosed();
        }
        VIEWS.clear();
        synchronized (REGISTRY_LOCK) {
            DEFINITIONS.clear();
            TEMPLATES.clear();
            PLUGINS.clear();
        }
        MenuSession.clear();
        MenuScheduler.reset();
        MenuLog.clearAll();
        MenuActionsHolder.clearAll();
        MenuSpiRegistry.clearAll();
        MenuConditions.clearAll();
        MenuActionParser.clearAll();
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
        if (view.isSuppressingTransition()) {
            return;
        }
        MenuDefinition definition = view.definition();
        Plugin owner = pluginOfDefinition(definition);
        if (definition.openHandler() != null) {
            try {
                definition.openHandler().handle((Player) event.getPlayer(), view.inventory(),
                        view.session());
            } catch (RuntimeException failure) {
                MenuLog.warn(owner, "onOpen 回调失败: " + definition.key() + " -> " + failure);
            }
        }
        MenuEventSpec events = definition.events();
        if (events != null && !events.onOpen().isEmpty()) {
            events.onOpen().run(owner, view);
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onClose(InventoryCloseEvent event) {
        Inventory top = topInventoryOf(event.getView());
        MenuView view = viewOfTop(top);
        if (!handles(view) || !(event.getPlayer() instanceof Player)) {
            return;
        }
        if (view.isSuppressingTransition() || top != view.inventory()) {
            return;
        }
        if (!view.markClosed()) {
            return;
        }
        Player player = (Player) event.getPlayer();
        UUID id = player.getUniqueId();
        MenuView current = VIEWS.get(id);
        if (current == view) {
            VIEWS.remove(id, view);
        }
        MenuDefinition definition = view.definition();
        if (current == view || current == null || !definition.key().equals(current.definition().key())) {
            MenuSession.markOpenFor(definition.key(), id, false);
        }

        Plugin owner = pluginOfDefinition(definition);
        if (definition.closeHandler() != null) {
            try {
                definition.closeHandler().handle(player, view.inventory(), closeReason(event),
                        view.session());
            } catch (RuntimeException failure) {
                MenuLog.warn(owner, "onClose 回调失败: " + definition.key() + " -> " + failure);
            }
        }
        MenuEventSpec events = definition.events();
        if (events != null && !events.onClose().isEmpty()) {
            events.onClose().run(owner, view);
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
            MenuView removed = VIEWS.remove(uuid);
            if (removed != null) {
                removed.markClosed();
            }
            MenuSession.dropAll(uuid);
            return;
        }
        MenuView current = VIEWS.get(uuid);
        if (current != null && handles(current)) {
            current.markClosed();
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
            int cols = Math.max(1, view.activeColumns());
            Slot emptySlot = new Slot(slot, slot / cols, slot % cols);
            fireCatchEvent(view, new ClickContext(view, event, clickType, emptySlot, null, null));
            return;
        }
        ItemStack cursor = event.getCursor();
        if (rendered.itemHandler() != null && cursor != null && !cursor.getType().isAir()) {
            event.setCancelled(true);
            drop(view, rendered, cursor, new ClickContext(view, event, clickType, rendered.slot(),
                    rendered.state(), rendered.iconState()));
            return;
        }
        ClickContext context = new ClickContext(view, event, clickType, rendered.slot(),
                rendered.state(), rendered.iconState());
        ClickHandler handler = context.handler();
        if (handler == null) {
            fireCatchEvent(view, context);
            return;
        }
        dispatch(view, clickType, rendered, context, handler);
    }

    private void fireCatchEvent(MenuView view, ClickContext context) {
        MenuEventSpec events = view.definition().events();
        if (events != null && !events.onCatch().isEmpty()) {
            events.onCatch().run(pluginOfDefinition(view.definition()), context);
        }
    }

    private void dispatch(MenuView view, ClickType clickType, MenuView.Rendered rendered,
                          ClickContext context, ClickHandler handler) {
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
        int activeSize = view.activeSize();
        boolean touchesMenu = false;
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot >= 0 && rawSlot < activeSize) {
                touchesMenu = true;
                break;
            }
        }
        if (!touchesMenu) {
            return;
        }
        if (dropByDrag(view, event, activeSize)) {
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

    private boolean dropByDrag(MenuView view, InventoryDragEvent event, int activeSize) {
        ItemStack cursor = event.getOldCursor();
        if (cursor == null || cursor.getType().isAir()) {
            return false;
        }
        int target = -1;
        for (int rawSlot : event.getRawSlots()) {
            if (rawSlot < 0 || rawSlot >= activeSize) {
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
        drop(view, rendered, cursor, new ClickContext(view, null, null, rendered.slot(),
                rendered.state(), rendered.iconState()));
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
        return viewOfTop(topInventoryOf(view));
    }

    private static MenuView viewOfTop(Inventory top) {
        if (top == null) {
            return null;
        }
        InventoryHolder holder = top.getHolder();
        return holder instanceof MenuView ? (MenuView) holder : null;
    }

    /** 打开前准入校验与 {@code open.deny} 动作使用的轻量上下文（此时尚未创建容器）。 */
    private static final class PreOpenContext implements MenuContext {

        private final MenuDefinition definition;
        private final Player viewer;
        private final MenuSession session;
        private final Map<String, String> args;
        private final Plugin plugin;

        PreOpenContext(MenuDefinition definition, Player viewer, MenuSession session,
                       Map<String, String> args, Plugin plugin) {
            this.definition = definition;
            this.viewer = viewer;
            this.session = session;
            this.args = args;
            this.plugin = plugin;
        }

        @Override
        public Player viewer() {
            return viewer;
        }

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
            return null;
        }

        @Override
        public MenuSession session() {
            return session;
        }

        @Override
        public List<Slot> symbolSlots() {
            return Collections.emptyList();
        }

        @Override
        public Slot slot() {
            return null;
        }

        @Override
        public int page() {
            return session == null ? 0 : session.page();
        }

        @Override
        public void page(int page) {
            if (session != null) {
                session.page(page);
            }
        }

        @Override
        public int perPage() {
            return 0;
        }

        @Override
        public int pageCount() {
            return -1;
        }

        @Override
        public int indexInSymbol(Slot slot) {
            return -1;
        }

        @Override
        public Map<String, String> args() {
            return args;
        }

        @Override
        public int layoutIndex() {
            return session == null ? 0 : session.layoutIndex();
        }

        @Override
        public int layoutCount() {
            return definition.layoutCount();
        }

        @Override
        public Plugin plugin() {
            return plugin;
        }
    }
}
