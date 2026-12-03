package cn.yvmou.ylib.scheduler;

import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Spigot调度器管理器实现（Paper 服务器同样基于 BukkitScheduler，可直接复用）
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
        this.plugin = plugin;
        this.scheduler = Bukkit.getScheduler();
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
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runTask(Plugin plugin, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runTask(Location location, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Location location, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runTask(Entity entity, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Entity entity, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTask(plugin, runnable));
    }

    @Override
    public UniversalTask runLater(@NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLater(Plugin plugin, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLater(Location location, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Location location, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLater(Entity entity, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLater(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runTimer(@NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runTimer(Location location, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Location location, @NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runTimer(Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimer(plugin, runnable, delay, period), true);
    }

    @Override
    public UniversalTask runAsync(@NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTaskAsynchronously(plugin, runnable));
    }

    @Override
    public UniversalTask runAsync(Plugin plugin, @NotNull Runnable runnable) {
        return new SpigotTask(scheduler.runTaskAsynchronously(plugin, runnable));
    }

    @Override
    public UniversalTask runLaterAsync(@NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLaterAsynchronously(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runLaterAsync(Plugin plugin, @NotNull Runnable runnable, long delay) {
        delay = UniversalScheduler.clampDelay(delay);
        return new SpigotTask(scheduler.runTaskLaterAsynchronously(plugin, runnable, delay));
    }

    @Override
    public UniversalTask runTimerAsync(@NotNull Runnable runnable, long delay, long period) {
        delay = UniversalScheduler.clampDelay(delay);
        period = UniversalScheduler.clampDelay(period);
        return new SpigotTask(scheduler.runTaskTimerAsynchronously(plugin, runnable, delay, period), true);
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
    public void teleportAsync(Entity entity, Location location) {
        runTask(() -> entity.teleport(location));
    }
}
