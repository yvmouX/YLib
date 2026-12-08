package cn.yvmou.ylib;

import cn.yvmou.ylib.bossbar.BossBarService;
import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.config.ConfigurationManager;
import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.database.DatabaseConfig;
import cn.yvmou.ylib.dialog.DialogService;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.message.MessageService;
import cn.yvmou.ylib.message.MessageSettings;
import cn.yvmou.ylib.messaging.CrossServerBus;
import cn.yvmou.ylib.messaging.CrossServerConfig;
import cn.yvmou.ylib.module.ModuleManager;
import cn.yvmou.ylib.permission.PermissionRegistry;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalSchedulerProvider;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.java.JavaPlugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Iterator;
import java.util.ServiceConfigurationError;
import java.util.ServiceLoader;

public class YLib {
    private static YLib instance;

    @NotNull
    public static YLib getYLib() {
        if (instance == null) {
            throw new IllegalStateException("YLib has not been initialized yet");
        }
        return instance;
    }

    /**
     * 已初始化的 YLib；没有则返回 {@code null}。
     * <p>
     * 给库内部的尽力而为能力用（例如聊天取值的超时兜底）：拿不到只说明「没有服务端」，
     * 不该像 {@link #getYLib()} 那样抛出去打断调用方。
     */
    @Nullable
    public static YLib instance() {
        return instance;
    }

    /**
     * @deprecated 命名不统一，请使用 {@link #getYLib()}
     */
    @Deprecated
    @NotNull
    public static YLib getyLib() {
        return getYLib();
    }

    @NotNull
    public static YLib init(@NotNull JavaPlugin plugin) throws YLibException {
        return init(plugin, null);
    }

    /**
     * 初始化 YLib，并可选覆盖调度器实现（便于单元测试或 MockBukkit / Folia 模拟环境注入）。
     */
    @NotNull
    public static YLib init(@NotNull JavaPlugin plugin, @Nullable UniversalScheduler schedulerOverride) throws YLibException {
        if (instance == null) {
            instance = new YLib(plugin, schedulerOverride);
            return instance;
        }
        // YLib 是单例且服务都绑定在首个初始化它的插件上，
        // 其他插件重复初始化会导致命令/配置挂到错误的插件上，直接报错而不是静默复用
        if (!instance.plugin.equals(plugin)) {
            throw new YLibException("YLib has already been initialized by another plugin: "
                    + instance.plugin.getName());
        }
        if (schedulerOverride != null) {
            instance.universalScheduler = schedulerOverride;
        }
        return instance;
    }

    /**
     * 释放 YLib 静态单例引用。
     * 建议在插件 {@code onDisable} 清理收尾或单元测试 {@code @AfterEach} 隔离环境时调用。
     */
    public static void shutdown() {
        YLib current = instance;
        instance = null;
        if (current != null && current.bossBarService != null) {
            try {
                current.bossBarService.shutdown();
            } catch (Throwable ignored) {
            }
        }
        if (current != null && current.dialogService != null) {
            try {
                current.dialogService.shutdown();
            } catch (Throwable ignored) {
            }
        }
        if (current != null && current.respawnService != null) {
            try {
                current.respawnService.unregisterAll();
            } catch (Throwable ignored) {
            }
        }
        if (current != null && current.permissionRegistry != null) {
            try {
                current.permissionRegistry.unregisterAll();
            } catch (Throwable ignored) {
            }
        }
    }

    // Plugin instance
    private final Plugin plugin;
    private final ServerType serverType;
    // Server instance
    private UniversalScheduler universalScheduler;
    private CommandManager commandManager;
    private ConfigurationManager configurationManager;
    private Logger logger;
    private volatile MessageService messageService;
    private volatile Database database;
    private volatile ModuleManager moduleManager;
    private volatile CrossServerBus crossServerBus;
    private volatile RespawnService respawnService;
    private volatile BossBarService bossBarService;
    private volatile DialogService dialogService;
    private volatile PermissionRegistry permissionRegistry;
    private YLibServices services;

    private YLib(@NotNull JavaPlugin plugin, @Nullable UniversalScheduler schedulerOverride) throws YLibException {
        this.plugin = plugin;
        this.serverType = ServerType.detectServerType();
        this.universalScheduler = schedulerOverride;

        initializePluginInfo();
        initializeServices();
    }

    /** 显式替换调度器（主要用于测试注入或自定义调度器封装）。 */
    public void setScheduler(@NotNull UniversalScheduler scheduler) {
        if (scheduler == null) {
            throw new IllegalArgumentException("scheduler must not be null");
        }
        this.universalScheduler = scheduler;
    }

    @NotNull
    public UniversalScheduler getScheduler() {
        if (universalScheduler == null) {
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
                ServiceLoader<UniversalSchedulerProvider> loader = ServiceLoader.load(UniversalSchedulerProvider.class);
                Iterator<UniversalSchedulerProvider> it = loader.iterator();
                while (it.hasNext()) {
                    try {
                        UniversalSchedulerProvider provider = it.next();
                        if (provider.getServerType() == effectiveType) {
                            universalScheduler = provider.create(plugin);
                            break;
                        }
                    } catch (ServiceConfigurationError error) {
                        if (failure == null) failure = error;
                    }
                }
            } catch (Throwable throwable) {
                if (failure == null) failure = throwable;
            }

            // 2) 重定位安全回退：接口所在包 + 实现类简单名，
            //    使用加载接口的类加载器（插件自己的），不依赖线程上下文类加载器
            if (universalScheduler == null && implSimpleName != null) {
                try {
                    Package pkg = UniversalSchedulerProvider.class.getPackage();
                    if (pkg != null) {
                        Class<?> impl = Class.forName(pkg.getName() + "." + implSimpleName, true, UniversalSchedulerProvider.class.getClassLoader());
                        UniversalSchedulerProvider provider = (UniversalSchedulerProvider) impl.getDeclaredConstructor().newInstance();
                        universalScheduler = provider.create(plugin);
                    }
                } catch (Throwable throwable) {
                    if (failure == null) failure = throwable;
                }
            }

            if (universalScheduler == null) {
                throw new YLibException("Scheduler implementation not found for server type: " + serverType
                        + ". Please ensure the platform-specific module is included. Cause: " + failure, failure);
            }
        }
        return universalScheduler;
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

    /**
     * 创建多语言消息服务。
     * <p>
     * 通常一个插件只需创建一次；首个创建的实例会被缓存并可通过 {@link #getMessageService()} 获取。
     * </p>
     *
     * @param settings 消息服务配置
     * @return 新的 MessageService 实例
     */
    @NotNull
    public MessageService createMessageService(@NotNull MessageSettings settings) {
        MessageService service = services.createMessageService(plugin, logger, settings);
        if (messageService == null) {
            messageService = service;
        }
        return service;
    }

    /**
     * 获取首个通过 {@link #createMessageService(MessageSettings)} 创建的消息服务实例。
     *
     * @throws IllegalStateException 尚未创建过消息服务
     */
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
     * 创建 SQLite / MySQL 数据库实例；首个创建的实例会被缓存并可通过 {@link #getDatabase()} 获取。
     */
    @NotNull
    public Database createDatabase(@NotNull DatabaseConfig config) {
        Database db = services.createDatabase(config, logger);
        if (database == null) {
            database = db;
        }
        return db;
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

    /**
     * 创建默认全关闭（{@code defaultEnabled = false}）的轻量模块管理器；首个创建的实例会被缓存。
     */
    @NotNull
    public ModuleManager createModuleManager() {
        return createModuleManager(false);
    }

    /**
     * 创建轻量模块管理器；首个创建的实例会被缓存并可通过 {@link #getModuleManager()} 获取。
     *
     * @param defaultEnabled 未在配置中显式指定开关时的默认启用策略（推荐 {@code false}）
     */
    @NotNull
    public ModuleManager createModuleManager(boolean defaultEnabled) {
        ModuleManager manager = services.createModuleManager(
                plugin, logger, commandManager, this::getScheduler, this::getRespawnService, this::getBossBarService, defaultEnabled);
        if (moduleManager == null) {
            moduleManager = manager;
        }
        return manager;
    }

    /**
     * 获取首个通过 {@link #createModuleManager()} 创建的模块管理器；若尚未创建则按默认全关闭自动初始化一个。
     */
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

    /**
     * 创建跨服消息总线（{@code MYSQL_POLL} 模式下自动复用已创建的 {@link #getDatabase()}）；
     * 首个创建的实例会被缓存并可通过 {@link #getCrossServerBus()} 获取。
     */
    @NotNull
    public CrossServerBus createCrossServerBus(@NotNull CrossServerConfig config) {
        return createCrossServerBus(config, this.database);
    }

    /**
     * 创建跨服消息总线，并显式指定 {@code MYSQL_POLL} 模式使用的数据库实例。
     */
    @NotNull
    public CrossServerBus createCrossServerBus(@NotNull CrossServerConfig config, @Nullable Database databaseOverride) {
        CrossServerBus bus = services.createCrossServerBus(
                plugin, config, getScheduler(), databaseOverride, logger);
        if (crossServerBus == null) {
            crossServerBus = bus;
        }
        return bus;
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

    /**
     * 获取跨平台重生事件桥接服务（Canvas / Folia / Paper / Spigot），按需懒初始化并缓存。
     */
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

    /**
     * 获取跨平台按玩家 + 键名管理的 BossBar 服务（Canvas / Folia / Paper / Spigot），按需懒初始化并缓存。
     */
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

    /**
     * 获取跨平台原生 Dialog 弹窗服务（Paper / Folia / Canvas 1.21.6+ 原生实现，
     * Spigot / 旧版服务端 / 基岩版玩家自动安全降级并支持回退），按需懒初始化并缓存。
     */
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

    /**
     * 获取配置驱动的动态权限注册器（支持通配父权限同步与 Folia/Canvas 线程安全重算），按需懒初始化并缓存。
     */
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

    // ========= 日志服务 ==========
    public Logger getLogger() {
        return logger;
    }

    // ========= 插件信息 ==========
    /** 初始化 YLib 的那个插件（服务、命令、任务都挂在它名下）。 */
    @NotNull
    public Plugin getPlugin() {
        return plugin;
    }

    public String getPluginName() {
        return PluginInfo.getPluginName();
    }

    public String getPluginPrefix() {
        return PluginInfo.getPluginPrefix();
    }

    public String getPluginVersion() {
        return PluginInfo.getPluginVersion();
    }

    private void initializePluginInfo() throws YLibException {
        // Plugin Info
        try {
            PluginInfo.setPluginName(plugin.getDescription().getName());
            String prefix = plugin.getDescription().getPrefix();
            if (prefix == null || prefix.isEmpty()) {
                prefix = plugin.getName();
            }
            PluginInfo.setPluginPrefix("§8[§b§l" + prefix + "§8]§r ");
            PluginInfo.setPluginVersion(plugin.getDescription().getVersion());
            PluginInfo.setLoggerPrefix(plugin.getDescription().getName());
        } catch (Exception e) {
            throw new YLibException("Failed to retrieve plugin information.", e);
        }
    }

    private void initializeServices() throws YLibException {
        YLibServices services = ServiceLocator.locate(YLibServices.class, "CoreServices");
        this.services = services;

        this.logger = services.createLogger();
        this.configurationManager = services.createConfigurationManager(plugin, logger);
        this.commandManager = services.createCommandManager(plugin, logger);
    }

}
