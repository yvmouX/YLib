package cn.yvmou.ylib.scheduler;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class TestSchedulerTest {

    @Test
    void immediateModeRunsInstantTasksInlineAndQueuesDelayedAndRepeating() {
        TestScheduler scheduler = TestScheduler.immediate();
        List<String> events = new ArrayList<String>();

        scheduler.runTask(() -> events.add("global"));
        scheduler.runAsync(() -> events.add("async"));
        scheduler.runLater(() -> events.add("later-3"), 3L);
        UniversalTask timer = scheduler.runTimer(() -> events.add("timer@" + scheduler.currentTick()), 2L, 2L);

        assertEquals(Arrays.asList("global", "async"), events);
        assertEquals(2, scheduler.pendingTaskCount());

        scheduler.tick(1);
        assertEquals(Arrays.asList("global", "async"), events);

        scheduler.tick(1); // tick 2
        assertEquals(Arrays.asList("global", "async", "timer@2"), events);

        scheduler.tick(2); // tick 3 -> later-3, tick 4 -> timer@4
        assertEquals(Arrays.asList("global", "async", "timer@2", "later-3", "timer@4"), events);

        scheduler.cancelTask(timer);
        assertTrue(timer.isCancelled());
        assertEquals(0, scheduler.pendingTaskCount());
        assertEquals(0, scheduler.tick(5));
    }

    @Test
    void manualModeQueuesAllTasksAndRecordsScopes() {
        TestScheduler scheduler = TestScheduler.manual();
        Plugin pluginA = mock(Plugin.class);
        Plugin pluginB = mock(Plugin.class);
        World world = mock(World.class);
        Location loc = new Location(world, 16, 64, 32);
        Player player = mock(Player.class);

        AtomicInteger ran = new AtomicInteger();
        scheduler.runTask(pluginA, ran::incrementAndGet);
        scheduler.runTask(pluginA, loc, ran::incrementAndGet);
        scheduler.runTask(pluginB, player, ran::incrementAndGet);
        scheduler.runAsync(pluginB, ran::incrementAndGet);
        when(player.teleport(loc)).thenReturn(true);
        CompletableFuture<Boolean> tpFuture = scheduler.teleportAsync(player, loc);

        assertEquals(0, ran.get());
        assertFalse(tpFuture.isDone());
        assertEquals(5, scheduler.pendingTaskCount());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.GLOBAL).size());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.LOCATION).size());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.ENTITY).size());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.ASYNC).size());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.TELEPORT).size());
        assertSame(loc, scheduler.dispatches(TestScheduler.Scope.LOCATION).get(0).getLocation());
        assertSame(player, scheduler.dispatches(TestScheduler.Scope.ENTITY).get(0).getEntity());

        // 仅取消 pluginA，pluginB 与 teleport 仍正常执行
        scheduler.cancelAllTasks(pluginA);
        int executed = scheduler.runPending();
        assertEquals(3, executed);
        assertEquals(2, ran.get());
        assertTrue(tpFuture.isDone());
        assertEquals(Boolean.TRUE, tpFuture.join());
        verify(player).teleport(loc);
    }

    @Test
    void teleportAsyncReturnsCompletableFutureResultAndHandlesRetiredEntity() {
        TestScheduler scheduler = TestScheduler.immediate();
        World world = mock(World.class);
        Location loc = new Location(world, 0, 64, 0);
        Player player = mock(Player.class);

        when(player.teleport(loc)).thenReturn(true);
        assertEquals(Boolean.TRUE, scheduler.teleportAsync(player, loc).join());

        when(player.teleport(loc)).thenReturn(false);
        assertEquals(Boolean.FALSE, scheduler.teleportAsync(player, loc).join());

        scheduler.retireEntity(player);
        assertEquals(Boolean.FALSE, scheduler.teleportAsync(player, loc).join());
    }

    @Test
    void retiredEntityCancelsTimerAndInvokesRetiredCallbackOnce() {
        TestScheduler scheduler = TestScheduler.immediate();
        Player player = mock(Player.class);
        AtomicInteger ticks = new AtomicInteger();
        AtomicInteger retiredCalls = new AtomicInteger();

        UniversalTask task = scheduler.runTimer(player, ticks::incrementAndGet, 1L, retiredCalls::incrementAndGet, 1L);
        scheduler.tick(2);
        assertEquals(2, ticks.get());
        assertEquals(0, retiredCalls.get());
        assertFalse(task.isCancelled());

        scheduler.retireEntity(player);
        scheduler.tick(3);
        assertEquals(2, ticks.get());
        assertEquals(1, retiredCalls.get());
        assertTrue(task.isCancelled());
        assertEquals(0, scheduler.pendingTaskCount());

        // 已退役后再提交实体任务：直接返回已取消句柄，不执行
        UniversalTask rejected = scheduler.runTask(player, ticks::incrementAndGet);
        assertTrue(rejected.isCancelled());
        assertEquals(2, ticks.get());
    }

    @Test
    void checkEntityValidityAndPlatformTogglesAndSelfCancelWork() {
        TestScheduler scheduler = TestScheduler.immediate()
                .folia(false)
                .globalTickThread(false)
                .ownedByCurrentRegion(loc -> loc.getBlockX() >= 0)
                .checkEntityValidity(true)
                .executeDelayedImmediately(true);

        World world = mock(World.class);
        assertFalse(scheduler.isFolia());
        assertFalse(scheduler.isGlobalTickThread());
        assertTrue(scheduler.isOwnedByCurrentRegion(new Location(world, 10, 64, 0)));
        assertFalse(scheduler.isOwnedByCurrentRegion(new Location(world, -10, 64, 0)));
        assertTrue(scheduler.isOwnedByCurrentRegion(world, 0, 0));
        assertFalse(scheduler.isOwnedByCurrentRegion(world, -1, 0));

        // executeDelayedImmediately(true): runLater 立即执行
        AtomicInteger delayedRan = new AtomicInteger();
        scheduler.runLater(delayedRan::incrementAndGet, 20L);
        assertEquals(1, delayedRan.get());

        // checkEntityValidity(true): 无效实体拒绝执行
        Entity deadEntity = mock(Entity.class);
        when(deadEntity.isDead()).thenReturn(true);
        when(deadEntity.isValid()).thenReturn(false);
        assertTrue(scheduler.runTask(deadEntity, delayedRan::incrementAndGet).isCancelled());
        assertEquals(1, delayedRan.get());

        // 周期任务自取消 + isCurrentlyRunning 校验
        AtomicReference<UniversalTask> selfRef = new AtomicReference<UniversalTask>();
        AtomicInteger selfRuns = new AtomicInteger();
        UniversalTask repeating = scheduler.runTimer(() -> {
            assertTrue(selfRef.get().isCurrentlyRunning());
            if (selfRuns.incrementAndGet() == 2) {
                selfRef.get().cancel();
            }
        }, 1L, 1L);
        selfRef.set(repeating);

        scheduler.tick(5);
        assertEquals(2, selfRuns.get());
        assertTrue(repeating.isCancelled());
        assertFalse(repeating.isCurrentlyRunning());

        scheduler.reset();
        assertEquals(0L, scheduler.currentTick());
        assertTrue(scheduler.dispatches().isEmpty());
    }
}
