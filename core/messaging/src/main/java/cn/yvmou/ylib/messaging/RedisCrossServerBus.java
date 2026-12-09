package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * 基于 {@link SharedRedisMultiplexer} 的按插件隔离 Redis Pub/Sub 跨服总线句柄。
 * <p>
 * 同一 Redis 端点下的多个插件共享底层发布连接与订阅长连接；单插件 {@link #close()} 仅摘除自身订阅与回调，
 * 不中断其他在线插件的跨服通信。
 * </p>
 */
final class RedisCrossServerBus extends AbstractCrossServerBus {

    private final SharedRedisMultiplexer multiplexer;
    private final String ownerPluginName;
    private final UniversalScheduler scheduler;
    private final AtomicBoolean running = new AtomicBoolean(false);
    private volatile SharedRedisMultiplexer.BusRegistration registration;

    RedisCrossServerBus(
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Logger logger
    ) {
        this(SharedRedisMultiplexer.global(), "YLib", config, scheduler, logger);
    }

    RedisCrossServerBus(
            @NotNull SharedRedisMultiplexer multiplexer,
            @NotNull String ownerPluginName,
            @NotNull CrossServerConfig config,
            @NotNull UniversalScheduler scheduler,
            @Nullable Logger logger
    ) {
        super(config, logger);
        this.multiplexer = Objects.requireNonNull(multiplexer, "multiplexer");
        this.ownerPluginName = (ownerPluginName == null || ownerPluginName.trim().isEmpty())
                ? "Unknown" : ownerPluginName.trim();
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
    }

    @Override
    @NotNull
    public String describe() {
        return "Redis-PubSub(" + config.getRedisHost() + ":" + config.getRedisPort()
                + "/db" + config.getRedisDatabase() + ", prefix=" + config.getChannelPrefix() + ", shared)";
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        this.registration = multiplexer.attach(ownerPluginName, config, scheduler, logger, this::dispatch);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void publish(@NotNull final String channel, @NotNull final String payload) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(payload, "payload");
        final SharedRedisMultiplexer.BusRegistration reg = this.registration;
        if (!running.get() || reg == null) {
            return;
        }
        final String full = fullChannel(channel);
        final String wire = WireCodec.encode(getServerId(), System.currentTimeMillis(), payload);
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                if (running.get()) {
                    reg.publishSync(full, wire);
                }
            }
        });
    }

    @Override
    public void close() {
        if (!running.compareAndSet(true, false)) {
            return;
        }
        SharedRedisMultiplexer.BusRegistration reg = this.registration;
        this.registration = null;
        if (reg != null) {
            multiplexer.detach(reg);
        }
    }

    static void writeCommand(@NotNull OutputStream out, @NotNull String... args) throws IOException {
        SharedRedisMultiplexer.writeCommand(out, args);
    }

    @Nullable
    static Object readResp(@NotNull InputStream in, boolean allowEof) throws IOException {
        return SharedRedisMultiplexer.readResp(in, allowEof);
    }
}
