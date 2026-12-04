package cn.yvmou.ylib.messaging;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Locale;

/**
 * 跨服消息总线传输模式。
 */
public enum CrossServerMode {
    /** 单服模式（本地空实现，不产生网络或数据库开销）。 */
    NONE,
    /** 纯 Java Socket RESP2 Redis Pub/Sub（零外部重型依赖，毫秒级推送）。 */
    REDIS,
    /** 基于 YLib {@link cn.yvmou.ylib.database.Database} 的跨服事件轮询表（无需 Redis）。 */
    MYSQL_POLL,
    /** 基于 Velocity / BungeeCord {@code BungeeCord} Forward 插件消息通道的跨服转发。 */
    PLUGIN_MESSAGE;

    /**
     * 解析配置字符串为 {@link CrossServerMode}；未知或空白值返回 {@code fallback}。
     */
    @NotNull
    public static CrossServerMode parse(@Nullable String raw, @NotNull CrossServerMode fallback) {
        if (raw == null) {
            return fallback;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if (normalized.isEmpty()) {
            return fallback;
        }
        if ("none".equals(normalized) || "off".equals(normalized) || "disabled".equals(normalized) || "local".equals(normalized)) {
            return NONE;
        }
        if ("redis".equals(normalized) || "redis_pubsub".equals(normalized)) {
            return REDIS;
        }
        if ("mysql_poll".equals(normalized) || "mysql".equals(normalized) || "database".equals(normalized) || "sql".equals(normalized)) {
            return MYSQL_POLL;
        }
        if ("plugin_message".equals(normalized) || "pluginmessage".equals(normalized)
                || "bungee".equals(normalized) || "bungeecord".equals(normalized) || "velocity".equals(normalized)) {
            return PLUGIN_MESSAGE;
        }
        return fallback;
    }
}
