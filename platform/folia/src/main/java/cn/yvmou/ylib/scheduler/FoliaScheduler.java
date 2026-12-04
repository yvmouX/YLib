package cn.yvmou.ylib.scheduler;

import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

/**
 * Folia调度器管理器实现
 *
 * @author yvmoux
 * @since 1.0.0
 */
public class FoliaScheduler implements UniversalScheduler {

    private final Plugin plugin;
    private final io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler globalRegionScheduler;
    private final io.papermc.paper.threadedregions.scheduler.RegionScheduler regionScheduler;
    private final io.papermc.paper.threadedregions.scheduler.AsyncScheduler asyncScheduler;

    /**
     * 构造函数
     * @param plugin 插件实例
     */
    public FoliaScheduler(Plugin plugin) {
        this(plugin, Bukkit.getGlobalRegionScheduler(), Bukkit.getRegionScheduler(), Bukkit.getAsyncScheduler());
    }

    FoliaScheduler(
            Plugin plugin,
            io.papermc.paper.threadedregions.scheduler.GlobalRegionScheduler globalRegionScheduler,
            io.papermc.paper.threadedregions.scheduler.RegionScheduler regionScheduler,
            io.papermc.paper.threadedregions.scheduler.AsyncScheduler asyncScheduler
    ) {
        this.plugin = plugin;
        this.globalRegionScheduler = globalRegionScheduler;
        this.regionScheduler = regionScheduler;
        this.asyncScheduler = asyncScheduler;
    }

    @Override
    public boolean isFolia() {
        return true;
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull Location location) {
        return Bukkit.isOwnedByCurrentRegion(location);
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull World world, int chunkX, int chunkZ) {
        return Bukkit.isOwnedByCurrentRegion(world, chunkX, chunkZ);
    }

    @Override
    public boolean isGlobalTickThread() {
        return Bukkit.isGlobalTickThread();
    }


    @Override
    public UniversalTask runTask(@NotNull Runnable runnable) {
        return new FoliaTask(globalRegionScheduler.run(plugin, task -> runnable.run()), false);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, @NotNull Runnable runnable) {
        return new FoliaTask(globalRegionScheduler.run(plugin, task -> runnable.run()), false);
    }

    @Override
    public UniversalTask runTask(Location location, @NotNull Runnable runnable) {
        return new FoliaTask(regionScheduler.run(plugin, location, task -> runnable.run()), false);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Location location, @NotNull Runnable runnable) {
        return new FoliaTask(regionScheduler.run(plugin, location, task -> runnable.run()), false);
    }

    @Override
    public UniversalTask runTask(Entity entity, @NotNull Runnable runnable) {
        return runTask(plugin, entity, runnable);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Entity entity, @NotNull Runnable runnable) {
        if (entity == null) {
            return new FoliaTask(null, plugin, false, false);
        }
        return new FoliaTask(entity.getScheduler().run(plugin, task -> runnable.run(), null), plugin, false, false);
    }

    @Override
    public UniversalTask runLater(@NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new FoliaTask(globalRegionScheduler.runDelayed(plugin, task -> runnable.run(), delay), false);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new FoliaTask(globalRegionScheduler.runDelayed(plugin, task -> runnable.run(), delay), false);
    }

    @Override
    public UniversalTask runLater(Location location, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new FoliaTask(regionScheduler.runDelayed(plugin, location, task -> runnable.run(), delay), false);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Location location, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new FoliaTask(regionScheduler.runDelayed(plugin, location, task -> runnable.run(), delay), false);
    }

    @Override
    public UniversalTask runLater(Entity entity, @NotNull Runnable runnable, long delay) {
        return runLater(plugin, entity, runnable, delay);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        if (entity == null) {
            return new FoliaTask(null, plugin, false, false);
        }
        return new FoliaTask(entity.getScheduler().runDelayed(plugin, task -> runnable.run(), null, delay), plugin, false, false);
    }

    @Override
    public UniversalTask runTimer(@NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new FoliaTask(globalRegionScheduler.runAtFixedRate(plugin, task -> runnable.run(), delay, period), false);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new FoliaTask(globalRegionScheduler.runAtFixedRate(plugin, task -> runnable.run(), delay, period), false);
    }

    @Override
    public UniversalTask runTimer(Location location, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new FoliaTask(regionScheduler.runAtFixedRate(plugin, location, task -> runnable.run(), delay, period), false);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Location location, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new FoliaTask(regionScheduler.runAtFixedRate(plugin, location, task -> runnable.run(), delay, period), false);
    }

    @Override
    public UniversalTask runTimer(Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        return runTimer(plugin, entity, runnable, delay, retired, period);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        if (entity == null) {
            return new FoliaTask(null, plugin, false, true);
        }
        return new FoliaTask(entity.getScheduler().runAtFixedRate(plugin, task -> runnable.run(), retired, delay, period), plugin, false, true);
    }

    @Override
    public UniversalTask runAsync(@NotNull Runnable runnable) {
        return new FoliaTask(asyncScheduler.runNow(plugin, task -> runnable.run()), true);
    }

    @Override
    public UniversalTask runAsync(Plugin plugin, @NotNull Runnable runnable) {
        return new FoliaTask(asyncScheduler.runNow(plugin, task -> runnable.run()), true);
    }

    @Override
    public UniversalTask runLaterAsync(@NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new FoliaTask(asyncScheduler.runDelayed(plugin, task -> runnable.run(), delay * 50L, java.util.concurrent.TimeUnit.MILLISECONDS), true);
    }

    @Override
    public UniversalTask runLaterAsync(Plugin plugin, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new FoliaTask(asyncScheduler.runDelayed(plugin, task -> runnable.run(), delay * 50L, java.util.concurrent.TimeUnit.MILLISECONDS), true);
    }

    @Override
    public UniversalTask runTimerAsync(@NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new FoliaTask(asyncScheduler.runAtFixedRate(plugin, task -> runnable.run(), delay * 50L, period * 50L, java.util.concurrent.TimeUnit.MILLISECONDS), true);
    }

    @Override
    public UniversalTask runTimerAsync(Plugin plugin, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new FoliaTask(asyncScheduler.runAtFixedRate(plugin, task -> runnable.run(), delay * 50L, period * 50L, java.util.concurrent.TimeUnit.MILLISECONDS), true);
    }

    @Override
    public void cancelAllTasks(Plugin plugin) {
        globalRegionScheduler.cancelTasks(plugin);
        asyncScheduler.cancelTasks(plugin);
    }

    @Override
    public void cancelTask(UniversalTask universalTask) {
        if (universalTask instanceof FoliaTask) {
            universalTask.cancel();
        }
    }

    @Override
    @NotNull
    public CompletableFuture<Boolean> teleportAsync(@NotNull Entity entity, @NotNull Location location) {
        if (entity == null || location == null) {
            return CompletableFuture.completedFuture(Boolean.FALSE);
        }
        CompletableFuture<Boolean> future = entity.teleportAsync(location);
        return future != null ? future : CompletableFuture.completedFuture(Boolean.FALSE);
    }
}
