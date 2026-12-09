package cn.yvmou.ylib;

import cn.yvmou.ylib.bossbar.BossBarService;
import cn.yvmou.ylib.bossbar.BossBarServiceImpl;
import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.command.CommandManagerImpl;
import cn.yvmou.ylib.config.ConfigurationManager;
import cn.yvmou.ylib.config.ConfigurationManagerImpl;
import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.database.DatabaseConfig;
import cn.yvmou.ylib.database.DatabasePoolSnapshot;
import cn.yvmou.ylib.database.SharedDatabasePoolManager;
import cn.yvmou.ylib.dialog.DialogService;
import cn.yvmou.ylib.dialog.DialogServiceImpl;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.event.RespawnServiceImpl;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.logger.LoggerImpl;
import cn.yvmou.ylib.message.MessageService;
import cn.yvmou.ylib.message.MessageServiceImpl;
import cn.yvmou.ylib.message.MessageSettings;
import cn.yvmou.ylib.messaging.CrossServerBus;
import cn.yvmou.ylib.messaging.CrossServerBusFactory;
import cn.yvmou.ylib.messaging.CrossServerConfig;
import cn.yvmou.ylib.messaging.RedisBusSnapshot;
import cn.yvmou.ylib.messaging.SharedRedisMultiplexer;
import cn.yvmou.ylib.module.ModuleManager;
import cn.yvmou.ylib.module.ModuleManagerImpl;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Supplier;

/**
 * core 模块对 {@link YLibServices} 的默认实现，通过 ServiceLoader 注册。
 */
public class CoreServices implements YLibServices {

    @Override
    public Logger createLogger(@NotNull PluginInfo pluginInfo) {
        return new LoggerImpl(pluginInfo);
    }

    @Override
    public ConfigurationManager createConfigurationManager(@NotNull Plugin plugin, @NotNull Logger logger) {
        return new ConfigurationManagerImpl(plugin, logger);
    }

    @Override
    public CommandManager createCommandManager(
            @NotNull Plugin plugin,
            @NotNull Logger logger,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier
    ) {
        return new CommandManagerImpl(plugin, logger, schedulerSupplier);
    }

    @Override
    public MessageService createMessageService(@NotNull Plugin plugin, @NotNull Logger logger, @NotNull MessageSettings settings) {
        return new MessageServiceImpl(plugin, logger, settings);
    }

    @Override
    public Database createDatabase(@NotNull Plugin plugin, @NotNull DatabaseConfig config, @Nullable Logger logger) {
        return SharedDatabasePoolManager.global().createDatabase(plugin.getName(), config, logger);
    }

    @Override
    @NotNull
    public DatabasePoolSnapshot getDatabasePoolSnapshot() {
        return SharedDatabasePoolManager.global().snapshot();
    }

    @Override
    public void configureDatabasePools(int maxPoolSizePerPool, int minIdlePerPool, long idleTimeoutMs) {
        SharedDatabasePoolManager.global().configure(maxPoolSizePerPool, minIdlePerPool, idleTimeoutMs);
    }

    @Override
    @NotNull
    public RedisBusSnapshot getRedisBusSnapshot() {
        return SharedRedisMultiplexer.global().snapshot();
    }

    @Override
    public void shutdownSharedInfrastructure() {
        SharedRedisMultiplexer.global().shutdownAll();
        SharedDatabasePoolManager.global().shutdownAll();
    }

    @Override
    public ModuleManager createModuleManager(
            @NotNull Plugin plugin,
            @NotNull Logger logger,
            @NotNull CommandManager commandManager,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @NotNull Supplier<RespawnService> respawnServiceSupplier,
            @NotNull Supplier<BossBarService> bossBarServiceSupplier,
            boolean defaultEnabled
    ) {
        return new ModuleManagerImpl(
                plugin, logger, commandManager, schedulerSupplier, respawnServiceSupplier, bossBarServiceSupplier, defaultEnabled);
    }

    @Override
    public BossBarService createBossBarService(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        return new BossBarServiceImpl(plugin, schedulerSupplier, logger);
    }

    @Override
    public DialogService createDialogService(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        return new DialogServiceImpl(plugin, schedulerSupplier, logger);
    }

    @Override
    public RespawnService createRespawnService(
            @NotNull Plugin plugin,
            @NotNull ServerType serverType,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        return new RespawnServiceImpl(plugin, serverType, schedulerSupplier, logger);
    }

    @Override
    public CrossServerBus createCrossServerBus(
            @NotNull Plugin plugin,
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Database database,
            @Nullable Logger logger
    ) {
        return CrossServerBusFactory.create(plugin, config, scheduler, database, logger);
    }
}
