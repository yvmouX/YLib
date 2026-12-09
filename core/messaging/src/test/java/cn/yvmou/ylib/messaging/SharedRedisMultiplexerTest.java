package cn.yvmou.ylib.messaging;

import cn.yvmou.ylib.scheduler.TestScheduler;
import org.junit.jupiter.api.Test;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.ServerSocket;
import java.net.Socket;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;

class SharedRedisMultiplexerTest {

    @Test
    void multiplePluginsShareSingleSubAndPubConnectionWithPrefixRoutingAndIsolatedTeardown() throws Exception {
        final AtomicBoolean serverRunning = new AtomicBoolean(true);
        final AtomicInteger acceptedSubConns = new AtomicInteger(0);
        final AtomicInteger acceptedPubConns = new AtomicInteger(0);
        final Map<OutputStream, Set<String>> subscriberPatterns = new ConcurrentHashMap<OutputStream, Set<String>>();
        final List<String> psubscribed = new CopyOnWriteArrayList<String>();
        final List<String> punsubscribed = new CopyOnWriteArrayList<String>();
        final CountDownLatch initialThreePatterns = new CountDownLatch(3);
        final CountDownLatch shopUnsubscribed = new CountDownLatch(1);

        try (final ServerSocket serverSocket = new ServerSocket(0)) {
            int port = serverSocket.getLocalPort();
            Thread acceptThread = new Thread(() -> {
                while (serverRunning.get()) {
                    try {
                        final Socket client = serverSocket.accept();
                        Thread handler = new Thread(() -> handleMockResp2(
                                client,
                                acceptedSubConns,
                                acceptedPubConns,
                                subscriberPatterns,
                                psubscribed,
                                punsubscribed,
                                initialThreePatterns,
                                shopUnsubscribed
                        ));
                        handler.setDaemon(true);
                        handler.start();
                    } catch (IOException ignored) {
                    }
                }
            }, "Mock-Mux-RESP2");
            acceptThread.setDaemon(true);
            acceptThread.start();

            SharedRedisMultiplexer server1Mux = new SharedRedisMultiplexer();
            SharedRedisMultiplexer remoteServerMux = new SharedRedisMultiplexer();
            TestScheduler scheduler = TestScheduler.immediate();

            CrossServerConfig yessCfg = CrossServerConfig.redis("survival-1", "127.0.0.1", port)
                    .channelPrefix("yess:").build();
            CrossServerConfig yshopCfg = CrossServerConfig.redis("survival-1", "127.0.0.1", port)
                    .channelPrefix("yshop:").build();
            CrossServerConfig pqCfg = CrossServerConfig.redis("survival-1", "127.0.0.1", port)
                    .channelPrefix("pq:").build();

            // 模拟对端子服发布者
            CrossServerConfig remoteYessCfg = CrossServerConfig.redis("survival-2", "127.0.0.1", port)
                    .channelPrefix("yess:").build();
            CrossServerConfig remoteShopCfg = CrossServerConfig.redis("survival-2", "127.0.0.1", port)
                    .channelPrefix("yshop:").build();
            CrossServerConfig remotePqCfg = CrossServerConfig.redis("survival-2", "127.0.0.1", port)
                    .channelPrefix("pq:").build();

            RedisCrossServerBus yessBus = new RedisCrossServerBus(server1Mux, "YEss", yessCfg, scheduler, null);
            RedisCrossServerBus yshopBus = new RedisCrossServerBus(server1Mux, "YShop", yshopCfg, scheduler, null);
            RedisCrossServerBus pqBus = new RedisCrossServerBus(server1Mux, "PlayerQuest", pqCfg, scheduler, null);

            RedisCrossServerBus remoteYess = new RedisCrossServerBus(remoteServerMux, "YEss", remoteYessCfg, scheduler, null);
            RedisCrossServerBus remoteShop = new RedisCrossServerBus(remoteServerMux, "YShop", remoteShopCfg, scheduler, null);
            RedisCrossServerBus remotePq = new RedisCrossServerBus(remoteServerMux, "PlayerQuest", remotePqCfg, scheduler, null);

            try {
                List<BusMessage> yessReceived = new CopyOnWriteArrayList<BusMessage>();
                List<BusMessage> yshopReceived = new CopyOnWriteArrayList<BusMessage>();
                List<BusMessage> pqReceived = new CopyOnWriteArrayList<BusMessage>();

                CountDownLatch allThreeDelivered = new CountDownLatch(3);
                yessBus.subscribe("chat", m -> {
                    yessReceived.add(m);
                    allThreeDelivered.countDown();
                });
                yshopBus.subscribe("price", m -> {
                    yshopReceived.add(m);
                    allThreeDelivered.countDown();
                });
                pqBus.subscribe("quest", m -> {
                    pqReceived.add(m);
                    allThreeDelivered.countDown();
                });

                yessBus.start();
                yshopBus.start();
                pqBus.start();
                assertTrue(initialThreePatterns.await(5, TimeUnit.SECONDS),
                        "All 3 prefixes should be PSUBSCRIBE'd on shared connection, saw: " + psubscribed);

                // 本服 3 个插件复用同一条订阅连接：仅 1 条 sub 连接！
                assertEquals(1, acceptedSubConns.get(), "3 plugins on same endpoint must share 1 subscribe socket");

                // 启动远端发布者并分别广播到 3 个前缀
                remoteYess.start();
                remoteShop.start();
                remotePq.start();

                remoteYess.publish("chat", "hello-yess");
                remoteShop.publish("price", "diamond=100");
                remotePq.publish("quest", "done-1");
                assertTrue(allThreeDelivered.await(5, TimeUnit.SECONDS), "All 3 plugin channels should receive messages");

                // 精确路由、零串话
                assertEquals(1, yessReceived.size());
                assertEquals("hello-yess", yessReceived.get(0).getPayload());
                assertEquals(1, yshopReceived.size());
                assertEquals("diamond=100", yshopReceived.get(0).getPayload());
                assertEquals(1, pqReceived.size());
                assertEquals("done-1", pqReceived.get(0).getPayload());

                // 本服 3 个插件全部执行 publish -> 共用 1 条 pub 连接
                yessBus.publish("chat", "from-s1-yess");
                yshopBus.publish("price", "from-s1-yshop");
                pqBus.publish("quest", "from-s1-pq");

                // 校验快照统计
                RedisBusSnapshot snap = server1Mux.snapshot();
                assertEquals(1, snap.endpointCount());
                assertEquals(2, snap.totalActiveConnections(), "1 shared sub + 1 shared pub = 2 connections total");
                RedisBusSnapshot.EndpointStats epStats = snap.endpoints().get(0);
                assertEquals(3, epStats.busCount());
                assertEquals(Arrays.asList("pq:*", "yess:*", "yshop:*"), epStats.subscribedPatterns());
                assertTrue(epStats.attachedPlugins().containsAll(Arrays.asList("YEss", "YShop", "PlayerQuest")));
                assertEquals(3L, epStats.publishedCount());
                assertTrue(epStats.receivedCount() >= 3L);

                // 单独卸载 YShop：仅发 PUNSUBSCRIBE yshop:*，绝不断开共享连接，YEss / PlayerQuest 照常收发
                yshopBus.close();
                assertTrue(shopUnsubscribed.await(5, TimeUnit.SECONDS),
                        "Closing YShop must send PUNSUBSCRIBE yshop:*, saw: " + punsubscribed);
                assertTrue(punsubscribed.contains("yshop:*"));

                RedisBusSnapshot afterShopClose = server1Mux.snapshot();
                assertEquals(1, afterShopClose.endpointCount());
                assertEquals(2, afterShopClose.endpoints().get(0).busCount());
                assertEquals(Arrays.asList("pq:*", "yess:*"), afterShopClose.endpoints().get(0).subscribedPatterns());
                assertFalse(afterShopClose.endpoints().get(0).attachedPlugins().contains("YShop"));

                CountDownLatch afterCloseMsg = new CountDownLatch(1);
                yessBus.subscribe("ping", m -> {
                    yessReceived.add(m);
                    afterCloseMsg.countDown();
                });
                remoteShop.publish("price", "should-not-deliver-to-closed-yshop");
                remoteYess.publish("ping", "still-alive");
                assertTrue(afterCloseMsg.await(5, TimeUnit.SECONDS),
                        "YEss must keep receiving on the same shared connection after YShop closes");
                assertEquals(1, yshopReceived.size(), "Closed YShop must not receive new messages");

                // 卸载剩余所有插件 -> 彻底释放共享端点
                yessBus.close();
                pqBus.close();
                assertEquals(0, server1Mux.snapshot().endpointCount());
                assertEquals(0, server1Mux.snapshot().totalActiveConnections());
            } finally {
                server1Mux.shutdownAll();
                remoteServerMux.shutdownAll();
                serverRunning.set(false);
            }
        }
    }

    @Test
    void throwingPluginSchedulerDoesNotDropSiblingDeliveryOrDisconnectSharedSocket() throws Exception {
        final AtomicBoolean serverRunning = new AtomicBoolean(true);
        final AtomicInteger acceptedSubConns = new AtomicInteger(0);
        final AtomicInteger acceptedPubConns = new AtomicInteger(0);
        final Map<OutputStream, Set<String>> subscriberPatterns = new ConcurrentHashMap<OutputStream, Set<String>>();
        final List<String> psubscribed = new CopyOnWriteArrayList<String>();
        final List<String> punsubscribed = new CopyOnWriteArrayList<String>();
        final CountDownLatch subscribedLatch = new CountDownLatch(1);
        final CountDownLatch dummyUnsub = new CountDownLatch(1);

        try (final ServerSocket serverSocket = new ServerSocket(0)) {
            int port = serverSocket.getLocalPort();
            Thread acceptThread = new Thread(() -> {
                while (serverRunning.get()) {
                    try {
                        final Socket client = serverSocket.accept();
                        Thread handler = new Thread(() -> handleMockResp2(
                                client,
                                acceptedSubConns,
                                acceptedPubConns,
                                subscriberPatterns,
                                psubscribed,
                                punsubscribed,
                                subscribedLatch,
                                dummyUnsub
                        ));
                        handler.setDaemon(true);
                        handler.start();
                    } catch (IOException ignored) {
                    }
                }
            }, "Mock-Mux-FaultIsolation");
            acceptThread.setDaemon(true);
            acceptThread.start();

            SharedRedisMultiplexer localMux = new SharedRedisMultiplexer();
            SharedRedisMultiplexer remoteMux = new SharedRedisMultiplexer();

            // 故障插件的调度器模拟 IllegalPluginAccessException（插件正在卸载时调度抛异常）
            TestScheduler throwingScheduler = new TestScheduler() {
                @Override
                public cn.yvmou.ylib.scheduler.UniversalTask runAsync(Runnable runnable) {
                    throw new IllegalStateException("Plugin attempted to register task while disabled");
                }
            };
            TestScheduler healthyScheduler = TestScheduler.immediate();

            CrossServerConfig localCfg = CrossServerConfig.redis("survival-1", "127.0.0.1", port)
                    .channelPrefix("yess:").build();
            CrossServerConfig remoteCfg = CrossServerConfig.redis("survival-2", "127.0.0.1", port)
                    .channelPrefix("yess:").build();

            // 故障插件排在健康插件之前注册同一前缀，验证遍历时不会中断同组兄弟插件投递
            RedisCrossServerBus brokenBus = new RedisCrossServerBus(localMux, "BrokenPlugin", localCfg, throwingScheduler, null);
            RedisCrossServerBus healthyBus = new RedisCrossServerBus(localMux, "HealthyPlugin", localCfg, healthyScheduler, null);
            RedisCrossServerBus remoteBus = new RedisCrossServerBus(remoteMux, "Remote", remoteCfg, healthyScheduler, null);

            try {
                List<String> healthyPayloads = new CopyOnWriteArrayList<String>();
                CountDownLatch twoMessagesDelivered = new CountDownLatch(2);
                brokenBus.subscribe("ping", m -> {});
                healthyBus.subscribe("ping", m -> {
                    healthyPayloads.add(m.getPayload());
                    twoMessagesDelivered.countDown();
                });

                brokenBus.start();
                healthyBus.start();
                assertTrue(subscribedLatch.await(5, TimeUnit.SECONDS));
                assertEquals(1, acceptedSubConns.get(), "Local multiplexer must use 1 shared subscribe socket");

                remoteBus.start();
                int subConnsBeforePublish = acceptedSubConns.get();

                remoteBus.publish("ping", "msg-1");
                remoteBus.publish("ping", "msg-2");

                assertTrue(twoMessagesDelivered.await(5, TimeUnit.SECONDS),
                        "Healthy sibling must receive both messages despite broken scheduler, saw: " + healthyPayloads);
                assertEquals(Arrays.asList("msg-1", "msg-2"), healthyPayloads);
                assertTrue(acceptedSubConns.get() <= 2 && acceptedSubConns.get() >= subConnsBeforePublish,
                        "Shared subscribe socket must remain intact without reconnecting, saw: " + acceptedSubConns.get());
                assertTrue(localMux.snapshot().endpoints().get(0).subscribeConnected());
            } finally {
                localMux.shutdownAll();
                remoteMux.shutdownAll();
                serverRunning.set(false);
            }
        }
    }

    @SuppressWarnings("unchecked")
    private static void handleMockResp2(
            Socket client,
            AtomicInteger acceptedSubConns,
            AtomicInteger acceptedPubConns,
            Map<OutputStream, Set<String>> subscriberPatterns,
            List<String> psubscribed,
            List<String> punsubscribed,
            CountDownLatch initialThreePatterns,
            CountDownLatch shopUnsubscribed
    ) {
        boolean countedSub = false;
        boolean countedPub = false;
        OutputStream out = null;
        try {
            InputStream in = new BufferedInputStream(client.getInputStream());
            out = new BufferedOutputStream(client.getOutputStream());
            while (true) {
                Object req = SharedRedisMultiplexer.readResp(in, true);
                if (req == null) {
                    break;
                }
                List<Object> parts = (List<Object>) req;
                String cmd = String.valueOf(parts.get(0)).toUpperCase();
                if ("AUTH".equals(cmd) || "SELECT".equals(cmd)) {
                    out.write("+OK\r\n".getBytes());
                    out.flush();
                } else if ("PING".equals(cmd)) {
                    synchronized (out) {
                        out.write("+PONG\r\n".getBytes());
                        out.flush();
                    }
                } else if ("PSUBSCRIBE".equals(cmd)) {
                    if (!countedSub) {
                        countedSub = true;
                        acceptedSubConns.incrementAndGet();
                    }
                    Set<String> set = subscriberPatterns.computeIfAbsent(out, k -> ConcurrentHashMap.newKeySet());
                    for (int i = 1; i < parts.size(); i++) {
                        String pat = String.valueOf(parts.get(i));
                        set.add(pat);
                        psubscribed.add(pat);
                        synchronized (out) {
                            SharedRedisMultiplexer.writeCommand(out, "psubscribe", pat, String.valueOf(set.size()));
                            out.flush();
                        }
                        if (pat.equals("yess:*") || pat.equals("yshop:*") || pat.equals("pq:*")) {
                            initialThreePatterns.countDown();
                        }
                    }
                } else if ("PUNSUBSCRIBE".equals(cmd)) {
                    Set<String> set = subscriberPatterns.get(out);
                    for (int i = 1; i < parts.size(); i++) {
                        String pat = String.valueOf(parts.get(i));
                        if (set != null) {
                            set.remove(pat);
                        }
                        punsubscribed.add(pat);
                        synchronized (out) {
                            SharedRedisMultiplexer.writeCommand(out, "punsubscribe", pat,
                                    String.valueOf(set == null ? 0 : set.size()));
                            out.flush();
                        }
                        if ("yshop:*".equals(pat)) {
                            shopUnsubscribed.countDown();
                        }
                    }
                } else if ("PUBLISH".equals(cmd)) {
                    if (!countedPub) {
                        countedPub = true;
                        acceptedPubConns.incrementAndGet();
                    }
                    String channel = String.valueOf(parts.get(1));
                    String body = String.valueOf(parts.get(2));
                    int delivered = 0;
                    for (Map.Entry<OutputStream, Set<String>> entry : subscriberPatterns.entrySet()) {
                        OutputStream subOut = entry.getKey();
                        for (String pat : entry.getValue()) {
                            if (matchesGlobPrefix(pat, channel)) {
                                try {
                                    synchronized (subOut) {
                                        SharedRedisMultiplexer.writeCommand(subOut, "pmessage", pat, channel, body);
                                        subOut.flush();
                                    }
                                    delivered++;
                                } catch (IOException ignored) {
                                }
                            }
                        }
                    }
                    out.write((":" + delivered + "\r\n").getBytes());
                    out.flush();
                }
            }
        } catch (IOException ignored) {
        } finally {
            if (out != null) {
                subscriberPatterns.remove(out);
            }
            try {
                client.close();
            } catch (IOException ignored) {
            }
        }
    }

    private static boolean matchesGlobPrefix(String pattern, String channel) {
        if ("*".equals(pattern)) {
            return true;
        }
        if (pattern.endsWith("*")) {
            return channel.startsWith(pattern.substring(0, pattern.length() - 1));
        }
        return pattern.equals(channel);
    }
}
