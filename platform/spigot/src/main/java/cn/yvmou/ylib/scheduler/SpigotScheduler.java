package cn.yvmou.ylib.scheduler;

import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/**
 * Spigot 调度器管理器实现（Paper 服务器同样基于 BukkitScheduler，可直接复用）
 *
 * @author yvmoux
 * @since 1.0.0
 */
public class SpigotScheduler implements UniversalScheduler {

    private final Plugin plugin;
    private final BukkitScheduler scheduler;

    /**
     * 构造函数
     * @param plugin 插件实例
     */
    public SpigotScheduler(Plugin plugin) {
        this(plugin, Bukkit.getScheduler());
    }

    SpigotScheduler(Plugin plugin, BukkitScheduler scheduler) {
        this.plugin = plugin;
        this.scheduler = scheduler;
    }

    private static boolean isEntityRetired(@Nullable Entity entity) {
        if (entity == null) {
            return true;
        }
        if (entity instanceof Player) {
            return !((Player) entity).isOnline();
        }
        return entity.isDead() || !entity.isValid();
    }

    @Override
    public boolean isFolia() {
        return false;
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull Location location) {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull World world, int chunkX, int chunkZ) {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public boolean isGlobalTickThread() {
        return Bukkit.isPrimaryThread();
    }

    @Override
    public UniversalTask runTask(@NotNull Runnable runnable) {
        return runTask(plugin, runnable);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runTask(Location location, @NotNull Runnable runnable) {
        return runTask(plugin, location, runnable);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Location location, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runTask(Entity entity, @NotNull Runnable runnable) {
        return runTask(plugin, entity, runnable);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Entity entity, @NotNull Runnable runnable) {
        if (isEntityRetired(entity)) {
            return new SpigotTask(null, plugin, false);
        }
        return new SpigotTask(scheduler.runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (!isEntityRetired(entity)) {
                    runnable.run();
                }
            }
        }), plugin, false);
    }

    @Override
    public UniversalTask runLater(@NotNull Runnable runnable, long delay) {
        return runLater(plugin, runnable, delay);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLater(Location location, @NotNull Runnable runnable, long delay) {
        return runLater(plugin, location, runnable, delay);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Location location, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLater(Entity entity, @NotNull Runnable runnable, long delay) {
        return runLater(plugin, entity, runnable, delay);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay) {
        if (isEntityRetired(entity)) {
            return new SpigotTask(null, plugin, false);
        }
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, new Runnable() {
            @Override
            public void run() {
                if (!isEntityRetired(entity)) {
                    runnable.run();
                }
            }
        }, delay), plugin, false);
    }

    @Override
    public UniversalTask runTimer(@NotNull Runnable runnable, long delay, long period) {
        return runTimer(plugin, runnable, delay, period);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runTimer(Location location, @NotNull Runnable runnable, long delay, long period) {
        return runTimer(plugin, location, runnable, delay, period);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Location location, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runTimer(Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        return runTimer(plugin, entity, runnable, delay, retired, period);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        if (isEntityRetired(entity)) {
            return new SpigotTask(null, plugin, true);
        }
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        final AtomicReference<BukkitTask> taskRef = new AtomicReference<BukkitTask>();
        final AtomicBoolean retiredInvoked = new AtomicBoolean(false);
        BukkitTask bukkitTask = scheduler.runTaskTimer(plugin, new Runnable() {
            @Override
            public void run() {
                if (isEntityRetired(entity)) {
                    BukkitTask current = taskRef.get();
                    if (current != null) {
                        current.cancel();
                    }
                    if (retiredInvoked.compareAndSet(false, true) && retired != null) {
                        retired.run();
                    }
                    return;
                }
                runnable.run();
            }
        }, delay, period);
        taskRef.set(bukkitTask);
        if (retiredInvoked.get() && bukkitTask != null) {
            bukkitTask.cancel();
        }
        return new SpigotTask(bukkitTask, plugin, true);
    }

    @Override
    public UniversalTask runAsync(@NotNull Runnable runnable) {
        return runAsync(plugin, runnable);
    }

    @Override
    public UniversalTask runAsync(Plugin plugin, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTaskAsynchronously(plugin, runnable));
    }

    @Override
    public UniversalTask runLaterAsync(@NotNull Runnable runnable, long delay) {
        return runLaterAsync(plugin, runnable, delay);
    }

    @Override
    public UniversalTask runLaterAsync(Plugin plugin, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLaterAsynchronously(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runTimerAsync(@NotNull Runnable runnable, long delay, long period) {
        return runTimerAsync(plugin, runnable, delay, period);
    }

    @Override
    public UniversalTask runTimerAsync(Plugin plugin, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimerAsynchronously(plugin, runnable, delay, period), true);
    }

    @Override
    public void cancelAllTasks(Plugin plugin) {
        scheduler.cancelTasks(plugin);
    }

    @Override
    public void cancelTask(UniversalTask universalTask) {
        if (universalTask instanceof SpigotTask) {
            universalTask.cancel();
        }
    }

    @Override
    @NotNull
    public CompletableFuture<Boolean> teleportAsync(@NotNull final Entity entity, @NotNull final Location location) {
        if (entity == null || location == null || isEntityRetired(entity)) {
            return CompletableFuture.completedFuture(Boolean.FALSE);
        }
        final CompletableFuture<Boolean> future = new CompletableFuture<Boolean>();
        scheduler.runTask(plugin, new Runnable() {
            @Override
            public void run() {
                if (isEntityRetired(entity)) {
                    future.complete(Boolean.FALSE);
                    return;
                }
                try {
                    future.complete(entity.teleport(location));
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            }
        });
        return future;
    }
}
