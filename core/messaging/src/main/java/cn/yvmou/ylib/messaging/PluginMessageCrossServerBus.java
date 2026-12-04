package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.Messenger;
import org.bukkit.plugin.messaging.PluginMessageListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.ByteArrayInputStream;
import java.io.DataInputStream;
import java.io.IOException;
import java.util.Collection;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 Velocity / BungeeCord {@code BungeeCord} Forward 通道的跨服转发总线。
 * <p>
 * 无需外部 Redis 或数据库，通过任意在线玩家载体向代理发送 {@code Forward/ALL} 数据包。
 * 在 Folia / Canvas 区域多线程下通过目标玩家的实体调度器安全发包。
 * </p>
 */
final class PluginMessageCrossServerBus extends AbstractCrossServerBus implements PluginMessageListener {

    private final Plugin plugin;
    private final UniversalScheduler scheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);

    PluginMessageCrossServerBus(
            @NotNull Plugin plugin,
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Logger logger
    ) {
        super(config, logger);
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @Override
    @NotNull
    public String describe() {
        return "PluginMessage(channel=" + ProxyBridge.BUNGEECORD_CHANNEL
                + ", prefix=" + config.getChannelPrefix() + ")";
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        ProxyBridge.registerChannel(plugin);
        Messenger messenger = plugin.getServer().getMessenger();
        messenger.registerIncomingPluginChannel(plugin, ProxyBridge.BUNGEECORD_CHANNEL, this);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void publish(@NotNull String channel, @NotNull String payload) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(payload, "payload");
        if (!running.get()) {
            return;
        }
        Collection<? extends Player> online = plugin.getServer().getOnlinePlayers();
        if (online == null || online.isEmpty()) {
            return;
        }
        final Player carrier = online.iterator().next();
        final String subChannel = fullChannel(channel);
        final byte[] wireBytes = WireCodec.encodeBytes(getServerId(), System.currentTimeMillis(), payload);
        if (wireBytes.length > ProxyBridge.MAX_FORWARD_PAYLOAD_BYTES) {
            logWarn("PluginMessage payload too large (" + wireBytes.length + " bytes > "
                    + ProxyBridge.MAX_FORWARD_PAYLOAD_BYTES + ") on channel '" + channel + "'");
            return;
        }
        scheduler.runTask(plugin, carrier, new Runnable() {
            @Override
            public void run() {
                if (running.get() && carrier.isOnline()) {
                    ProxyBridge.sendForward(plugin, carrier, "ALL", subChannel, wireBytes);
                }
            }
        });
    }

    @Override
    public void onPluginMessageReceived(@NotNull String channel, @NotNull Player player, @NotNull byte[] message) {
        if (!running.get() || !ProxyBridge.BUNGEECORD_CHANNEL.equals(channel) || message.length == 0) {
            return;
        }
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(message))) {
            String subChannel = in.readUTF();
            final String logicalChannel = stripPrefix(subChannel);
            if (logicalChannel == null || logicalChannel.isEmpty()) {
                return;
            }
            int len = in.readUnsignedShort();
            if (len == 0 || len > message.length) {
                return;
            }
            byte[] data = new byte[len];
            in.readFully(data);
            final WireCodec.Decoded decoded = WireCodec.decodeBytes(data);
            if (decoded == null || getServerId().equals(decoded.sourceServer)) {
                return;
            }
            final BusMessage busMessage = new BusMessage(
                    logicalChannel, decoded.sourceServer, decoded.payload, decoded.timestamp);
            scheduler.runAsync(new Runnable() {
                @Override
                public void run() {
                    dispatch(busMessage);
                }
            });
        } catch (IOException ignored) {
            // 非本总线格式的其他 BungeeCord 插件消息静默跳过
        }
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        Messenger messenger = plugin.getServer().getMessenger();
        messenger.unregisterIncomingPluginChannel(plugin, ProxyBridge.BUNGEECORD_CHANNEL, this);
    }
}
