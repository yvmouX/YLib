package cn.yvmou.ylib.messaging;

import org.bukkit.configuration.ConfigurationSection;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 跨服消息总线配置（不可变，支持 {@code NONE} / {@code REDIS} / {@code MYSQL_POLL} / {@code PLUGIN_MESSAGE}）。
 */
public final class CrossServerConfig {

    private final CrossServerMode mode;
    private final String serverId;
    private final String channelPrefix;

    // Redis 配置
    private final String redisHost;
    private final int redisPort;
    private final String redisPassword;
    private final int redisDatabase;
    private final int redisConnectTimeoutMs;
    private final int redisReadTimeoutMs;

    // MySQL 轮询表配置
    private final String mysqlTable;
    private final long pollIntervalTicks;
    private final long messageTtlSeconds;
    private final int pollBatchSize;

    private CrossServerConfig(Builder b) {
        this.mode = b.mode;
        this.serverId = b.serverId;
        this.channelPrefix = b.channelPrefix;
        this.redisHost = b.redisHost;
        this.redisPort = b.redisPort;
        this.redisPassword = b.redisPassword;
        this.redisDatabase = b.redisDatabase;
        this.redisConnectTimeoutMs = b.redisConnectTimeoutMs;
        this.redisReadTimeoutMs = b.redisReadTimeoutMs;
        this.mysqlTable = b.mysqlTable;
        this.pollIntervalTicks = b.pollIntervalTicks;
        this.messageTtlSeconds = b.messageTtlSeconds;
        this.pollBatchSize = b.pollBatchSize;
    }

    @NotNull
    public static Builder builder(@NotNull CrossServerMode mode) {
        return new Builder(mode);
    }

    @NotNull
    public static CrossServerConfig none(@NotNull String serverId) {
        return new Builder(CrossServerMode.NONE).serverId(serverId).build();
    }

    @NotNull
    public static Builder redis(@NotNull String serverId, @NotNull String host, int port) {
        return new Builder(CrossServerMode.REDIS)
                .serverId(serverId)
                .redisHost(host)
                .redisPort(port);
    }

    @NotNull
    public static Builder mysqlPoll(@NotNull String serverId) {
        return new Builder(CrossServerMode.MYSQL_POLL).serverId(serverId);
    }

    @NotNull
    public static Builder pluginMessage(@NotNull String serverId) {
        return new Builder(CrossServerMode.PLUGIN_MESSAGE).serverId(serverId);
    }

    /**
     * 从标准 {@code cross-server} YAML 配置节解析配置：
     * <pre>
     * cross-server:
     *   enabled: true
     *   transport: redis # none / redis / mysql_poll / plugin_message
     *   channel-prefix: "yess:"
     *   redis:
     *     host: "127.0.0.1"
     *     port: 6379
     *     password: ""
     *     database: 0
     *   mysql-poll:
     *     table: "cross_server_events"
     *     poll-interval-ticks: 20
     *     ttl-seconds: 60
     *     batch-size: 100
     * </pre>
     */
    @NotNull
    public static CrossServerConfig fromSection(
            @Nullable ConfigurationSection section,
            @NotNull String defaultServerId,
            @NotNull String defaultChannelPrefix
    ) {
        if (section == null) {
            return new Builder(CrossServerMode.NONE)
                    .serverId(defaultServerId)
                    .channelPrefix(defaultChannelPrefix)
                    .build();
        }
        boolean enabled = section.getBoolean("enabled", true);
        String rawMode = section.getString("transport", section.getString("mode", "none"));
        CrossServerMode mode = enabled ? CrossServerMode.parse(rawMode, CrossServerMode.NONE) : CrossServerMode.NONE;

        String serverId = section.getString("server-id", defaultServerId);
        String prefix = section.getString("channel-prefix", defaultChannelPrefix);

        ConfigurationSection redis = section.getConfigurationSection("redis");
        String redisHost = redis == null ? "127.0.0.1" : redis.getString("host", "127.0.0.1");
        int redisPort = redis == null ? 6379 : redis.getInt("port", 6379);
        String redisPassword = redis == null ? "" : redis.getString("password", "");
        int redisDatabase = redis == null ? 0 : redis.getInt("database", 0);
        int redisConnectTimeout = redis == null ? 3000 : redis.getInt("connect-timeout-ms", 3000);
        int redisReadTimeout = redis == null ? 30000 : redis.getInt("read-timeout-ms", 30000);

        ConfigurationSection mysqlPoll = section.getConfigurationSection("mysql-poll");
        if (mysqlPoll == null) {
            mysqlPoll = section.getConfigurationSection("mysql_poll");
        }
        String table = mysqlPoll == null ? "cross_server_events" : mysqlPoll.getString("table", "cross_server_events");
        long pollIntervalTicks = mysqlPoll == null ? 20L : mysqlPoll.getLong("poll-interval-ticks", 20L);
        long ttlSeconds = mysqlPoll == null ? 60L : mysqlPoll.getLong("ttl-seconds", 60L);
        int batchSize = mysqlPoll == null ? 100 : mysqlPoll.getInt("batch-size", 100);

        return new Builder(mode)
                .serverId(serverId)
                .channelPrefix(prefix)
                .redisHost(redisHost)
                .redisPort(redisPort)
                .redisPassword(redisPassword)
                .redisDatabase(redisDatabase)
                .redisConnectTimeoutMs(redisConnectTimeout)
                .redisReadTimeoutMs(redisReadTimeout)
                .mysqlTable(table)
                .pollIntervalTicks(pollIntervalTicks)
                .messageTtlSeconds(ttlSeconds)
                .pollBatchSize(batchSize)
                .build();
    }

    @NotNull
    public CrossServerMode getMode() {
        return mode;
    }

    @NotNull
    public String getServerId() {
        return serverId;
    }

    @NotNull
    public String getChannelPrefix() {
        return channelPrefix;
    }

    @NotNull
    public String getRedisHost() {
        return redisHost;
    }

    public int getRedisPort() {
        return redisPort;
    }

    @NotNull
    public String getRedisPassword() {
        return redisPassword;
    }

    public int getRedisDatabase() {
        return redisDatabase;
    }

    public int getRedisConnectTimeoutMs() {
        return redisConnectTimeoutMs;
    }

    public int getRedisReadTimeoutMs() {
        return redisReadTimeoutMs;
    }

    @NotNull
    public String getMysqlTable() {
        return mysqlTable;
    }

    public long getPollIntervalTicks() {
        return pollIntervalTicks;
    }

    public long getMessageTtlSeconds() {
        return messageTtlSeconds;
    }

    public int getPollBatchSize() {
        return pollBatchSize;
    }

    public static final class Builder {
        private final CrossServerMode mode;
        private String serverId = "default";
        private String channelPrefix = "ylib:";
        private String redisHost = "127.0.0.1";
        private int redisPort = 6379;
        private String redisPassword = "";
        private int redisDatabase = 0;
        private int redisConnectTimeoutMs = 3000;
        private int redisReadTimeoutMs = 30000;
        private String mysqlTable = "cross_server_events";
        private long pollIntervalTicks = 20L;
        private long messageTtlSeconds = 60L;
        private int pollBatchSize = 100;

        public Builder(@NotNull CrossServerMode mode) {
            this.mode = mode == null ? CrossServerMode.NONE : mode;
        }

        public Builder serverId(@Nullable String serverId) {
            this.serverId = (serverId == null || serverId.trim().isEmpty()) ? "default" : serverId.trim();
            return this;
        }

        public Builder channelPrefix(@Nullable String channelPrefix) {
            this.channelPrefix = channelPrefix == null ? "" : channelPrefix.trim();
            return this;
        }

        public Builder redisHost(@Nullable String redisHost) {
            this.redisHost = (redisHost == null || redisHost.trim().isEmpty()) ? "127.0.0.1" : redisHost.trim();
            return this;
        }

        public Builder redisPort(int redisPort) {
            this.redisPort = redisPort <= 0 ? 6379 : redisPort;
            return this;
        }

        public Builder redisPassword(@Nullable String redisPassword) {
            this.redisPassword = redisPassword == null ? "" : redisPassword;
            return this;
        }

        public Builder redisDatabase(int redisDatabase) {
            this.redisDatabase = Math.max(0, redisDatabase);
            return this;
        }

        public Builder redisConnectTimeoutMs(int redisConnectTimeoutMs) {
            this.redisConnectTimeoutMs = Math.max(500, redisConnectTimeoutMs);
            return this;
        }

        public Builder redisReadTimeoutMs(int redisReadTimeoutMs) {
            this.redisReadTimeoutMs = Math.max(1000, redisReadTimeoutMs);
            return this;
        }

        public Builder mysqlTable(@Nullable String mysqlTable) {
            this.mysqlTable = (mysqlTable == null || mysqlTable.trim().isEmpty()) ? "cross_server_events" : mysqlTable.trim();
            return this;
        }

        public Builder pollIntervalTicks(long pollIntervalTicks) {
            this.pollIntervalTicks = Math.max(1L, pollIntervalTicks);
            return this;
        }

        public Builder messageTtlSeconds(long messageTtlSeconds) {
            this.messageTtlSeconds = Math.max(5L, messageTtlSeconds);
            return this;
        }

        public Builder pollBatchSize(int pollBatchSize) {
            this.pollBatchSize = Math.max(1, Math.min(1000, pollBatchSize));
            return this;
        }

        @NotNull
        public CrossServerConfig build() {
            return new CrossServerConfig(this);
        }
    }
}
