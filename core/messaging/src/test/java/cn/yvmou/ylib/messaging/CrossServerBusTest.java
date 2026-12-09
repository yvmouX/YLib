package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.database.DatabaseConfig;
import cn.yvmou.ylib.database.SharedDatabasePoolManager;
import cn.yvmou.ylib.scheduler.TestScheduler;
import org.bukkit.Server;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.messaging.Messenger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.ArgumentCaptor;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.nio.file.Path;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CrossServerBusTest {

    @TempDir
    Path tempDir;

    @Test
    void wireCodecPreservesSpecialCharsJsonAndRejectsInvalidFrames() {
        String serverId = "srv:1|prod";
        String payload = "{\"msg\":\"你好\\n世界|test\",\"k\":123}";
        String encoded = WireCodec.encode(serverId, 1733330000123L, payload);

        WireCodec.Decoded decoded = WireCodec.decode(encoded);
        assertNotNull(decoded);
        assertEquals(serverId, decoded.sourceServer);
        assertEquals(1733330000123L, decoded.timestamp);
        assertEquals(payload, decoded.payload);

        // 空负载
        WireCodec.Decoded empty = WireCodec.decode(WireCodec.encode("s1", 0L, ""));
        assertNotNull(empty);
        assertEquals("", empty.payload);

        // 非本协议消息直接忽略
        assertNull(WireCodec.decode("random message"));
        assertNull(WireCodec.decode("YLIB1|bad"));
    }

    @Test
    void configFromSectionParsesAllModesAndDisabledFlag() {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.set("cross-server.enabled", true);
        yaml.set("cross-server.transport", "redis");
        yaml.set("cross-server.channel-prefix", "yess:");
        yaml.set("cross-server.redis.host", "10.0.0.5");
        yaml.set("cross-server.redis.port", 6380);
        yaml.set("cross-server.redis.password", "secret");
        yaml.set("cross-server.redis.database", 2);

        CrossServerConfig cfg = CrossServerConfig.fromSection(
                yaml.getConfigurationSection("cross-server"), "survival-1", "ylib:");
        assertEquals(CrossServerMode.REDIS, cfg.getMode());
        assertEquals("survival-1", cfg.getServerId());
        assertEquals("yess:", cfg.getChannelPrefix());
        assertEquals("10.0.0.5", cfg.getRedisHost());
        assertEquals(6380, cfg.getRedisPort());
        assertEquals("secret", cfg.getRedisPassword());
        assertEquals(2, cfg.getRedisDatabase());

        // enabled: false 强制降级为 NONE
        yaml.set("cross-server.enabled", false);
        CrossServerConfig disabledCfg = CrossServerConfig.fromSection(
                yaml.getConfigurationSection("cross-server"), "survival-1", "ylib:");
        assertEquals(CrossServerMode.NONE, disabledCfg.getMode());
    }

    @Test
    void mysqlPollBusDeliversRemoteMessagesFiltersLoopbackAndCleansUpExpired() throws Exception {
        DatabaseConfig dbCfg = DatabaseConfig.sqlite(tempDir.resolve("bus.db").toFile())
                .tablePrefix("yess_")
                .build();
        TestScheduler scheduler = TestScheduler.immediate();

        SharedDatabasePoolManager dbManager = new SharedDatabasePoolManager();
        try (Database db = dbManager.createDatabase("TestBus", dbCfg, null)) {
            db.open();
            CrossServerConfig cfgA = CrossServerConfig.mysqlPoll("server-a")
                    .channelPrefix("yess:")
                    .pollIntervalTicks(10L)
                    .messageTtlSeconds(30L)
                    .build();
            CrossServerConfig cfgB = CrossServerConfig.mysqlPoll("server-b")
                    .channelPrefix("yess:")
                    .pollIntervalTicks(10L)
                    .messageTtlSeconds(30L)
                    .build();

            MysqlPollCrossServerBus busA = new MysqlPollCrossServerBus(cfgA, db, scheduler, null);
            MysqlPollCrossServerBus busB = new MysqlPollCrossServerBus(cfgB, db, scheduler, null);

            List<BusMessage> receivedA = new ArrayList<BusMessage>();
            List<BusMessage> receivedB = new ArrayList<BusMessage>();
            List<BusMessage> wildcardB = new ArrayList<BusMessage>();

            busA.subscribe("tpa", receivedA::add);
            BusSubscription subB = busB.subscribe("tpa", receivedB::add);
            busB.subscribeAll(wildcardB::add);

            busA.start();
            busB.start();

            busA.publish("tpa", "{\"from\":\"Steve\",\"to\":\"Alex\"}");

            // 推进虚拟时钟触发轮询
            scheduler.tick(10L);

            // server-a 自动过滤自己的回环，server-b 精确收到消息
            assertTrue(receivedA.isEmpty());
            assertEquals(1, receivedB.size());
            assertEquals("tpa", receivedB.get(0).getChannel());
            assertEquals("server-a", receivedB.get(0).getSourceServer());
            assertEquals("{\"from\":\"Steve\",\"to\":\"Alex\"}", receivedB.get(0).getPayload());
            assertEquals(1, wildcardB.size());

            // 退订 tpa 后不再收到定向回调，但全局订阅仍生效
            subB.close();
            assertFalse(subB.isActive());
            busA.publish("tpa", "{\"second\":true}");
            scheduler.tick(10L);
            assertEquals(1, receivedB.size());
            assertEquals(2, wildcardB.size());

            // 插入一条超时历史行并验证过期清理
            db.execute(conn -> {
                try (PreparedStatement ps = conn.prepareStatement(
                        "INSERT INTO yess_cross_server_events (channel, source_server, payload, created_at) VALUES (?, ?, ?, ?)")) {
                    ps.setString(1, "yess:old");
                    ps.setString(2, "server-c");
                    ps.setString(3, "{}");
                    ps.setLong(4, 1000L);
                    ps.executeUpdate();
                }
            });
            int deleted = busB.cleanupExpired(System.currentTimeMillis());
            assertEquals(1, deleted);

            int remaining = db.withConnection(conn -> {
                try (Statement st = conn.createStatement();
                     ResultSet rs = st.executeQuery("SELECT COUNT(*) FROM yess_cross_server_events")) {
                    return rs.next() ? rs.getInt(1) : -1;
                }
            });
            assertEquals(2, remaining);

            busA.close();
            busB.close();
        }
    }

    @Test
    void redisPubSubBusWorksOverLoopbackResp2ServerWithAuthSelectAndLoopbackFilter() throws Exception {
        final List<OutputStream> subscribers = new CopyOnWriteArrayList<OutputStream>();
        final CountDownLatch subscribedLatch = new CountDownLatch(2);
        final AtomicBoolean serverRunning = new AtomicBoolean(true);

        try (final ServerSocket serverSocket = new ServerSocket(0)) {
            int port = serverSocket.getLocalPort();
            Thread acceptThread = new Thread(() -> {
                while (serverRunning.get()) {
                    try {
                        final Socket client = serverSocket.accept();
                        Thread handler = new Thread(() -> handleMockResp2Client(client, subscribers, subscribedLatch));
                        handler.setDaemon(true);
                        handler.start();
                    } catch (IOException ignored) {
                    }
                }
            }, "Mock-RESP2-Server");
            acceptThread.setDaemon(true);
            acceptThread.start();

            TestScheduler scheduler = TestScheduler.immediate();
            CrossServerConfig cfgA = CrossServerConfig.redis("server-a", "127.0.0.1", port)
                    .redisPassword("pass123")
                    .redisDatabase(1)
                    .channelPrefix("yess:")
                    .build();
            CrossServerConfig cfgB = CrossServerConfig.redis("server-b", "127.0.0.1", port)
                    .redisPassword("pass123")
                    .redisDatabase(1)
                    .channelPrefix("yess:")
                    .build();

            SharedRedisMultiplexer serverAMux = new SharedRedisMultiplexer();
            SharedRedisMultiplexer serverBMux = new SharedRedisMultiplexer();
            try (RedisCrossServerBus busA = new RedisCrossServerBus(serverAMux, "YEss", cfgA, scheduler, null);
                 RedisCrossServerBus busB = new RedisCrossServerBus(serverBMux, "YEss", cfgB, scheduler, null)) {

                List<BusMessage> receivedA = new CopyOnWriteArrayList<BusMessage>();
                List<BusMessage> receivedB = new CopyOnWriteArrayList<BusMessage>();
                CountDownLatch msgLatch = new CountDownLatch(1);

                busA.subscribe("chat", receivedA::add);
                busB.subscribe("chat", msg -> {
                    receivedB.add(msg);
                    msgLatch.countDown();
                });

                busA.start();
                busB.start();
                assertTrue(subscribedLatch.await(5, TimeUnit.SECONDS), "Both Redis subscribers should connect");

                busA.publish("chat", "{\"sender\":\"Steve\",\"text\":\"Hello cluster!\"}");
                assertTrue(msgLatch.await(5, TimeUnit.SECONDS), "server-b should receive Redis pmessage");

                assertEquals(1, receivedB.size());
                assertEquals("chat", receivedB.get(0).getChannel());
                assertEquals("server-a", receivedB.get(0).getSourceServer());
                assertEquals("{\"sender\":\"Steve\",\"text\":\"Hello cluster!\"}", receivedB.get(0).getPayload());
                // 本服回环自动过滤
                assertTrue(receivedA.isEmpty());
            } finally {
                serverRunning.set(false);
            }
        }
    }

    @Test
    void pluginMessageBusAndProxyBridgeEncodeDecodeCorrectly() throws Exception {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        Messenger messenger = mock(Messenger.class);
        Player carrier = mock(Player.class);

        when(plugin.getServer()).thenReturn(server);
        when(server.getMessenger()).thenReturn(messenger);
        when(carrier.isOnline()).thenReturn(true);
        doReturn(Collections.singletonList(carrier)).when(server).getOnlinePlayers();

        // 1. ProxyBridge.connect 验证 BungeeCord Connect 报文
        assertTrue(ProxyBridge.connect(plugin, carrier, "lobby"));
        verify(messenger).registerOutgoingPluginChannel(plugin, ProxyBridge.BUNGEECORD_CHANNEL);
        ArgumentCaptor<byte[]> connectBytes = ArgumentCaptor.forClass(byte[].class);
        verify(carrier).sendPluginMessage(eq(plugin), eq(ProxyBridge.BUNGEECORD_CHANNEL), connectBytes.capture());
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(connectBytes.getValue()))) {
            assertEquals("Connect", in.readUTF());
            assertEquals("lobby", in.readUTF());
        }

        // 2. PluginMessageCrossServerBus 发布与接收（含回环过滤与无关子频道忽略）
        TestScheduler scheduler = TestScheduler.immediate();
        CrossServerConfig cfgA = CrossServerConfig.pluginMessage("server-a").channelPrefix("yess:").build();
        CrossServerConfig cfgB = CrossServerConfig.pluginMessage("server-b").channelPrefix("yess:").build();

        PluginMessageCrossServerBus busA = new PluginMessageCrossServerBus(plugin, cfgA, scheduler, null);
        PluginMessageCrossServerBus busB = new PluginMessageCrossServerBus(plugin, cfgB, scheduler, null);

        List<BusMessage> receivedB = new ArrayList<BusMessage>();
        busB.subscribe("sync", receivedB::add);

        busA.start();
        busB.start();

        reset(carrier);
        when(carrier.isOnline()).thenReturn(true);
        busA.publish("sync", "{\"online\":42}");

        ArgumentCaptor<byte[]> forwardCaptor = ArgumentCaptor.forClass(byte[].class);
        verify(carrier).sendPluginMessage(eq(plugin), eq(ProxyBridge.BUNGEECORD_CHANNEL), forwardCaptor.capture());

        // 模拟代理剥离 "Forward" 与 "ALL" 后将 (subChannel + short len + payload) 投递给 server-b
        byte[] deliveredToTarget;
        try (DataInputStream in = new DataInputStream(new ByteArrayInputStream(forwardCaptor.getValue()))) {
            assertEquals("Forward", in.readUTF());
            assertEquals("ALL", in.readUTF());
            String subChannel = in.readUTF();
            assertEquals("yess:sync", subChannel);
            int len = in.readUnsignedShort();
            byte[] data = new byte[len];
            in.readFully(data);

            ByteArrayOutputStream outBytes = new ByteArrayOutputStream();
            try (DataOutputStream out = new DataOutputStream(outBytes)) {
                out.writeUTF(subChannel);
                out.writeShort(data.length);
                out.write(data);
            }
            deliveredToTarget = outBytes.toByteArray();
        }

        busB.onPluginMessageReceived(ProxyBridge.BUNGEECORD_CHANNEL, carrier, deliveredToTarget);
        assertEquals(1, receivedB.size());
        assertEquals("sync", receivedB.get(0).getChannel());
        assertEquals("server-a", receivedB.get(0).getSourceServer());
        assertEquals("{\"online\":42}", receivedB.get(0).getPayload());

        // 无关子频道不会触发回调也不抛异常
        ByteArrayOutputStream other = new ByteArrayOutputStream();
        try (DataOutputStream out = new DataOutputStream(other)) {
            out.writeUTF("PlayerCount");
            out.writeUTF("ALL");
            out.writeInt(10);
        }
        assertDoesNotThrow(() -> busB.onPluginMessageReceived(ProxyBridge.BUNGEECORD_CHANNEL, carrier, other.toByteArray()));
        assertEquals(1, receivedB.size());

        busA.close();
        busB.close();
        verify(messenger).unregisterIncomingPluginChannel(plugin, ProxyBridge.BUNGEECORD_CHANNEL, busA);
        verify(messenger).unregisterIncomingPluginChannel(plugin, ProxyBridge.BUNGEECORD_CHANNEL, busB);
    }

    @SuppressWarnings("unchecked")
    private static void handleMockResp2Client(Socket client, List<OutputStream> subscribers, CountDownLatch subscribedLatch) {
        try {
            InputStream in = new BufferedInputStream(client.getInputStream());
            OutputStream out = new BufferedOutputStream(client.getOutputStream());
            while (true) {
                Object req = RedisCrossServerBus.readResp(in, true);
                if (req == null) {
                    break;
                }
                List<Object> parts = (List<Object>) req;
                String cmd = String.valueOf(parts.get(0)).toUpperCase();
                if ("AUTH".equals(cmd) || "SELECT".equals(cmd)) {
                    out.write("+OK\r\n".getBytes());
                    out.flush();
                } else if ("PING".equals(cmd)) {
                    out.write("+PONG\r\n".getBytes());
                    out.flush();
                } else if ("PSUBSCRIBE".equals(cmd)) {
                    String pattern = String.valueOf(parts.get(1));
                    subscribers.add(out);
                    synchronized (out) {
                        RedisCrossServerBus.writeCommand(out, "psubscribe", pattern, "1");
                        out.flush();
                    }
                    subscribedLatch.countDown();
                } else if ("PUBLISH".equals(cmd)) {
                    String channel = String.valueOf(parts.get(1));
                    String body = String.valueOf(parts.get(2));
                    int delivered = 0;
                    for (OutputStream subOut : subscribers) {
                        try {
                            synchronized (subOut) {
                                RedisCrossServerBus.writeCommand(subOut, "pmessage", "yess:*", channel, body);
                                subOut.flush();
                            }
                            delivered++;
                        } catch (IOException ignored) {
                        }
                    }
                    out.write((":" + delivered + "\r\n").getBytes());
                    out.flush();
                }
            }
        } catch (IOException ignored) {
        } finally {
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
    }
}
