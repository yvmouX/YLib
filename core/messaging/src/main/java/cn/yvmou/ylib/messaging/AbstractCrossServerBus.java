package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.logger.Logger;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Objects;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;

/**
 * {@link CrossServerBus} 共享基类：统一管理频道订阅、全局订阅、本服回环过滤与异常隔离派发。
 */
abstract class AbstractCrossServerBus implements CrossServerBus {

    protected final CrossServerConfig config;
    @Nullable
    protected final Logger logger;

    private final ConcurrentHashMap<String, CopyOnWriteArrayList<Consumer<BusMessage>>> channelListeners =
            new ConcurrentHashMap<String, CopyOnWriteArrayList<Consumer<BusMessage>>>();
    private final CopyOnWriteArrayList<Consumer<BusMessage>> wildcardListeners =
            new CopyOnWriteArrayList<Consumer<BusMessage>>();

    protected AbstractCrossServerBus(@NotNull CrossServerConfig config, @Nullable Logger logger) {
        this.config = Objects.requireNonNull(config, "config");
        this.logger = logger;
    }

    @Override
    @NotNull
    public CrossServerMode getMode() {
        return config.getMode();
    }

    @Override
    @NotNull
    public String getServerId() {
        return config.getServerId();
    }

    @Override
    @NotNull
    public BusSubscription subscribe(@NotNull String channel, @NotNull final Consumer<BusMessage> listener) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(listener, "listener");
        final String normalized = channel.trim();
        if (normalized.isEmpty()) {
            throw new IllegalArgumentException("Channel must not be blank");
        }
        final CopyOnWriteArrayList<Consumer<BusMessage>> list = channelListeners.computeIfAbsent(
                normalized,
                k -> new CopyOnWriteArrayList<Consumer<BusMessage>>()
        );
        list.add(listener);
        return new SubscriptionHandle(normalized, new Runnable() {
            @Override
            public void run() {
                list.remove(listener);
                if (list.isEmpty()) {
                    channelListeners.remove(normalized, list);
                }
            }
        });
    }

    @Override
    @NotNull
    public BusSubscription subscribeAll(@NotNull final Consumer<BusMessage> listener) {
        Objects.requireNonNull(listener, "listener");
        wildcardListeners.add(listener);
        return new SubscriptionHandle("*", new Runnable() {
            @Override
            public void run() {
                wildcardListeners.remove(listener);
            }
        });
    }

    /**
     * 过滤本服回环消息后，将消息安全派发给对应频道监听器及全局监听器。
     */
    protected final void dispatch(@NotNull BusMessage message) {
        if (config.getServerId().equals(message.getSourceServer())) {
            return;
        }
        List<Consumer<BusMessage>> listeners = channelListeners.get(message.getChannel());
        if (listeners != null) {
            for (Consumer<BusMessage> listener : listeners) {
                invokeListener(listener, message);
            }
        }
        for (Consumer<BusMessage> listener : wildcardListeners) {
            invokeListener(listener, message);
        }
    }

    /** 将带前缀的传输层频道名剥离为逻辑频道名；不匹配前缀时返回 {@code null}。 */
    @Nullable
    protected final String stripPrefix(@Nullable String fullChannel) {
        if (fullChannel == null) {
            return null;
        }
        String prefix = config.getChannelPrefix();
        if (prefix.isEmpty()) {
            return fullChannel;
        }
        if (!fullChannel.startsWith(prefix)) {
            return null;
        }
        return fullChannel.substring(prefix.length());
    }

    @NotNull
    protected final String fullChannel(@NotNull String logicalChannel) {
        return config.getChannelPrefix() + logicalChannel.trim();
    }

    protected final void logWarn(@NotNull String message) {
        if (logger != null) {
            logger.warn(message);
        }
    }

    protected final void logInfo(@NotNull String message) {
        if (logger != null) {
            logger.info(message);
        }
    }

    private void invokeListener(@NotNull Consumer<BusMessage> listener, @NotNull BusMessage message) {
        try {
            listener.accept(message);
        } catch (Throwable ex) {
            if (logger != null) {
                logger.error(ex, "CrossServerBus listener failed on channel '{}': {}",
                        message.getChannel(), ex.getMessage());
            }
        }
    }

    private static final class SubscriptionHandle implements BusSubscription {
        private final String channel;
        private final Runnable onUnsubscribe;
        private final AtomicBoolean active = new AtomicBoolean(true);

        SubscriptionHandle(String channel, Runnable onUnsubscribe) {
            this.channel = channel;
            this.onUnsubscribe = onUnsubscribe;
        }

        @Override
        @NotNull
        public String getChannel() {
            return channel;
        }

        @Override
        public boolean isActive() {
            return active.get();
        }

        @Override
        public void unsubscribe() {
            if (active.compareAndSet(true, false)) {
                onUnsubscribe.run();
            }
        }
    }
}
