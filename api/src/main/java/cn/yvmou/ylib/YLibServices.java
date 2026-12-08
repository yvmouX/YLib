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
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * YLib 核心服务的工厂接口。
 * <p>
 * core 模块通过 {@code META-INF/services/cn.yvmou.ylib.YLibServices} 注册实现，
 * YLib 使用 {@link java.util.ServiceLoader} 发现它。相比 Class.forName 字符串常量，
 * ServiceLoader 在 Shadow 重定位（relocate）后依然可用。
 */
public interface YLibServices {

    Logger createLogger();

    ConfigurationManager createConfigurationManager(Plugin plugin, Logger logger);

    CommandManager createCommandManager(Plugin plugin, Logger logger);

    /**
     * 创建多语言消息服务。
     */
    default MessageService createMessageService(@NotNull Plugin plugin, @NotNull Logger logger, @NotNull MessageSettings settings) {
        throw new UnsupportedOperationException("This YLibServices provider does not implement createMessageService");
    }

    /**
     * 创建 SQLite / MySQL 数据库实例（需调用方自行 {@link Database#open()} 与 {@link Database#close()}）。
     */
    default Database createDatabase(@NotNull DatabaseConfig config, @Nullable Logger logger) {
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
     * 创建跨服消息总线实例（需调用方自行 {@link CrossServerBus#start()} 与 {@link CrossServerBus#close()}）。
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
}
