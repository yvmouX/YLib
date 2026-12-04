package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.logger.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * {@link CrossServerMode#NONE} 本地空实现。
 */
final class NoopCrossServerBus extends AbstractCrossServerBus {

    private final AtomicBoolean running = new AtomicBoolean(false);

    NoopCrossServerBus(@NotNull CrossServerConfig config, @Nullable Logger logger) {
        super(config, logger);
    }

    @Override
    @NotNull
    public String describe() {
        return "None(local-only, serverId=" + getServerId() + ")";
    }

    @Override
    public void start() {
        running.set(true);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void publish(@NotNull String channel, @NotNull String payload) {
        // 单服模式下静默忽略跨服发布
    }

    @Override
    public void close() {
        running.set(false);
    }
}
