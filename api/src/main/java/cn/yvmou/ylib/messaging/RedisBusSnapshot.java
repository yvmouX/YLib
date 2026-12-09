package cn.yvmou.ylib.messaging;

import org.jetbrains.annotations.NotNull;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 共享 Redis 跨服总线多路复用器的只读运行态快照（供 {@code /ylib status} 与运维监控使用，不含密码）。
 */
public final class RedisBusSnapshot {

    public static final RedisBusSnapshot EMPTY = new RedisBusSnapshot(Collections.<EndpointStats>emptyList());

    private final List<EndpointStats> endpoints;

    public RedisBusSnapshot(@NotNull List<EndpointStats> endpoints) {
        this.endpoints = Collections.unmodifiableList(new ArrayList<EndpointStats>(endpoints));
    }

    @NotNull
    public List<EndpointStats> endpoints() {
        return endpoints;
    }

    public int endpointCount() {
        return endpoints.size();
    }

    public int totalActiveConnections() {
        int sum = 0;
        for (EndpointStats ep : endpoints) {
            sum += ep.activeConnections();
        }
        return sum;
    }

    public int totalBuses() {
        int sum = 0;
        for (EndpointStats ep : endpoints) {
            sum += ep.busCount();
        }
        return sum;
    }

    public int totalSubscribedPatterns() {
        int sum = 0;
        for (EndpointStats ep : endpoints) {
            sum += ep.subscribedPatterns().size();
        }
        return sum;
    }

    public static final class EndpointStats {
        private final String endpoint;
        private final boolean subscribeConnected;
        private final boolean publishConnected;
        private final List<String> subscribedPatterns;
        private final List<String> attachedPlugins;
        private final int busCount;
        private final long publishedCount;
        private final long receivedCount;

        public EndpointStats(
                @NotNull String endpoint,
                boolean subscribeConnected,
                boolean publishConnected,
                @NotNull List<String> subscribedPatterns,
                @NotNull List<String> attachedPlugins,
                int busCount,
                long publishedCount,
                long receivedCount
        ) {
            this.endpoint = endpoint;
            this.subscribeConnected = subscribeConnected;
            this.publishConnected = publishConnected;
            this.subscribedPatterns = Collections.unmodifiableList(new ArrayList<String>(subscribedPatterns));
            this.attachedPlugins = Collections.unmodifiableList(new ArrayList<String>(attachedPlugins));
            this.busCount = busCount;
            this.publishedCount = publishedCount;
            this.receivedCount = receivedCount;
        }

        @NotNull
        public String endpoint() {
            return endpoint;
        }

        public boolean subscribeConnected() {
            return subscribeConnected;
        }

        public boolean publishConnected() {
            return publishConnected;
        }

        public int activeConnections() {
            return (subscribeConnected ? 1 : 0) + (publishConnected ? 1 : 0);
        }

        @NotNull
        public List<String> subscribedPatterns() {
            return subscribedPatterns;
        }

        @NotNull
        public List<String> attachedPlugins() {
            return attachedPlugins;
        }

        public int busCount() {
            return busCount;
        }

        public long publishedCount() {
            return publishedCount;
        }

        public long receivedCount() {
            return receivedCount;
        }
    }
}
