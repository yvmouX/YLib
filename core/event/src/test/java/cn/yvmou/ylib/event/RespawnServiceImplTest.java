package cn.yvmou.ylib.event;

import cn.yvmou.ylib.ServerType;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.TestScheduler;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventException;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.invocation.InvocationOnMock;
import org.mockito.stubbing.Answer;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyBoolean;
import static org.mockito.Mockito.*;

class RespawnServiceImplTest {

    // ==================== 模拟服务端事件（完全匹配 javap 实证签名） ====================

    public static class FakeCanvasRespawnAsyncEvent extends PlayerEvent {
        private static final HandlerList HANDLERS = new HandlerList();
        private Location respawnLocation;
        private final boolean bedSpawn;
        private final boolean anchorSpawn;
        private final boolean missingRespawnBlock;
        private final PlayerRespawnEvent.RespawnReason respawnReason;

        public FakeCanvasRespawnAsyncEvent(
                Player player,
                Location respawnLocation,
                boolean bedSpawn,
                boolean anchorSpawn,
                boolean missingRespawnBlock,
                PlayerRespawnEvent.RespawnReason respawnReason
        ) {
            super(player);
            this.respawnLocation = respawnLocation;
            this.bedSpawn = bedSpawn;
            this.anchorSpawn = anchorSpawn;
            this.missingRespawnBlock = missingRespawnBlock;
            this.respawnReason = respawnReason;
        }

        public Location getRespawnLocation() {
            return respawnLocation.clone();
        }

        public void setRespawnLocation(Location respawnLocation) {
            this.respawnLocation = respawnLocation.clone();
        }

        public boolean isBedSpawn() {
            return bedSpawn;
        }

        public boolean isAnchorSpawn() {
            return anchorSpawn;
        }

        public boolean isMissingRespawnBlock() {
            return missingRespawnBlock;
        }

        public PlayerRespawnEvent.RespawnReason getRespawnReason() {
            return respawnReason;
        }

        @Override
        public HandlerList getHandlers() {
            return HANDLERS;
        }

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }
    }

    public static class FakeCanvasPostRespawnAsyncEvent extends PlayerEvent {
        private static final HandlerList HANDLERS = new HandlerList();
        private final Location respawnLocation;
        private final boolean bedSpawn;
        private final boolean anchorSpawn;
        private final boolean missingRespawnBlock;
        private final PlayerRespawnEvent.RespawnReason respawnReason;

        public FakeCanvasPostRespawnAsyncEvent(
                Player player,
                Location respawnLocation,
                boolean bedSpawn,
                boolean anchorSpawn,
                boolean missingRespawnBlock,
                PlayerRespawnEvent.RespawnReason respawnReason
        ) {
            super(player);
            this.respawnLocation = respawnLocation;
            this.bedSpawn = bedSpawn;
            this.anchorSpawn = anchorSpawn;
            this.missingRespawnBlock = missingRespawnBlock;
            this.respawnReason = respawnReason;
        }

        public Location getRespawnLocation() {
            return respawnLocation.clone();
        }

        public boolean isBedSpawn() {
            return bedSpawn;
        }

        public boolean isAnchorSpawn() {
            return anchorSpawn;
        }

        public boolean isMissingRespawnBlock() {
            return missingRespawnBlock;
        }

        public PlayerRespawnEvent.RespawnReason getRespawnReason() {
            return respawnReason;
        }

        @Override
        public HandlerList getHandlers() {
            return HANDLERS;
        }

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }
    }

    /** 模拟现代 Paper 1.20+/26.x 的 PlayerPostRespawnEvent（含 getRespawnLocation + getRespawnedLocation）。 */
    public static class FakePaperPostRespawnEvent extends PlayerEvent {
        private static final HandlerList HANDLERS = new HandlerList();
        private final Location respawnLocation;
        private final boolean bedSpawn;
        private final boolean anchorSpawn;
        private final boolean missingRespawnBlock;
        private final PlayerRespawnEvent.RespawnReason respawnReason;

        public FakePaperPostRespawnEvent(
                Player player,
                Location respawnLocation,
                boolean bedSpawn,
                boolean anchorSpawn,
                boolean missingRespawnBlock,
                PlayerRespawnEvent.RespawnReason respawnReason
        ) {
            super(player);
            this.respawnLocation = respawnLocation;
            this.bedSpawn = bedSpawn;
            this.anchorSpawn = anchorSpawn;
            this.missingRespawnBlock = missingRespawnBlock;
            this.respawnReason = respawnReason;
        }

        public Location getRespawnLocation() {
            return respawnLocation.clone();
        }

        public Location getRespawnedLocation() {
            return respawnLocation.clone();
        }

        public boolean isBedSpawn() {
            return bedSpawn;
        }

        public boolean isAnchorSpawn() {
            return anchorSpawn;
        }

        public boolean isMissingRespawnBlock() {
            return missingRespawnBlock;
        }

        public PlayerRespawnEvent.RespawnReason getRespawnReason() {
            return respawnReason;
        }

        @Override
        public HandlerList getHandlers() {
            return HANDLERS;
        }

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }
    }

    /** 模拟旧版 Paper 1.16–1.19 的 PlayerPostRespawnEvent（仅有 getRespawnedLocation 与 isBedSpawn）。 */
    public static class FakeLegacyPaperPostRespawnEvent extends PlayerEvent {
        private static final HandlerList HANDLERS = new HandlerList();
        private final Location respawnedLocation;
        private final boolean bedSpawn;

        public FakeLegacyPaperPostRespawnEvent(Player player, Location respawnedLocation, boolean bedSpawn) {
            super(player);
            this.respawnedLocation = respawnedLocation;
            this.bedSpawn = bedSpawn;
        }

        public Location getRespawnedLocation() {
            return respawnedLocation.clone();
        }

        public boolean isBedSpawn() {
            return bedSpawn;
        }

        @Override
        public HandlerList getHandlers() {
            return HANDLERS;
        }

        public static HandlerList getHandlerList() {
            return HANDLERS;
        }
    }

    /** 模拟具备 Folia / Paper 26.x getRespawnLocation(boolean) 的玩家接口，验证零区块加载调用。 */
    public interface ModernPaperPlayer extends Player {
        Location getRespawnLocation(boolean loadLocationAndValidate);
        Location getRespawnLocation();
    }

    // ==================== 轻量 Bukkit EventBus 桩（基于真实 HandlerList） ====================

    private static final class EventBusHarness {
        final Plugin plugin;
        final Server server;
        final PluginManager pluginManager;
        final Logger logger;
        final List<Class<? extends Event>> registeredClasses = new ArrayList<Class<? extends Event>>();

        EventBusHarness() {
            this.plugin = mock(Plugin.class);
            this.server = mock(Server.class);
            this.pluginManager = mock(PluginManager.class);
            this.logger = mock(Logger.class);
            when(plugin.getName()).thenReturn("TestPlugin");
            when(plugin.isEnabled()).thenReturn(true);
            when(plugin.getServer()).thenReturn(server);
            when(server.getPluginManager()).thenReturn(pluginManager);

            Answer<Void> registerAnswer = new Answer<Void>() {
                @Override
                @SuppressWarnings("unchecked")
                public Void answer(InvocationOnMock invocation) throws Throwable {
                    Class<? extends Event> eventClass = (Class<? extends Event>) invocation.getArgument(0);
                    Listener listener = (Listener) invocation.getArgument(1);
                    EventPriority priority = (EventPriority) invocation.getArgument(2);
                    EventExecutor executor = (EventExecutor) invocation.getArgument(3);
                    Plugin owner = (Plugin) invocation.getArgument(4);
                    boolean ignoreCancelled = invocation.getArguments().length >= 6
                            && Boolean.TRUE.equals(invocation.getArgument(5));
                    registeredClasses.add(eventClass);
                    HandlerList list = resolveHandlerList(eventClass);
                    list.register(new RegisteredListener(listener, executor, priority, owner, ignoreCancelled));
                    return null;
                }
            };
            doAnswer(registerAnswer).when(pluginManager)
                    .registerEvent(any(), any(), any(), any(), any());
            doAnswer(registerAnswer).when(pluginManager)
                    .registerEvent(any(), any(), any(), any(), any(), anyBoolean());
        }

        void fire(@NotNull Event event) {
            HandlerList handlers = event.getHandlers();
            for (RegisteredListener rl : handlers.getRegisteredListeners()) {
                try {
                    rl.callEvent(event);
                } catch (EventException ex) {
                    throw new RuntimeException(ex);
                }
            }
        }

        private static HandlerList resolveHandlerList(Class<? extends Event> eventClass) throws Exception {
            Method m = eventClass.getMethod("getHandlerList");
            return (HandlerList) m.invoke(null);
        }
    }

    private final List<RespawnServiceImpl> servicesToClose = new ArrayList<RespawnServiceImpl>();

    @AfterEach
    void tearDown() {
        for (RespawnServiceImpl service : servicesToClose) {
            service.unregisterAll();
        }
        servicesToClose.clear();
        HandlerList.unregisterAll();
    }

    private RespawnServiceImpl createService(
            EventBusHarness harness,
            ServerType serverType,
            TestScheduler scheduler,
            Map<String, Class<? extends Event>> classMap,
            AtomicLong clockNanos,
            long duplicateWindowNanos,
            long fallbackTimeoutNanos,
            int maxPolls
    ) {
        RespawnServiceImpl service = new RespawnServiceImpl(
                harness.plugin,
                serverType,
                () -> scheduler,
                harness.logger,
                name -> classMap.get(name),
                clockNanos::get,
                duplicateWindowNanos,
                fallbackTimeoutNanos,
                maxPolls
        );
        servicesToClose.add(service);
        return service;
    }

    private static World mockWorld(String name, World.Environment env) {
        World world = mock(World.class);
        when(world.getName()).thenReturn(name);
        when(world.getEnvironment()).thenReturn(env);
        return world;
    }

    private static Player mockPlayer(UUID uuid, String name, Location currentLoc) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(uuid);
        when(player.getName()).thenReturn(name);
        when(player.isOnline()).thenReturn(true);
        when(player.getLocation()).thenReturn(currentLoc);
        when(player.teleport(any(Location.class))).thenReturn(true);
        return player;
    }

    private static PlayerDeathEvent mockDeathEvent(Player player) {
        PlayerDeathEvent deathEvent = mock(PlayerDeathEvent.class);
        when(deathEvent.getEntity()).thenReturn(player);
        when(deathEvent.getHandlers()).thenReturn(PlayerDeathEvent.getHandlerList());
        return deathEvent;
    }

    // ==================== 1. Paper / Spigot 标准路径 ====================

    @Test
    void paperStandardRespawnModifiesLocationInPlaceAndPostRespawnUsesPaperEvent() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(false);
        Map<String, Class<? extends Event>> classes = new HashMap<String, Class<? extends Event>>();
        classes.put(RespawnEventReflector.PAPER_POST_RESPAWN_EVENT, FakePaperPostRespawnEvent.class);

        RespawnServiceImpl service = createService(
                harness, ServerType.PAPER, scheduler, classes,
                new AtomicLong(1_000_000L), TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);
        assertEquals(RespawnServiceImpl.Mode.STANDARD, service.getMode());

        World world = mockWorld("world", World.Environment.NORMAL);
        Location initial = new Location(world, 0.5, 64.0, 0.5);
        Location spawnHub = new Location(world, 30.5, 70.0, -10.5, 90.0f, 0.0f);
        Location bedLoc = new Location(world, 12.5, 65.0, 12.5);
        Player player = mockPlayer(UUID.randomUUID(), "Steve", initial);

        AtomicInteger respawnCount = new AtomicInteger();
        AtomicReference<RespawnContext> capturedPost = new AtomicReference<RespawnContext>();

        RespawnSubscription sub1 = service.onRespawn(EventPriority.HIGH, ctx -> {
            respawnCount.incrementAndGet();
            assertTrue(ctx.canModifyRespawnLocation());
            assertFalse(ctx.isFallback());
            assertEquals(PlayerRespawnEvent.RespawnReason.DEATH, ctx.getReason());
            if (!ctx.isBedSpawn() && !ctx.isAnchorSpawn()) {
                ctx.setRespawnLocation(spawnHub);
            }
        });

        RespawnSubscription sub2 = service.onPostRespawn(EventPriority.NORMAL, ctx -> {
            capturedPost.set(ctx);
            assertFalse(ctx.canModifyRespawnLocation());
            assertFalse(ctx.isFallback());
        });

        // 非床重生 -> 原地改坐标到 spawnHub，零 teleportAsync
        PlayerRespawnEvent normalRespawn = new PlayerRespawnEvent(
                player, initial, false, false, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(normalRespawn);
        assertEquals(30.5, normalRespawn.getRespawnLocation().getX(), 1e-6);
        assertEquals(70.0, normalRespawn.getRespawnLocation().getY(), 1e-6);
        assertTrue(scheduler.dispatches(TestScheduler.Scope.TELEPORT).isEmpty());

        // 连续触发第二次（模拟测试不走 PlayerDeathEvent 直接连发），绝不误去重
        PlayerRespawnEvent bedRespawn = new PlayerRespawnEvent(
                player, bedLoc, true, false, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(bedRespawn);
        assertEquals(12.5, bedRespawn.getRespawnLocation().getX(), 1e-6);
        assertEquals(2, respawnCount.get());

        // Paper PlayerPostRespawnEvent 触发
        FakePaperPostRespawnEvent postEvent = new FakePaperPostRespawnEvent(
                player, spawnHub, false, false, true, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(postEvent);
        assertNotNull(capturedPost.get());
        assertEquals(30.5, capturedPost.get().getRespawnLocation().getX(), 1e-6);
        assertTrue(capturedPost.get().isMissingRespawnBlock());
        assertEquals(PlayerRespawnEvent.RespawnReason.DEATH, capturedPost.get().getReason());

        // 注销后不再触发
        sub1.close();
        sub2.close();
        assertFalse(sub1.isActive());
        assertFalse(sub2.isActive());
        harness.fire(new PlayerRespawnEvent(player, initial, false, false, PlayerRespawnEvent.RespawnReason.DEATH));
        assertEquals(2, respawnCount.get());
    }

    @Test
    void legacyPaperPostRespawnEventFallsBackToGetRespawnedLocation() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(false);
        Map<String, Class<? extends Event>> classes = new HashMap<String, Class<? extends Event>>();
        classes.put(RespawnEventReflector.PAPER_POST_RESPAWN_EVENT, FakeLegacyPaperPostRespawnEvent.class);

        RespawnServiceImpl service = createService(
                harness, ServerType.PAPER, scheduler, classes,
                new AtomicLong(0L), TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);

        World world = mockWorld("world", World.Environment.NORMAL);
        Location dest = new Location(world, 100.5, 80.0, -50.5);
        Location extraTeleport = new Location(world, 200.5, 90.0, 200.5);
        Player player = mockPlayer(UUID.randomUUID(), "Alex", dest);

        AtomicReference<Location> seenLoc = new AtomicReference<Location>();
        AtomicBoolean seenBed = new AtomicBoolean(false);
        service.onPostRespawn(ctx -> {
            seenLoc.set(ctx.getRespawnLocation());
            seenBed.set(ctx.isBedSpawn());
            // 在 postRespawn 中调用 setRespawnLocation 自动转为 teleportAsync
            ctx.setRespawnLocation(extraTeleport);
        });

        harness.fire(new FakeLegacyPaperPostRespawnEvent(player, dest, true));
        assertNotNull(seenLoc.get());
        assertEquals(100.5, seenLoc.get().getX(), 1e-6);
        assertTrue(seenBed.get());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.TELEPORT).size());
        verify(player).teleport(org.mockito.ArgumentMatchers.<Location>argThat(loc -> Math.abs(loc.getX() - 200.5) < 1e-6));
    }

    @Test
    void spigotWithoutPaperPostEventDispatchesPostRespawnNextTickWithFinalLocation() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(false);
        RespawnServiceImpl service = createService(
                harness, ServerType.SPIGOT, scheduler, Collections.<String, Class<? extends Event>>emptyMap(),
                new AtomicLong(0L), TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);
        assertEquals(RespawnServiceImpl.Mode.STANDARD, service.getMode());

        World world = mockWorld("world", World.Environment.NORMAL);
        Location initial = new Location(world, 0.0, 64.0, 0.0);
        Location modified = new Location(world, 55.5, 72.0, 88.5);
        Player player = mockPlayer(UUID.randomUUID(), "SpigotUser", initial);

        List<String> order = new ArrayList<String>();
        AtomicReference<Location> postSeenLoc = new AtomicReference<Location>();

        service.onPostRespawn(EventPriority.NORMAL, ctx -> {
            order.add("post");
            postSeenLoc.set(ctx.getRespawnLocation());
            assertFalse(ctx.canModifyRespawnLocation());
            assertFalse(ctx.isFallback());
        });
        service.onRespawn(EventPriority.HIGH, ctx -> {
            order.add("respawn");
            ctx.setRespawnLocation(modified);
        });

        PlayerRespawnEvent event = new PlayerRespawnEvent(
                player, initial, false, false, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(event);

        // 尚未到下一 tick，仅执行了 respawn
        assertEquals(Collections.singletonList("respawn"), order);
        assertEquals(55.5, event.getRespawnLocation().getX(), 1e-6);

        // 推进 1 tick -> postRespawn 在实体线程执行并读到最终重生点
        scheduler.tick(1);
        assertEquals(Arrays.asList("respawn", "post"), order);
        assertNotNull(postSeenLoc.get());
        assertEquals(55.5, postSeenLoc.get().getX(), 1e-6);
    }

    // ==================== 2. Canvas 动态异步事件路径 + 实体线程安全 + 去重 ====================

    @Test
    void canvasAsyncEventsModifyLocationInPlaceEnforceEntityThreadAndDeduplicatePerDeathEpoch() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(true).ownedByCurrentRegion(false);
        AtomicLong clock = new AtomicLong(10_000_000L);
        Map<String, Class<? extends Event>> classes = new HashMap<String, Class<? extends Event>>();
        classes.put(RespawnEventReflector.CANVAS_RESPAWN_EVENT, FakeCanvasRespawnAsyncEvent.class);
        classes.put(RespawnEventReflector.CANVAS_POST_RESPAWN_EVENT, FakeCanvasPostRespawnAsyncEvent.class);

        RespawnServiceImpl service = createService(
                harness, ServerType.CANVAS, scheduler, classes,
                clock, TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);
        assertEquals(RespawnServiceImpl.Mode.CANVAS, service.getMode());

        World world = mockWorld("world", World.Environment.NORMAL);
        Location initial = new Location(world, 0.5, 64.0, 0.5);
        Location lowTarget = new Location(world, 10.5, 65.0, 10.5);
        Location highTarget = new Location(world, 88.5, 90.0, -44.5);
        Player player = mockPlayer(UUID.randomUUID(), "CanvasHero", initial);

        List<String> order = new ArrayList<String>();
        AtomicInteger postCalls = new AtomicInteger();
        AtomicBoolean sawMissingBlock = new AtomicBoolean(false);

        RespawnSubscription subLow = service.onRespawn(EventPriority.LOW, ctx -> {
            order.add("low");
            assertTrue(ctx.canModifyRespawnLocation());
            assertFalse(ctx.isFallback());
            assertTrue(ctx.isMissingRespawnBlock());
            sawMissingBlock.set(ctx.isMissingRespawnBlock());
            ctx.setRespawnLocation(lowTarget);
        });
        RespawnSubscription subHigh = service.onRespawn(EventPriority.HIGH, ctx -> {
            order.add("high");
            // 应能看到 LOW 阶段改过的位置
            assertEquals(10.5, ctx.getRespawnLocation().getX(), 1e-6);
            ctx.setRespawnLocation(highTarget);
        });
        RespawnSubscription subPost = service.onPostRespawn(EventPriority.NORMAL, ctx -> {
            postCalls.incrementAndGet();
            assertFalse(ctx.canModifyRespawnLocation());
            assertEquals(PlayerRespawnEvent.RespawnReason.DEATH, ctx.getReason());
        });

        assertTrue(service.isTrackerAttached());
        assertTrue(harness.registeredClasses.contains(FakeCanvasRespawnAsyncEvent.class));
        assertTrue(harness.registeredClasses.contains(FakeCanvasPostRespawnAsyncEvent.class));
        assertFalse(harness.registeredClasses.contains(PlayerRespawnEvent.class));

        // 死亡周期 #1
        harness.fire(mockDeathEvent(player));

        // Canvas 异步重生事件 #1：同一事件实例经过 LOW 与 HIGH 均正常执行
        FakeCanvasRespawnAsyncEvent asyncRespawn1 = new FakeCanvasRespawnAsyncEvent(
                player, initial, false, false, true, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(asyncRespawn1);
        assertEquals(Arrays.asList("low", "high"), order);
        assertTrue(sawMissingBlock.get());
        assertEquals(88.5, asyncRespawn1.getRespawnLocation().getX(), 1e-6);
        assertTrue(scheduler.dispatches(TestScheduler.Scope.TELEPORT).isEmpty());

        // 同一次死亡周期内异常重复派发第二个 PlayerRespawnAsyncEvent -> 必须被去重拦截
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(50));
        FakeCanvasRespawnAsyncEvent duplicateRespawn = new FakeCanvasRespawnAsyncEvent(
                player, initial, false, false, true, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(duplicateRespawn);
        assertEquals(Arrays.asList("low", "high"), order);

        // Canvas 异步重生后事件 #1（ownedByCurrentRegion=false -> 自动派发到 Scope.ENTITY）
        FakeCanvasPostRespawnAsyncEvent asyncPost1 = new FakeCanvasPostRespawnAsyncEvent(
                player, highTarget, false, false, true, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(asyncPost1);
        assertEquals(1, postCalls.get());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.ENTITY).size());

        // 同一次死亡周期重复第二个 PlayerPostRespawnAsyncEvent -> 必须被去重拦截
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(50));
        harness.fire(new FakeCanvasPostRespawnAsyncEvent(
                player, highTarget, false, false, true, PlayerRespawnEvent.RespawnReason.DEATH));
        assertEquals(1, postCalls.get());

        // 非死亡重生（END_PORTAL）不受上一个死亡周期去重影响
        FakeCanvasRespawnAsyncEvent endPortalRespawn = new FakeCanvasRespawnAsyncEvent(
                player, initial, false, false, true, PlayerRespawnEvent.RespawnReason.END_PORTAL);
        harness.fire(endPortalRespawn);
        assertEquals(Arrays.asList("low", "high", "low", "high"), order);

        // 死亡周期 #2 -> 全新 epoch，正常触发
        harness.fire(mockDeathEvent(player));
        FakeCanvasRespawnAsyncEvent asyncRespawn2 = new FakeCanvasRespawnAsyncEvent(
                player, initial, false, false, true, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(asyncRespawn2);
        assertEquals(6, order.size());

        // 全部退订后自动卸载内部 tracker 且清理死亡周期
        subLow.close();
        subHigh.close();
        subPost.close();
        assertFalse(service.isTrackerAttached());
        assertEquals(0, service.getActiveDeathCycleCount());
    }

    // ==================== 3. 原版 Folia 兜底轮询与防重入 ====================

    @Test
    void foliaFallbackDetectsRevivalTeleportsAndDispatchesPostRespawnAndBlocksLateNativeEvent() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(true).ownedByCurrentRegion(true);
        AtomicLong clock = new AtomicLong(1_000_000L);
        Map<String, Class<? extends Event>> classes = new HashMap<String, Class<? extends Event>>();
        classes.put(RespawnEventReflector.PAPER_POST_RESPAWN_EVENT, FakePaperPostRespawnEvent.class);

        RespawnServiceImpl service = createService(
                harness, ServerType.FOLIA, scheduler, classes,
                clock, TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);
        assertEquals(RespawnServiceImpl.Mode.FOLIA, service.getMode());

        World world = mockWorld("world", World.Environment.NORMAL);
        Location worldSpawn = new Location(world, 0.5, 64.0, 0.5);
        Location hubSpawn = new Location(world, 120.5, 75.0, -30.5);
        AtomicBoolean dead = new AtomicBoolean(true);
        AtomicReference<Double> health = new AtomicReference<Double>(0.0D);

        Player player = mockPlayer(UUID.randomUUID(), "FoliaPlayer", worldSpawn);
        when(player.isDead()).thenAnswer(inv -> dead.get());
        when(player.getHealth()).thenAnswer(inv -> health.get());

        List<String> events = new ArrayList<String>();
        AtomicReference<Location> postSeenLoc = new AtomicReference<Location>();

        service.onRespawn(EventPriority.LOW, ctx -> {
            events.add("respawn-low");
            assertTrue(ctx.isFallback());
            assertFalse(ctx.canModifyRespawnLocation());
            assertFalse(ctx.isBedSpawn());
            assertFalse(ctx.isAnchorSpawn());
            assertEquals(PlayerRespawnEvent.RespawnReason.DEATH, ctx.getReason());
            ctx.setRespawnLocation(new Location(world, 1.0, 64.0, 1.0));
        });
        service.onRespawn(EventPriority.HIGH, ctx -> {
            events.add("respawn-high");
            assertEquals(1.0, ctx.getRespawnLocation().getX(), 1e-6);
            ctx.setRespawnLocation(hubSpawn);
        });
        service.onPostRespawn(EventPriority.NORMAL, ctx -> {
            events.add("post");
            assertTrue(ctx.isFallback());
            postSeenLoc.set(ctx.getRespawnLocation());
        });

        // 1. 死亡触发轮询任务
        harness.fire(mockDeathEvent(player));
        assertEquals(1, scheduler.pendingTaskCount());

        // 2. 仍处于死亡界面时轮询不触发
        scheduler.tick(10);
        assertTrue(events.isEmpty());
        assertEquals(1, scheduler.pendingTaskCount());

        // 3. 玩家点击重生但原版 Folia 跳过原生事件 -> 轮询检测到复活
        dead.set(false);
        health.set(20.0D);
        scheduler.tick(5);

        assertEquals(Arrays.asList("respawn-low", "respawn-high", "post"), events);
        // 仅按最终最高优先级坐标执行一次 teleportAsync
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.TELEPORT).size());
        verify(player, times(1)).teleport(org.mockito.ArgumentMatchers.<Location>argThat(loc -> Math.abs(loc.getX() - 120.5) < 1e-6));
        assertNotNull(postSeenLoc.get());
        assertEquals(120.5, postSeenLoc.get().getX(), 1e-6);
        // 轮询任务已自动取消
        assertEquals(0, scheduler.pendingTaskCount());

        // 4. 迟到的原生 PlayerRespawnEvent / PlayerPostRespawnEvent 必须被去重拦截，零双触发
        clock.addAndGet(TimeUnit.MILLISECONDS.toNanos(100));
        harness.fire(new PlayerRespawnEvent(player, worldSpawn, false, false, PlayerRespawnEvent.RespawnReason.DEATH));
        harness.fire(new FakePaperPostRespawnEvent(player, worldSpawn, false, false, false, PlayerRespawnEvent.RespawnReason.DEATH));
        assertEquals(Arrays.asList("respawn-low", "respawn-high", "post"), events);
    }

    @Test
    void foliaNativeRespawnCancelsPollingAndPreventsDoubleTrigger() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(true).ownedByCurrentRegion(true);
        Map<String, Class<? extends Event>> classes = new HashMap<String, Class<? extends Event>>();
        classes.put(RespawnEventReflector.PAPER_POST_RESPAWN_EVENT, FakePaperPostRespawnEvent.class);

        RespawnServiceImpl service = createService(
                harness, ServerType.FOLIA, scheduler, classes,
                new AtomicLong(1_000_000L), TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);

        World world = mockWorld("world", World.Environment.NORMAL);
        Location initial = new Location(world, 0.5, 64.0, 0.5);
        Location hub = new Location(world, 66.5, 80.0, 66.5);
        Player player = mockPlayer(UUID.randomUUID(), "FoliaNative", initial);
        when(player.isDead()).thenReturn(false);
        when(player.getHealth()).thenReturn(20.0D);

        AtomicInteger respawnHits = new AtomicInteger();
        AtomicInteger postHits = new AtomicInteger();
        service.onRespawn(EventPriority.HIGH, ctx -> {
            respawnHits.incrementAndGet();
            assertFalse(ctx.isFallback());
            assertTrue(ctx.canModifyRespawnLocation());
            ctx.setRespawnLocation(hub);
        });
        service.onPostRespawn(ctx -> {
            postHits.incrementAndGet();
            assertFalse(ctx.isFallback());
        });

        harness.fire(mockDeathEvent(player));
        assertEquals(1, scheduler.pendingTaskCount());

        // 原生事件正常到达 -> 立即取消兜底轮询
        PlayerRespawnEvent nativeEvent = new PlayerRespawnEvent(
                player, initial, false, false, PlayerRespawnEvent.RespawnReason.DEATH);
        harness.fire(nativeEvent);
        assertEquals(66.5, nativeEvent.getRespawnLocation().getX(), 1e-6);
        assertEquals(0, scheduler.pendingTaskCount());
        assertEquals(1, respawnHits.get());

        // 推进时钟不会再触发兜底
        scheduler.tick(20);
        assertEquals(1, respawnHits.get());

        // 原生 PostRespawn 正常触发一次
        harness.fire(new FakePaperPostRespawnEvent(player, hub, false, false, false, PlayerRespawnEvent.RespawnReason.DEATH));
        assertEquals(1, postHits.get());
    }

    @Test
    void foliaFallbackDetectsBedAnchorAndMissingRespawnBlockWithoutSyncChunkLoad() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(true).ownedByCurrentRegion(true);
        RespawnServiceImpl service = createService(
                harness, ServerType.FOLIA, scheduler, Collections.<String, Class<? extends Event>>emptyMap(),
                new AtomicLong(0L), TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);

        World overworld = mockWorld("world", World.Environment.NORMAL);
        World nether = mockWorld("world_nether", World.Environment.NETHER);

        Block bedBlock = mock(Block.class);
        when(bedBlock.getType()).thenReturn(Material.RED_BED);
        when(overworld.getBlockAt(100, 64, 100)).thenReturn(bedBlock);

        Block anchorBlock = mock(Block.class);
        when(anchorBlock.getType()).thenReturn(Material.RESPAWN_ANCHOR);
        when(nether.getBlockAt(50, 70, 50)).thenReturn(anchorBlock);

        // A. 床重生：验证调用 getRespawnLocation(false) 而绝不调用带加载区块的无参 getRespawnLocation()
        Location bedLoc = new Location(overworld, 100.0, 64.0, 100.0);
        ModernPaperPlayer bedPlayer = mock(ModernPaperPlayer.class);
        when(bedPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(bedPlayer.getName()).thenReturn("BedPlayer");
        when(bedPlayer.isOnline()).thenReturn(true);
        when(bedPlayer.getLocation()).thenReturn(new Location(overworld, 101.5, 64.0, 100.5));
        when(bedPlayer.getRespawnLocation(false)).thenReturn(bedLoc);
        when(bedPlayer.getRespawnLocation()).thenThrow(new AssertionError("Must not call chunk-loading getRespawnLocation()"));
        when(bedPlayer.isDead()).thenReturn(false);
        when(bedPlayer.getHealth()).thenReturn(20.0D);

        // B. 重生锚重生
        Location anchorLoc = new Location(nether, 50.0, 70.0, 50.0);
        ModernPaperPlayer anchorPlayer = mock(ModernPaperPlayer.class);
        when(anchorPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(anchorPlayer.getName()).thenReturn("AnchorPlayer");
        when(anchorPlayer.isOnline()).thenReturn(true);
        when(anchorPlayer.getLocation()).thenReturn(new Location(nether, 51.5, 70.0, 50.5));
        when(anchorPlayer.getRespawnLocation(false)).thenReturn(anchorLoc);
        when(anchorPlayer.isDead()).thenReturn(false);
        when(anchorPlayer.getHealth()).thenReturn(20.0D);

        // C. 死亡前有床、复活后床被破坏（绑定点变 null）-> isMissingRespawnBlock = true
        AtomicReference<Location> brokenBedRef = new AtomicReference<Location>(bedLoc);
        ModernPaperPlayer missingPlayer = mock(ModernPaperPlayer.class);
        when(missingPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        when(missingPlayer.getName()).thenReturn("MissingBedPlayer");
        when(missingPlayer.isOnline()).thenReturn(true);
        when(missingPlayer.getLocation()).thenReturn(new Location(overworld, 0.5, 64.0, 0.5));
        when(missingPlayer.getRespawnLocation(false)).thenAnswer(inv -> brokenBedRef.get());
        when(missingPlayer.isDead()).thenReturn(false);
        when(missingPlayer.getHealth()).thenReturn(20.0D);

        Map<String, RespawnContext> captured = new HashMap<String, RespawnContext>();
        service.onRespawn(ctx -> captured.put(ctx.getPlayer().getName(), ctx));

        harness.fire(mockDeathEvent(bedPlayer));
        harness.fire(mockDeathEvent(anchorPlayer));
        harness.fire(mockDeathEvent(missingPlayer));
        // 死亡后床被拆掉
        brokenBedRef.set(null);

        scheduler.tick(5);

        RespawnContext bedCtx = captured.get("BedPlayer");
        assertNotNull(bedCtx);
        assertTrue(bedCtx.isBedSpawn());
        assertFalse(bedCtx.isAnchorSpawn());
        assertFalse(bedCtx.isMissingRespawnBlock());
        verify(bedPlayer, atLeastOnce()).getRespawnLocation(false);

        RespawnContext anchorCtx = captured.get("AnchorPlayer");
        assertNotNull(anchorCtx);
        assertFalse(anchorCtx.isBedSpawn());
        assertTrue(anchorCtx.isAnchorSpawn());
        assertFalse(anchorCtx.isMissingRespawnBlock());

        RespawnContext missingCtx = captured.get("MissingBedPlayer");
        assertNotNull(missingCtx);
        assertFalse(missingCtx.isBedSpawn());
        assertFalse(missingCtx.isAnchorSpawn());
        assertTrue(missingCtx.isMissingRespawnBlock());
    }

    @Test
    void foliaFallbackCancelsOnQuitAndTimeoutWithZeroLeaks() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(true).ownedByCurrentRegion(true);
        AtomicLong clock = new AtomicLong(0L);
        RespawnServiceImpl service = createService(
                harness, ServerType.FOLIA, scheduler, Collections.<String, Class<? extends Event>>emptyMap(),
                clock, TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 4);

        World world = mockWorld("world", World.Environment.NORMAL);
        Location loc = new Location(world, 0.5, 64.0, 0.5);

        Player quitter = mockPlayer(UUID.randomUUID(), "Quitter", loc);
        when(quitter.isDead()).thenReturn(true);
        when(quitter.getHealth()).thenReturn(0.0D);

        Player afkDead = mockPlayer(UUID.randomUUID(), "AfkDead", loc);
        when(afkDead.isDead()).thenReturn(true);
        when(afkDead.getHealth()).thenReturn(0.0D);

        AtomicInteger triggers = new AtomicInteger();
        service.onRespawn(ctx -> triggers.incrementAndGet());

        harness.fire(mockDeathEvent(quitter));
        harness.fire(mockDeathEvent(afkDead));
        assertEquals(2, scheduler.pendingTaskCount());
        assertEquals(2, service.getActiveDeathCycleCount());

        // 1. 离线立即取消任务并释放状态
        harness.fire(new PlayerQuitEvent(quitter, "bye"));
        assertEquals(1, scheduler.pendingTaskCount());
        assertEquals(1, service.getActiveDeathCycleCount());

        // 2. 超过 maxFallbackPolls（4 次轮询，每次 5 tick）后自动取消释放，零泄漏
        scheduler.tick(30);
        assertEquals(0, scheduler.pendingTaskCount());
        assertEquals(0, service.getActiveDeathCycleCount());
        assertEquals(0, triggers.get());
    }

    @Test
    void validatesNullLocationsAndIsolatesHandlerExceptions() {
        EventBusHarness harness = new EventBusHarness();
        TestScheduler scheduler = TestScheduler.immediate().folia(false);
        RespawnServiceImpl service = createService(
                harness, ServerType.SPIGOT, scheduler, Collections.<String, Class<? extends Event>>emptyMap(),
                new AtomicLong(0L), TimeUnit.SECONDS.toNanos(5), TimeUnit.MINUTES.toNanos(30), 7200);

        World world = mockWorld("world", World.Environment.NORMAL);
        Location initial = new Location(world, 0.0, 64.0, 0.0);
        Player player = mockPlayer(UUID.randomUUID(), "SafePlayer", initial);

        AtomicBoolean secondRan = new AtomicBoolean(false);
        service.onRespawn(EventPriority.LOW, ctx -> {
            assertThrows(IllegalArgumentException.class, () -> ctx.setRespawnLocation(null));
            assertThrows(IllegalArgumentException.class, () -> ctx.setRespawnLocation(new Location(null, 1, 2, 3)));
            throw new RuntimeException("handler boom");
        });
        service.onRespawn(EventPriority.HIGH, ctx -> secondRan.set(true));

        harness.fire(new PlayerRespawnEvent(player, initial, false, false, PlayerRespawnEvent.RespawnReason.DEATH));
        assertTrue(secondRan.get());
        verify(harness.logger).error(any(Throwable.class), anyString(), any(), any(), any());
    }
}
