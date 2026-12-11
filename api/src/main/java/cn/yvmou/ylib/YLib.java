package cn.yvmou.ylib;

import cn.yvmou.ylib.bossbar.BossBarService;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.config.ConfigurationManager;
import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.database.DatabaseConfig;
import cn.yvmou.ylib.database.DatabasePoolSnapshot;
import cn.yvmou.ylib.dialog.DialogService;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.input.ChatInput;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.menu.Menus;
import cn.yvmou.ylib.message.MessageService;
import cn.yvmou.ylib.message.MessageSettings;
import cn.yvmou.ylib.messaging.CrossServerBus;
import cn.yvmou.ylib.messaging.CrossServerConfig;
import cn.yvmou.ylib.messaging.RedisBusSnapshot;
import cn.yvmou.ylib.module.ModuleManager;
import cn.yvmou.ylib.permission.PermissionRegistry;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalSchedulerProvider;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;

/**
 * YLib 按插件隔离的运行时上下文入口。
 * <p>
 * 共享前置插件架构下，每个业务插件通过 {@link #init(Plugin)} 获得独立隔离的 {@code YLib} 上下文，
 * 在 {@code onDisable()} 中调用 {@link #shutdown(Plugin)}（同时由 {@code YLibPlugin} 监听
 * {@code PluginDisableEvent} 自动兜底回收），卸载单个插件绝不影响其他在线插件的命令、任务、菜单、
 * BossBar、Dialog 与共享数据库/Redis 底层连接。
 * </p>
 */
public final class YLib {

    private static final ConcurrentHashMap<Plugin, YLib> CONTEXTS = new ConcurrentHashMap<Plugin, YLib>();

    /**
     * 为指定插件初始化（或获取已初始化的）独立 YLib 上下文。
     */
    @NotNull
    public static YLib init(@NotNull Plugin plugin) throws YLibException {
        return init(plugin, null);
    }

    /**
     * 为指定插件初始化独立 YLib 上下文，并可选覆盖调度器实现（便于单元测试或模拟环境注入）。
     */
    @NotNull
    public static YLib init(@NotNull Plugin plugin, @Nullable UniversalScheduler schedulerOverride) throws YLibException {
        Objects.requireNonNull(plugin, "plugin must not be null");
        YLib existing = CONTEXTS.get(plugin);
        if (existing != null) {
            if (schedulerOverride != null) {
                existing.universalScheduler = schedulerOverride;
            }
            return existing;
        }
        YLib created = new YLib(plugin, schedulerOverride);
        YLib raced = CONTEXTS.putIfAbsent(plugin, created);
        if (raced != null) {
            if (schedulerOverride != null) {
                raced.universalScheduler = schedulerOverride;
            }
            return raced;
        }
        return created;
    }

    /**
     * 获取指定插件已初始化的 YLib 上下文；尚未初始化则抛出 {@link IllegalStateException}。
     */
    @NotNull
    public static YLib of(@NotNull Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin must not be null");
        YLib ctx = CONTEXTS.get(plugin);
        if (ctx == null) {
            throw new IllegalStateException("YLib has not been initialized for plugin: " + plugin.getName());
        }
        return ctx;
    }

    /**
     * 查找指定插件的 YLib 上下文；未初始化返回 {@code null}。
     */
    @Nullable
    public static YLib find(@Nullable Plugin plugin) {
        return plugin == null ? null : CONTEXTS.get(plugin);
    }

    /**
     * 获取当前所有已挂接的插件 YLib 上下文只读快照（供运维诊断命令使用）。
     */
    @NotNull
    public static Collection<YLib> contexts() {
        return Collections.unmodifiableList(new ArrayList<YLib>(CONTEXTS.values()));
    }

    /**
     * 获取当前运行中的 YLib 版本与 Git 提交溯源信息。
     */
    @NotNull
    public static YLibVersion getVersionInfo() {
        return YLibVersion.current();
    }

    /**
     * 获取全服共享的客户端画像与双端统一账号服务（{@link ClientProfileService}）。
     */
    @NotNull
    public static ClientProfileService getClientProfileService() {
        return ClientProfileService.get();
    }

    /**
     * 获取当前全服共享数据库连接池的运行态统计快照（供 {@code /ylib status} 与诊断使用）。
     */
    @NotNull
    public static DatabasePoolSnapshot getDatabasePoolSnapshot() {
        try {
            return ServiceLocator.locate(YLibServices.class, "CoreServices").getDatabasePoolSnapshot();
        } catch (Throwable ignored) {
            return DatabasePoolSnapshot.EMPTY;
        }
    }

    /**
     * 获取当前全服共享 Redis 跨服总线多路复用器的运行态快照（供 {@code /ylib status} 与诊断使用）。
     */
    @NotNull
    public static RedisBusSnapshot getRedisBusSnapshot() {
        try {
            return ServiceLocator.locate(YLibServices.class, "CoreServices").getRedisBusSnapshot();
        } catch (Throwable ignored) {
            return RedisBusSnapshot.EMPTY;
        }
    }

    /**
     * 调整全服共享 MySQL/MariaDB 连接池上限与空闲回收策略（由 {@code YLibPlugin} 在启动时应用）。
     */
    public static void configureDatabasePools(int maxPoolSizePerPool, int minIdlePerPool, long idleTimeoutMs) {
        try {
            ServiceLocator.locate(YLibServices.class, "CoreServices")
                    .configureDatabasePools(maxPoolSizePerPool, minIdlePerPool, idleTimeoutMs);
        } catch (Throwable ignored) {
        }
    }

    /**
     * 为指定插件创建适配当前服务端核心（Canvas / Folia / Paper / Spigot）的统一调度器，
     * 不会将该插件注册到业务插件上下文表 {@link #contexts()} 中。
     */
    @NotNull
    public static UniversalScheduler createScheduler(@NotNull Plugin plugin) throws YLibException {
        Objects.requireNonNull(plugin, "plugin must not be null");
        return resolveScheduler(plugin, ServerType.detectServerType());
    }

    /**
     * 释放指定插件的独立 YLib 上下文及其托管资源（模块、命令、BossBar、Dialog、重生监听、动态权限、
     * 菜单、聊天输入、跨服总线租约、数据库连接租约与剩余调度任务），绝不影响其他已挂载插件。
     */
    public static void shutdown(@Nullable Plugin plugin) {
        if (plugin == null) {
            return;
        }
        YLib ctx = CONTEXTS.remove(plugin);
        if (ctx != null) {
            ctx.closeInternal();
        } else {
            // 即便该插件未完整初始化 YLib，仍兜底清理其可能单独注册的菜单与聊天输入
            closeQuietly(() -> Menus.shutdown(plugin));
            closeQuietly(() -> ChatInput.shutdown(plugin));
        }
    }

    /**
     * 释放所有已挂载插件的 YLib 上下文以及全服共享基础设施（仅供 {@code YLibPlugin#onDisable} 或测试收尾调用）。
     */
    public static void shutdownAll() {
        List<Plugin> plugins = new ArrayList<Plugin>(CONTEXTS.keySet());
        YLibServices servicesRef = null;
        for (Plugin p : plugins) {
            YLib ctx = CONTEXTS.remove(p);
            if (ctx != null) {
                if (servicesRef == null) {
                    servicesRef = ctx.services;
                }
                ctx.closeInternal();
            }
        }
        closeQuietly(Menus::shutdownAll);
        closeQuietly(ChatInput::shutdownAll);
        if (servicesRef == null) {
            try {
                servicesRef = ServiceLocator.locate(YLibServices.class, "CoreServices");
            } catch (Throwable ignored) {
            }
        }
        if (servicesRef != null) {
            final YLibServices target = servicesRef;
            closeQuietly(target::shutdownSharedInfrastructure);
        }
    }

    private final Plugin plugin;
    private final PluginInfo pluginInfo;
    private final ServerType serverType;
    private final YLibServices services;
    private final Logger logger;
    private final ConfigurationManager configurationManager;
    private final CommandManager commandManager;

    private volatile UniversalScheduler universalScheduler;
    private volatile MessageService messageService;
    private volatile Database database;
    private volatile ModuleManager moduleManager;
    private volatile CrossServerBus crossServerBus;
    private volatile RespawnService respawnService;
    private volatile BossBarService bossBarService;
    private volatile DialogService dialogService;
    private volatile PermissionRegistry permissionRegistry;

    private final CopyOnWriteArrayList<Database> trackedDatabases = new CopyOnWriteArrayList<Database>();
    private final CopyOnWriteArrayList<CrossServerBus> trackedBuses = new CopyOnWriteArrayList<CrossServerBus>();

    private YLib(@NotNull Plugin plugin, @Nullable UniversalScheduler schedulerOverride) throws YLibException {
        this.plugin = plugin;
        this.pluginInfo = PluginInfo.fromPlugin(plugin);
        this.serverType = ServerType.detectServerType();
        this.universalScheduler = schedulerOverride;

        this.services = ServiceLocator.locate(YLibServices.class, "CoreServices");
        this.logger = services.createLogger(this.pluginInfo);
        this.configurationManager = services.createConfigurationManager(plugin, logger);
        this.commandManager = services.createCommandManager(plugin, logger, this::getScheduler);
    }

    private void closeInternal() {
        // 1. 先停用全部业务模块（允许模块在 onDisable 中完成最后的数据落库与清理）
        ModuleManager mm = this.moduleManager;
        if (mm != null) {
            closeQuietly(mm::disableAll);
        }
        // 2. 释放命令、UI、事件与动态权限
        closeQuietly(commandManager::unregisterAll);
        BossBarService bbs = this.bossBarService;
        if (bbs != null) {
            closeQuietly(bbs::shutdown);
        }
        DialogService ds = this.dialogService;
        if (ds != null) {
            closeQuietly(ds::shutdown);
        }
        RespawnService rs = this.respawnService;
        if (rs != null) {
            closeQuietly(rs::unregisterAll);
        }
        PermissionRegistry pr = this.permissionRegistry;
        if (pr != null) {
            closeQuietly(pr::unregisterAll);
        }
        closeQuietly(() -> Menus.shutdown(plugin));
        closeQuietly(() -> ChatInput.shutdown(plugin));

        // 3. 释放本插件持有的跨服总线与数据库租约（共享底层池/连接仅扣减引用计数，不影响其他插件）
        List<CrossServerBus> buses = new ArrayList<CrossServerBus>(trackedBuses);
        trackedBuses.clear();
        for (final CrossServerBus bus : buses) {
            closeQuietly(bus::close);
        }
        List<Database> dbs = new ArrayList<Database>(trackedDatabases);
        trackedDatabases.clear();
        for (final Database db : dbs) {
            closeQuietly(db::close);
        }

        // 4. 取消本插件名下残留调度任务
        UniversalScheduler sched = this.universalScheduler;
        if (sched != null) {
            closeQuietly(() -> sched.cancelAllTasks(plugin));
        }
    }

    private static void closeQuietly(@NotNull Runnable action) {
        try {
            action.run();
        } catch (Throwable ignored) {
        }
    }

    /** 显式替换本插件上下文的调度器（主要用于测试注入或自定义调度器封装）。 */
    public void setScheduler(@NotNull UniversalScheduler scheduler) {
        if (scheduler == null) {
            throw new IllegalArgumentException("scheduler must not be null");
        }
        this.universalScheduler = scheduler;
    }

    @NotNull
    public UniversalScheduler getScheduler() {
        UniversalScheduler current = universalScheduler;
        if (current != null) {
            return current;
        }
        synchronized (this) {
            if (universalScheduler != null) {
                return universalScheduler;
            }
            universalScheduler = resolveScheduler(plugin, serverType);
            return universalScheduler;
        }
    }

    @NotNull
    private static UniversalScheduler resolveScheduler(@NotNull Plugin plugin, @NotNull ServerType serverType) throws YLibException {
        ServerType effectiveType = serverType == ServerType.UNKNOWN ? ServerType.SPIGOT : serverType;
        String implSimpleName;
        switch (effectiveType) {
            case CANVAS:
                implSimpleName = "CanvasSchedulerProvider";
                break;
            case FOLIA:
                implSimpleName = "FoliaSchedulerProvider";
                break;
            case PAPER:
                implSimpleName = "PaperSchedulerProvider";
                break;
            case SPIGOT:
                implSimpleName = "SpigotSchedulerProvider";
                break;
            default:
                implSimpleName = null;
        }

        Throwable failure = null;

        // 1) 标准 ServiceLoader 查找
        try {
            ServiceLoader<UniversalSchedulerProvider> loader = ServiceLoader.load(
                    UniversalSchedulerProvider.class, UniversalSchedulerProvider.class.getClassLoader());
            Iterator<UniversalSchedulerProvider> it = loader.iterator();
            while (it.hasNext()) {
                try {
                    UniversalSchedulerProvider provider = it.next();
                    if (provider.getServerType() == effectiveType) {
                        return provider.create(plugin);
                    }
                } catch (ServiceConfigurationError error) {
                    if (failure == null) failure = error;
                }
            }
        } catch (Throwable throwable) {
            if (failure == null) failure = throwable;
        }

        // 2) 同包反射回退
        if (implSimpleName != null) {
            try {
                Package pkg = UniversalSchedulerProvider.class.getPackage();
                if (pkg != null) {
                    Class<?> impl = Class.forName(
                            pkg.getName() + "." + implSimpleName,
                            true,
                            UniversalSchedulerProvider.class.getClassLoader()
                    );
                    UniversalSchedulerProvider provider =
                            (UniversalSchedulerProvider) impl.getDeclaredConstructor().newInstance();
                    return provider.create(plugin);
                }
            } catch (Throwable throwable) {
                if (failure == null) failure = throwable;
            }
        }

        throw new YLibException("Scheduler implementation not found for server type: " + serverType
                + ". Please ensure the platform-specific module is included. Cause: " + failure, failure);
    }

    @NotNull
    public CommandManager getCommandManager() {
        return commandManager;
    }

    @NotNull
    public ConfigurationManager getConfigurationManager() {
        return configurationManager;
    }

    // ========= 多语言服务 =========

    @NotNull
    public MessageService createMessageService(@NotNull MessageSettings settings) {
        MessageService service = services.createMessageService(plugin, logger, settings);
        if (messageService == null) {
            messageService = service;
        }
        return service;
    }

    @NotNull
    public MessageService getMessageService() {
        MessageService service = messageService;
        if (service == null) {
            throw new IllegalStateException("MessageService has not been created yet. Call createMessageService(settings) first.");
        }
        return service;
    }

    // ========= 数据库服务 =========

    /**
     * 创建 SQLite / MySQL / MariaDB 数据库句柄（MySQL/MariaDB 自动复用全服共享连接池，本句柄保持独立表前缀与租约）。
     */
    @NotNull
    public Database createDatabase(@NotNull DatabaseConfig config) {
        Database db = services.createDatabase(plugin, config, logger);
        pruneClosedDatabases();
        trackedDatabases.add(db);
        Database current = this.database;
        if (current == null || !current.isOpen()) {
            this.database = db;
        }
        return db;
    }

    private void pruneClosedDatabases() {
        for (Database existing : trackedDatabases) {
            if (!existing.isOpen()) {
                trackedDatabases.remove(existing);
            }
        }
    }

    @NotNull
    public Database getDatabase() {
        Database db = database;
        if (db == null) {
            throw new IllegalStateException("Database has not been created yet. Call createDatabase(config) first.");
        }
        return db;
    }

    // ========= 模块容器 =========

    @NotNull
    public ModuleManager createModuleManager() {
        return createModuleManager(false);
    }

    @NotNull
    public ModuleManager createModuleManager(boolean defaultEnabled) {
        ModuleManager manager = services.createModuleManager(
                plugin, logger, commandManager, this::getScheduler, this::getRespawnService, this::getBossBarService, defaultEnabled);
        if (moduleManager == null) {
            moduleManager = manager;
        }
        return manager;
    }

    @NotNull
    public ModuleManager getModuleManager() {
        ModuleManager manager = moduleManager;
        if (manager == null) {
            synchronized (this) {
                manager = moduleManager;
                if (manager == null) {
                    manager = createModuleManager(false);
                }
            }
        }
        return manager;
    }

    // ========= 跨服消息总线 =========

    @NotNull
    public CrossServerBus createCrossServerBus(@NotNull CrossServerConfig config) {
        return createCrossServerBus(config, this.database);
    }

    @NotNull
    public CrossServerBus createCrossServerBus(@NotNull CrossServerConfig config, @Nullable Database databaseOverride) {
        CrossServerBus bus = services.createCrossServerBus(
                plugin, config, getScheduler(), databaseOverride, logger);
        pruneStoppedBuses();
        trackedBuses.add(bus);
        CrossServerBus current = this.crossServerBus;
        if (current == null || !current.isRunning()) {
            this.crossServerBus = bus;
        }
        return bus;
    }

    private void pruneStoppedBuses() {
        for (CrossServerBus existing : trackedBuses) {
            if (!existing.isRunning()) {
                trackedBuses.remove(existing);
            }
        }
    }

    @NotNull
    public CrossServerBus getCrossServerBus() {
        CrossServerBus bus = crossServerBus;
        if (bus == null) {
            throw new IllegalStateException("CrossServerBus has not been created yet. Call createCrossServerBus(config) first.");
        }
        return bus;
    }

    // ========= 跨平台重生事件桥接 =========

    @NotNull
    public RespawnService getRespawnService() {
        RespawnService service = respawnService;
        if (service == null) {
            synchronized (this) {
                service = respawnService;
                if (service == null) {
                    service = services.createRespawnService(plugin, serverType, this::getScheduler, logger);
                    respawnService = service;
                }
            }
        }
        return service;
    }

    // ========= 跨平台 BossBar 服务 =========

    @NotNull
    public BossBarService getBossBarService() {
        BossBarService service = bossBarService;
        if (service == null) {
            synchronized (this) {
                service = bossBarService;
                if (service == null) {
                    service = services.createBossBarService(plugin, this::getScheduler, logger);
                    bossBarService = service;
                }
            }
        }
        return service;
    }

    // ========= 跨平台原生 Dialog 弹窗服务 =========

    @NotNull
    public DialogService getDialogService() {
        DialogService service = dialogService;
        if (service == null) {
            synchronized (this) {
                service = dialogService;
                if (service == null) {
                    service = services.createDialogService(plugin, this::getScheduler, logger);
                    dialogService = service;
                }
            }
        }
        return service;
    }

    // ========= 动态权限注册器 =========

    @NotNull
    public PermissionRegistry getPermissionRegistry() {
        PermissionRegistry registry = permissionRegistry;
        if (registry == null) {
            synchronized (this) {
                registry = permissionRegistry;
                if (registry == null) {
                    registry = new PermissionRegistry(plugin, this::getScheduler);
                    permissionRegistry = registry;
                }
            }
        }
        return registry;
    }

    /** 获取当前探测到的服务端内核类型。 */
    @NotNull
    public ServerType getServerType() {
        return serverType;
    }

    // ========= 日志与插件信息 =========

    @NotNull
    public Logger getLogger() {
        return logger;
    }

    public boolean isLoggerDebug() {
        return pluginInfo.isLoggerDebug();
    }

    public void setLoggerDebug(boolean debug) {
        pluginInfo.setLoggerDebug(debug);
    }

    /** 绑定本 YLib 上下文的宿主插件实例。 */
    @NotNull
    public Plugin getPlugin() {
        return plugin;
    }

    @NotNull
    public PluginInfo getPluginInfo() {
        return pluginInfo;
    }

    @NotNull
    public String getPluginName() {
        return pluginInfo.getPluginName();
    }

    @NotNull
    public String getPluginPrefix() {
        return pluginInfo.getPluginPrefix();
    }

    @Nullable
    public String getPluginVersion() {
        return pluginInfo.getPluginVersion();
    }
}
