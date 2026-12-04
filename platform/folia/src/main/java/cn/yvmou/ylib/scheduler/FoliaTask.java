package cn.yvmou.ylib.scheduler;

import io.papermc.paper.threadedregions.scheduler.ScheduledTask;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

/**
 * Folia 任务实现。
 * <p>
 * 当 {@code EntityScheduler} 因实体已退役返回 {@code null} 时，自动退化为已取消的空操作句柄，避免空指针异常。
 *
 * @author yvmoux
 * @since 1.0.0
 */
public class FoliaTask implements UniversalTask {

    @Nullable
    private final ScheduledTask task;
    @Nullable
    private final Plugin fallbackPlugin;
    private final boolean async;
    private final boolean repeating;

    /**
     * 构造函数
     * @param task Folia 调度任务（实体已退役时可能为 {@code null}）
     * @param async 是否为异步任务（由创建方明确指定，不依赖内部类名推断）
     */
    public FoliaTask(@Nullable ScheduledTask task, boolean async) {
        this(task, null, async, false);
    }

    public FoliaTask(@Nullable ScheduledTask task, @Nullable Plugin fallbackPlugin, boolean async, boolean repeating) {
        this.task = task;
        this.fallbackPlugin = fallbackPlugin;
        this.async = async;
        this.repeating = repeating;
    }

    @Override
    public Plugin getOwningPlugin() {
        return task == null ? fallbackPlugin : task.getOwningPlugin();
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
        if (task == null) {
            return false;
        }
        final ScheduledTask.ExecutionState state = task.getExecutionState();
        return state == ScheduledTask.ExecutionState.RUNNING || state == ScheduledTask.ExecutionState.CANCELLED_RUNNING;
    }

    @Override
    public TaskType getType() {
        if (task == null) {
            if (repeating) {
                return TaskType.REPEATING;
            }
            return async ? TaskType.ASYNC : TaskType.SYNC;
        }
        if (task.isRepeatingTask()) {
            return TaskType.REPEATING;
        }
        return async ? TaskType.ASYNC : TaskType.SYNC;
    }
}
