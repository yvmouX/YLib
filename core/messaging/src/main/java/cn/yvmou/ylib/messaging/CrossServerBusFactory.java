package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;

/**
 * 根据 {@link CrossServerConfig#getMode()} 创建对应的 {@link CrossServerBus} 实现。
 */
public final class CrossServerBusFactory {

    private CrossServerBusFactory() {
    }

    @NotNull
    public static CrossServerBus create(
            @NotNull Plugin plugin,
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Database database,
            @Nullable Logger logger
    ) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(config, "config");
        Objects.requireNonNull(scheduler, "scheduler");

        switch (config.getMode()) {
            case REDIS:
                return new RedisCrossServerBus(
                        SharedRedisMultiplexer.global(),
                        plugin.getName(),
                        config,
                        scheduler,
                        logger
                );
            case MYSQL_POLL:
                if (database == null) {
                    throw new IllegalArgumentException("Database is required for MYSQL_POLL cross-server mode");
                }
                return new MysqlPollCrossServerBus(config, database, scheduler, logger);
            case PLUGIN_MESSAGE:
                return new PluginMessageCrossServerBus(plugin, config, scheduler, logger);
            case NONE:
            default:
                return new NoopCrossServerBus(config, logger);
        }
    }
}
