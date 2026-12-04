package cn.yvmou.ylib.scheduler;

import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitTask;
import org.jetbrains.annotations.Nullable;

/**
 * Spigot 任务实现（支持已退役实体的空操作已取消句柄）。
 *
 * @author yvmoux
 * @since 1.0.0
 */
public class SpigotTask implements UniversalTask {

    @Nullable
    private final BukkitTask task;
    @Nullable
    private final Plugin fallbackPlugin;
    private final boolean isRepeating;

    /**
     * 构造函数
     * @param task Bukkit 任务
     */
    public SpigotTask(@Nullable BukkitTask task) {
        this(task, null, false);
    }

    public SpigotTask(@Nullable BukkitTask task, boolean isRepeating) {
        this(task, null, isRepeating);
    }

    public SpigotTask(@Nullable BukkitTask task, @Nullable Plugin fallbackPlugin, boolean isRepeating) {
        this.task = task;
        this.fallbackPlugin = fallbackPlugin;
        this.isRepeating = isRepeating;
    }

    @Override
    public Plugin getOwningPlugin() {
        return task == null ? fallbackPlugin : task.getOwner();
    }

    @Override
    public void cancel() {
        if (task != null) {
            task.cancel();
        }
    }

    @Override
    public boolean isCancelled() {
        return task == null || task.isCancelled();
    }

    @Override
    public boolean isCurrentlyRunning() {
        return task != null && Bukkit.getScheduler().isCurrentlyRunning(task.getTaskId());
    }

    @Override
    public TaskType getType() {
        if (isRepeating) {
            return TaskType.REPEATING;
        }
        if (task == null || task.isSync()) {
            return TaskType.SYNC;
        }
        return TaskType.ASYNC;
    }
}
