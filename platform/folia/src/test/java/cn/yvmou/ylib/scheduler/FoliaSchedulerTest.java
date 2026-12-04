package cn.yvmou.ylib.scheduler;

import io.papermc.paper.threadedregions.scheduler.AsyncScheduler;
import io.papermc.paper.threadedregions.scheduler.EntityScheduler;
import io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler;
import io.papermc.paper.threadedregions.scheduler.RegionScheduler;
import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;

import java.util.concurrent.CompletableFuture;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class FoliaSchedulerTest {

    @Test
    void handlesNullScheduledTaskFromRetiredEntityWithoutNpe() {
        Plugin plugin = mock(Plugin.class);
        GlobalRegionScheduler global = mock(GlobalRegionScheduler.class);
        RegionScheduler region = mock(RegionScheduler.class);
        AsyncScheduler async = mock(AsyncScheduler.class);
        Entity entity = mock(Entity.class);
        EntityScheduler entityScheduler = mock(EntityScheduler.class);

        when(entity.getScheduler()).thenReturn(entityScheduler);
        when(entityScheduler.run(eq(plugin), any(), isNull())).thenReturn(null);
        when(entityScheduler.runDelayed(eq(plugin), any(), isNull(), anyLong())).thenReturn(null);
        when(entityScheduler.runAtFixedRate(eq(plugin), any(), any(), anyLong(), anyLong())).thenReturn(null);

        FoliaScheduler scheduler = new FoliaScheduler(plugin, global, region, async);

        UniversalTask t1 = scheduler.runTask(entity, () -> {});
        UniversalTask t2 = scheduler.runLater(entity, () -> {}, 5L);
        UniversalTask t3 = scheduler.runTimer(entity, () -> {}, 1L, () -> {}, 10L);

        for (UniversalTask t : new UniversalTask[]{t1, t2, t3}) {
            assertNotNull(t);
            assertTrue(t.isCancelled());
            assertFalse(t.isCurrentlyRunning());
            assertSame(plugin, t.getOwningPlugin());
            assertDoesNotThrow(t::cancel);
            assertDoesNotThrow(() -> scheduler.cancelTask(t));
        }
        assertEquals(UniversalTask.TaskType.SYNC, t1.getType());
        assertEquals(UniversalTask.TaskType.SYNC, t2.getType());
        assertEquals(UniversalTask.TaskType.REPEATING, t3.getType());

        // null entity 也不抛 NPE
        UniversalTask tNull = scheduler.runTimer((Entity) null, () -> {}, 1L, null, 5L);
        assertTrue(tNull.isCancelled());
        assertEquals(UniversalTask.TaskType.REPEATING, tNull.getType());
    }

    @Test
    void delegatesNormallyForActiveScheduledTask() {
        Plugin plugin = mock(Plugin.class);
        ScheduledTask raw = mock(ScheduledTask.class);
        when(raw.getOwningPlugin()).thenReturn(plugin);
        when(raw.isCancelled()).thenReturn(false);
        when(raw.isRepeatingTask()).thenReturn(true);
        when(raw.getExecutionState()).thenReturn(ScheduledTask.ExecutionState.RUNNING);

        FoliaTask task = new FoliaTask(raw, plugin, false, true);
        assertSame(plugin, task.getOwningPlugin());
        assertFalse(task.isCancelled());
        assertTrue(task.isCurrentlyRunning());
        assertEquals(UniversalTask.TaskType.REPEATING, task.getType());

        task.cancel();
        verify(raw).cancel();

        // 直接构造 null 异步任务
        FoliaTask nullAsync = new FoliaTask(null, true);
        assertTrue(nullAsync.isCancelled());
        assertFalse(nullAsync.isCurrentlyRunning());
        assertEquals(UniversalTask.TaskType.ASYNC, nullAsync.getType());
        assertDoesNotThrow(nullAsync::cancel);
    }

    @Test
    void teleportAsyncDelegatesAndReturnsFuture() {
        Plugin plugin = mock(Plugin.class);
        GlobalRegionScheduler global = mock(GlobalRegionScheduler.class);
        RegionScheduler region = mock(RegionScheduler.class);
        AsyncScheduler async = mock(AsyncScheduler.class);
        Entity entity = mock(Entity.class);
        Location loc = mock(Location.class);

        CompletableFuture<Boolean> expected = CompletableFuture.completedFuture(Boolean.TRUE);
        when(entity.teleportAsync(loc)).thenReturn(expected);

        FoliaScheduler scheduler = new FoliaScheduler(plugin, global, region, async);
        assertSame(expected, scheduler.teleportAsync(entity, loc));
        assertEquals(Boolean.FALSE, scheduler.teleportAsync(null, loc).join());
    }
}
