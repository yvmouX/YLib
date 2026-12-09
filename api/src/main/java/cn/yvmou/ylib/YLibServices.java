package cn.yvmou.ylib;

import cn.yvmou.ylib.bossbar.BossBarService;
import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.config.ConfigurationManager;
import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.database.DatabaseConfig;
import cn.yvmou.ylib.database.DatabasePoolSnapshot;
import cn.yvmou.ylib.dialog.DialogService;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.message.MessageService;
import cn.yvmou.ylib.message.MessageSettings;
import cn.yvmou.ylib.messaging.CrossServerBus;
import cn.yvmou.ylib.messaging.CrossServerConfig;
import cn.yvmou.ylib.messaging.RedisBusSnapshot;
import cn.yvmou.ylib.module.ModuleManager;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * YLib 核心服务的工厂接口。
 * <p>
 * core 模块通过 {@code META-INF/services/cn.yvmou.ylib.YLibServices} 注册实现，
 * YLib 使用 {@link ServiceLocator} 发现它。
 * </p>
 */
public interface YLibServices {

    Logger createLogger(@NotNull PluginInfo pluginInfo);

    ConfigurationManager createConfigurationManager(@NotNull Plugin plugin, @NotNull Logger logger);

    CommandManager createCommandManager(
            @NotNull Plugin plugin,
            @NotNull Logger logger,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier
    );

    /**
     * 创建多语言消息服务。
     */
    default MessageService createMessageService(@NotNull Plugin plugin, @NotNull Logger logger, @NotNull MessageSettings settings) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createMessageService");
    }

    /**
     * 创建绑定到指定插件租约的 SQLite / MySQL / MariaDB 数据库句柄（共享底层 MySQL 连接池，各插件独立表前缀与生命周期）。
     */
    default Database createDatabase(@NotNull Plugin plugin, @NotNull DatabaseConfig config, @Nullable Logger logger) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createDatabase");
    }

    /**
     * 创建轻量模块容器（支持默认全关闭、按 ID 启停与资源自动回收）。
     */
    default ModuleManager createModuleManager(
            @NotNull Plugin plugin,
            @NotNull Logger logger,
            @NotNull CommandManager commandManager,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @NotNull Supplier<RespawnService> respawnServiceSupplier,
            @NotNull Supplier<BossBarService> bossBarServiceSupplier,
            boolean defaultEnabled
    ) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createModuleManager");
    }

    /**
     * 创建跨平台 BossBar 服务（Canvas / Folia / Paper 原生 Adventure，Spigot 自动降级 Bukkit BossBar）。
     */
    default BossBarService createBossBarService(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createBossBarService");
    }

    /**
     * 创建跨平台原生 Dialog 弹窗服务（Paper / Folia / Canvas 1.21.6+ 原生实现，其余环境安全降级）。
     */
    default DialogService createDialogService(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createDialogService");
    }

    /**
     * 创建跨平台重生事件桥接服务（Canvas / Folia / Paper / Spigot）。
     */
    default RespawnService createRespawnService(
            @NotNull Plugin plugin,
            @NotNull ServerType serverType,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createRespawnService");
    }

    /**
     * 创建跨服消息总线实例（Redis 模式复用全服共享多路复用连接；需调用方 {@link CrossServerBus#start()} 与 {@link CrossServerBus#close()}）。
     */
    default CrossServerBus createCrossServerBus(
            @NotNull Plugin plugin,
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Database database,
            @Nullable Logger logger
    ) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createCrossServerBus");
    }

    /**
     * 获取当前全服共享数据库连接池的运行态快照。
     */
    @NotNull
    default DatabasePoolSnapshot getDatabasePoolSnapshot() {
        return DatabasePoolSnapshot.EMPTY;
    }

    /**
     * 配置全服共享 MySQL/MariaDB 连接池策略（由 {@code YLibPlugin} 读取 {@code config.yml} 调用）。
     */
    default void configureDatabasePools(int maxPoolSizePerPool, int minIdlePerPool, long idleTimeoutMs) {
    }

    /**
     * 获取当前全服共享 Redis 跨服总线多路复用器的运行态快照。
     */
    @NotNull
    default RedisBusSnapshot getRedisBusSnapshot() {
        return RedisBusSnapshot.EMPTY;
    }

    /**
     * 释放全服共享基础设施（共享 MySQL 连接池与 Redis 多路复用器），仅供 {@code YLibPlugin#onDisable} 或测试收尾调用。
     */
    default void shutdownSharedInfrastructure() {
    }
}
