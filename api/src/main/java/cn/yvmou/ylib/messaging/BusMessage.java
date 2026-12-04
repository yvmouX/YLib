package cn.yvmou.ylib.messaging;

import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * 跨服总线投递的不可变消息信封。
 */
public final class BusMessage {

    private final String channel;
    private final String sourceServer;
    private final String payload;
    private final long timestamp;

    public BusMessage(
            @NotNull String channel,
            @NotNull String sourceServer,
            @NotNull String payload,
            long timestamp
    ) {
        this.channel = Objects.requireNonNull(channel, "channel");
        this.sourceServer = Objects.requireNonNull(sourceServer, "sourceServer");
        this.payload = Objects.requireNonNull(payload, "payload");
        this.timestamp = timestamp;
    }

    /** 逻辑频道名（已去除 {@link CrossServerConfig#getChannelPrefix()} 前缀）。 */
    @NotNull
    public String getChannel() {
        return channel;
    }

    /** 发送方服务器 ID。 */
    @NotNull
    public String getSourceServer() {
        return sourceServer;
    }

    /** 原始负载文本（通常为 JSON）。 */
    @NotNull
    public String getPayload() {
        return payload;
    }

    /** 发送方生成消息时的 Unix 毫秒时间戳。 */
    public long getTimestamp() {
        return timestamp;
    }

    @Override
    public String toString() {
        return "BusMessage{channel='" + channel + "', sourceServer='" + sourceServer
                + "', timestamp=" + timestamp + ", payloadLength=" + payload.length() + '}';
    }
}
