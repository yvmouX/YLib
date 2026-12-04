package cn.yvmou.ylib.scheduler;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.concurrent.CompletableFuture;

/**
 * 调度器管理器接口 - 提供统一的调度器管理功能
 *
 * @author yvmoux
 * @since 1.0.0
 */
public interface UniversalScheduler {

    /**
     * 检查是否为Folia服务器
     * @return boolean 如果是Folia服务器返回true
     */
    boolean isFolia();

    /**
     * 检查当前线程是否拥有指定位置所在的区域（非 Folia 端等价于主线程检查）。
     *
     * @param location 位置
     * @return 当前线程是否可安全同步访问该位置
     */
    boolean isOwnedByCurrentRegion(@NotNull Location location);

    /**
     * 检查当前线程是否拥有指定区块所在的区域（非 Folia 端等价于主线程检查）。
     *
     * @param world  世界
     * @param chunkX 区块 X
     * @param chunkZ 区块 Z
     * @return 当前线程是否可安全同步访问该区块
     */
    boolean isOwnedByCurrentRegion(@NotNull World world, int chunkX, int chunkZ);

    /**
     * 检查当前线程是否为全局 tick 线程（非 Folia 端等价于主线程检查）。
     *
     * @return 是否在全局线程
     */
    boolean isGlobalTickThread();

    /**
     * 运行同步任务
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runTask(@NotNull Runnable runnable);

    /**
     * 运行同步任务
     * @param plugin 插件实例
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runTask(Plugin plugin, @NotNull Runnable runnable);

    /**
     * 运行同步任务（基于位置）
     * @param location 位置
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runTask(Location location, @NotNull Runnable runnable);

    /**
     * 运行同步任务（基于位置）
     * @param plugin 插件实例
     * @param location 位置
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runTask(Plugin plugin, Location location, @NotNull Runnable runnable);

    /**
     * 运行同步任务（基于实体）
     * @param entity 实体
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runTask(Entity entity, @NotNull Runnable runnable);

    /**
     * 运行同步任务（基于实体）
     * @param plugin 插件实例
     * @param entity 实体
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runTask(Plugin plugin, Entity entity, @NotNull Runnable runnable);

    /**
     * 延迟运行同步任务
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLater(@NotNull Runnable runnable, long delay);

    /**
     * 延迟运行同步任务
     * @param plugin 插件实例
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLater(Plugin plugin, @NotNull Runnable runnable, long delay);

    /**
     * 延迟运行同步任务（基于位置）
     * @param location 位置
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLater(Location location, @NotNull Runnable runnable, long delay);

    /**
     * 延迟运行同步任务（基于位置）
     * @param plugin 插件实例
     * @param location 位置
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLater(Plugin plugin, Location location, @NotNull Runnable runnable, long delay);

    /**
     * 延迟运行同步任务（基于实体）
     * @param entity 实体
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLater(Entity entity, @NotNull Runnable runnable, long delay);

    /**
     * 延迟运行同步任务（基于实体）
     * @param plugin 插件实例
     * @param entity 实体
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLater(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay);

    /**
     * 运行定时任务
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimer(@NotNull Runnable runnable, long delay, long period);

    /**
     * 运行定时任务
     * @param plugin 插件实例
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimer(Plugin plugin, @NotNull Runnable runnable, long delay, long period);

    /**
     * 运行定时任务（基于位置）
     * @param location 位置
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimer(Location location, @NotNull Runnable runnable, long delay, long period);

    /**
     * 运行定时任务（基于位置）
     * @param plugin 插件实例
     * @param location 位置
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimer(Plugin plugin, Location location, @NotNull Runnable runnable, long delay, long period);

    /**
     * 运行定时任务（基于实体）
     * @param entity 实体
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param retired 实体死亡时的回调
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimer(Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period);

    /**
     * 运行定时任务（基于实体）
     * @param plugin 插件实例
     * @param entity 实体
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param retired 实体死亡时的回调
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimer(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period);

    /**
     * 运行异步任务
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runAsync(@NotNull Runnable runnable);

    /**
     * 运行异步任务
     * @param plugin 插件实例
     * @param runnable 要执行的任务
     * @return UniversalTask 任务实例
     */
    UniversalTask runAsync(Plugin plugin, @NotNull Runnable runnable);

    /**
     * 延迟运行异步任务
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLaterAsync(@NotNull Runnable runnable, long delay);

    /**
     * 延迟运行异步任务
     * @param plugin 插件实例
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runLaterAsync(Plugin plugin, @NotNull Runnable runnable, long delay);

    /**
     * 运行异步定时任务
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimerAsync(@NotNull Runnable runnable, long delay, long period);

    /**
     * 运行异步定时任务
     * @param plugin 插件实例
     * @param runnable 要执行的任务
     * @param delay 延迟时间（tick）
     * @param period 周期时间（tick）
     * @return UniversalTask 任务实例
     */
    UniversalTask runTimerAsync(Plugin plugin, @NotNull Runnable runnable, long delay, long period);

    /**
     * 取消所有任务
     */
    void cancelAllTasks(Plugin plugin);

    /**
     * 取消指定任务
     * @param universalTask 要取消的任务
     */
    void cancelTask(UniversalTask universalTask);

    /**
     * 异步传送实体。
     *
     * @param entity   目标实体
     * @param location 目标位置
     * @return 传送结果 Future（{@code true} 表示成功，{@code false} 表示实体/位置无效或传送被取消/失败）
     */
    @NotNull
    CompletableFuture<Boolean> teleportAsync(@NotNull Entity entity, @NotNull Location location);

    /**
     * 将非法延迟值钳制为合法值（小于等于 0 视为 1 tick）
     * @param delay 原始延迟
     * @return 钳制后的延迟
     */
    static long clampDelay(long delay) {
        return delay <= 0 ? 1 : delay;
    }
}