package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.sql.Connection;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;

/**
 * 基于 YLib {@link Database} 的跨服事件表轮询实现（{@link CrossServerMode#MYSQL_POLL}）。
 * <p>
 * 定期拉取其他 {@code serverId} 写入的事件行并清理过期历史行，使无 Redis 环境也能仅靠共享数据库跨服通信。
 * 同时兼容 MySQL 与 SQLite（方便本地测试）。
 * </p>
 */
final class MysqlPollCrossServerBus extends AbstractCrossServerBus {

    private static final long CLEANUP_INTERVAL_MS = 30000L;

    private final Database database;
    private final UniversalScheduler scheduler;
    private final String tableName;

    private final AtomicBoolean running = new AtomicBoolean(false);
    private final AtomicBoolean polling = new AtomicBoolean(false);
    private final AtomicLong lastSeenId = new AtomicLong(0L);
    private final AtomicLong lastCleanupAt = new AtomicLong(0L);
    private volatile UniversalTask pollTask;

    MysqlPollCrossServerBus(
            @NotNull CrossServerConfig config,
            @NotNull Database database,
            @NotNull UniversalScheduler scheduler,
            @Nullable Logger logger
    ) {
        super(config, logger);
        this.database = Objects.requireNonNull(database, "database");
        this.scheduler = Objects.requireNonNull(scheduler, "scheduler");
        this.tableName = database.table(config.getMysqlTable());
    }

    @Override
    @NotNull
    public String describe() {
        return "MySQL-Poll(table=" + tableName + ", intervalTicks=" + config.getPollIntervalTicks()
                + ", ttl=" + config.getMessageTtlSeconds() + "s)";
    }

    @Override
    public void start() {
        if (!running.compareAndSet(false, true)) {
            return;
        }
        try {
            ensureTable();
            lastSeenId.set(queryMaxId());
        } catch (SQLException ex) {
            logWarn("Failed to initialize MySQL poll table '" + tableName + "': " + ex.getMessage());
        }
        long ticks = config.getPollIntervalTicks();
        this.pollTask = scheduler.runTimerAsync(new Runnable() {
            @Override
            public void run() {
                pollOnce();
            }
        }, ticks, ticks);
    }

    @Override
    public boolean isRunning() {
        return running.get();
    }

    @Override
    public void publish(@NotNull final String channel, @NotNull final String payload) {
        Objects.requireNonNull(channel, "channel");
        Objects.requireNonNull(payload, "payload");
        if (!running.get()) {
            return;
        }
        final String full = fullChannel(channel);
        final long now = System.currentTimeMillis();
        scheduler.runAsync(new Runnable() {
            @Override
            public void run() {
                try {
                    database.execute(conn -> {
                        try (PreparedStatement ps = conn.prepareStatement(
                                "INSERT INTO " + tableName + " (channel, source_server, payload, created_at) VALUES (?, ?, ?, ?)")) {
                            ps.setString(1, full);
                            ps.setString(2, getServerId());
                            ps.setString(3, payload);
                            ps.setLong(4, now);
                            ps.executeUpdate();
                        }
                    });
                } catch (SQLException ex) {
                    logWarn("Failed to publish cross-server event to '" + tableName + "': " + ex.getMessage());
                }
            }
        });
    }

    @Override
    public void close() {
        running.set(false);
        UniversalTask task = pollTask;
        pollTask = null;
        if (task != null) {
            task.cancel();
        }
    }

    /** 执行一轮拉取并按需清理过期行（包级可见，便于测试触发）。 */
    void pollOnce() {
        if (!running.get() || !database.isOpen()) {
            return;
        }
        if (!polling.compareAndSet(false, true)) {
            return;
        }
        try {
            long cursor = lastSeenId.get();
            List<EventRow> rows = fetchRowsAfter(cursor, config.getPollBatchSize());
            for (EventRow row : rows) {
                lastSeenId.updateAndGet(prev -> Math.max(prev, row.id));
                String logicalChannel = stripPrefix(row.channel);
                if (logicalChannel == null || logicalChannel.isEmpty()) {
                    continue;
                }
                if (getServerId().equals(row.sourceServer)) {
                    continue;
                }
                dispatch(new BusMessage(logicalChannel, row.sourceServer, row.payload, row.createdAt));
            }
            cleanupExpiredIfDue(System.currentTimeMillis());
        } catch (SQLException ex) {
            logWarn("Cross-server database poll failed: " + ex.getMessage());
        } finally {
            polling.set(false);
        }
    }

    /** 清理超出 TTL 的过期事件行（包级可见，便于测试验证）。 */
    int cleanupExpired(long nowMillis) throws SQLException {
        final long cutoff = nowMillis - config.getMessageTtlSeconds() * 1000L;
        return database.withConnection(conn -> {
            try (PreparedStatement ps = conn.prepareStatement(
                    "DELETE FROM " + tableName + " WHERE created_at < ?")) {
                ps.setLong(1, cutoff);
                return ps.executeUpdate();
            }
        });
    }

    private void cleanupExpiredIfDue(long now) {
        long prev = lastCleanupAt.get();
        if (now - prev >= CLEANUP_INTERVAL_MS && lastCleanupAt.compareAndSet(prev, now)) {
            try {
                cleanupExpired(now);
            } catch (SQLException ex) {
                logWarn("Cross-server event cleanup failed: " + ex.getMessage());
            }
        }
    }

    private void ensureTable() throws SQLException {
        database.execute(conn -> {
            try (Statement st = conn.createStatement()) {
                if (database.isMysqlCompatible()) {
                    st.execute("CREATE TABLE IF NOT EXISTS " + tableName + " ("
                            + "id BIGINT AUTO_INCREMENT PRIMARY KEY, "
                            + "channel VARCHAR(128) NOT NULL, "
                            + "source_server VARCHAR(64) NOT NULL, "
                            + "payload MEDIUMTEXT NOT NULL, "
                            + "created_at BIGINT NOT NULL, "
                            + "INDEX idx_cs_created (created_at)"
                            + ") ENGINE=InnoDB DEFAULT CHARSET=utf8mb4");
                } else {
                    st.execute("CREATE TABLE IF NOT EXISTS " + tableName + " ("
                            + "id INTEGER PRIMARY KEY AUTOINCREMENT, "
                            + "channel TEXT NOT NULL, "
                            + "source_server TEXT NOT NULL, "
                            + "payload TEXT NOT NULL, "
                            + "created_at INTEGER NOT NULL"
                            + ")");
                    st.execute("CREATE INDEX IF NOT EXISTS idx_" + tableName + "_created ON " + tableName + " (created_at)");
                }
            }
        });
    }

    private long queryMaxId() throws SQLException {
        return database.withConnection(conn -> {
            try (Statement st = conn.createStatement();
                 ResultSet rs = st.executeQuery("SELECT COALESCE(MAX(id), 0) FROM " + tableName)) {
                return rs.next() ? rs.getLong(1) : 0L;
            }
        });
    }

    private List<EventRow> fetchRowsAfter(final long afterId, final int limit) throws SQLException {
        return database.withConnection(conn -> {
            List<EventRow> result = new ArrayList<EventRow>();
            String sql = "SELECT id, channel, source_server, payload, created_at FROM "
                    + tableName + " WHERE id > ? ORDER BY id ASC LIMIT ?";
            try (PreparedStatement ps = conn.prepareStatement(sql)) {
                ps.setLong(1, afterId);
                ps.setInt(2, limit);
                try (ResultSet rs = ps.executeQuery()) {
                    while (rs.next()) {
                        result.add(new EventRow(
                                rs.getLong(1),
                                rs.getString(2),
                                rs.getString(3),
                                rs.getString(4),
                                rs.getLong(5)
                        ));
                    }
                }
            }
            return result;
        });
    }

    private static final class EventRow {
        final long id;
        final String channel;
        final String sourceServer;
        final String payload;
        final long createdAt;

        EventRow(long id, String channel, String sourceServer, String payload, long createdAt) {
            this.id = id;
            this.channel = channel;
            this.sourceServer = sourceServer;
            this.payload = payload;
            this.createdAt = createdAt;
        }
    }
}
