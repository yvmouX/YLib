package cn.yvmou.ylib.scheduler;

import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class SpigotSchedulerTest {

    @Test
    void entityTimerCancelsAndInvokesRetiredOnceWhenPlayerGoesOffline() {
        Plugin plugin = mock(Plugin.class);
        BukkitScheduler bukkit = mock(BukkitScheduler.class);
        BukkitTask rawTask = mock(BukkitTask.class);
        Player player = mock(Player.class);

        AtomicBoolean online = new AtomicBoolean(true);
        when(player.isOnline()).thenAnswer(inv -> online.get());
        // 玩家在重生界面（死亡但仍在线）不应视作退役
        when(player.isDead()).thenReturn(true);
        when(bukkit.runTaskTimer(eq(plugin), any(Runnable.class), eq(1L), eq(5L))).thenReturn(rawTask);

        SpigotScheduler scheduler = new SpigotScheduler(plugin, bukkit);
        AtomicInteger runs = new AtomicInteger();
        AtomicInteger retiredCalls = new AtomicInteger();

        UniversalTask task = scheduler.runTimer(player, runs::incrementAndGet, 0L, retiredCalls::incrementAndGet, 5L);
        assertFalse(task.isCancelled());
        assertEquals(UniversalTask.TaskType.REPEATING, task.getType());

        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(bukkit).runTaskTimer(eq(plugin), captor.capture(), eq(1L), eq(5L));

        captor.getValue().run();
        assertEquals(1, runs.get());
        assertEquals(0, retiredCalls.get());

        // 玩家离线后：自动取消并只回调一次 retired
        online.set(false);
        captor.getValue().run();
        captor.getValue().run();
        assertEquals(1, runs.get());
        assertEquals(1, retiredCalls.get());
        verify(rawTask, atLeastOnce()).cancel();
    }

    @Test
    void nonPlayerEntityValidityAndImmediateRejectionWhenAlreadyRetired() {
        Plugin plugin = mock(Plugin.class);
        BukkitScheduler bukkit = mock(BukkitScheduler.class);
        BukkitTask rawTask = mock(BukkitTask.class);
        Entity entity = mock(Entity.class);

        AtomicBoolean valid = new AtomicBoolean(true);
        when(entity.isDead()).thenAnswer(inv -> !valid.get());
        when(entity.isValid()).thenAnswer(inv -> valid.get());
        when(bukkit.runTaskLater(eq(plugin), any(Runnable.class), eq(10L))).thenReturn(rawTask);

        SpigotScheduler scheduler = new SpigotScheduler(plugin, bukkit);
        AtomicInteger runs = new AtomicInteger();

        scheduler.runLater(entity, runs::incrementAndGet, 10L);
        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(bukkit).runTaskLater(eq(plugin), captor.capture(), eq(10L));

        // 延迟到期前实体失效：跳过执行
        valid.set(false);
        captor.getValue().run();
        assertEquals(0, runs.get());

        // 已退役实体直接返回已取消句柄，不向 BukkitScheduler 提交新任务
        UniversalTask rejectedTask = scheduler.runTask(entity, runs::incrementAndGet);
        UniversalTask rejectedTimer = scheduler.runTimer(entity, runs::incrementAndGet, 1L, runs::incrementAndGet, 5L);
        assertTrue(rejectedTask.isCancelled());
        assertTrue(rejectedTimer.isCancelled());
        assertSame(plugin, rejectedTimer.getOwningPlugin());
        assertEquals(UniversalTask.TaskType.REPEATING, rejectedTimer.getType());
        verify(bukkit, never()).runTask(any(), any(Runnable.class));
        verify(bukkit, never()).runTaskTimer(any(), any(Runnable.class), anyLong(), anyLong());
    }
}
