package cn.yvmou.ylib.module;

import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.command.tree.CommandNode;
import cn.yvmou.ylib.event.RespawnContext;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.event.RespawnSubscription;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Set;
import java.util.function.Consumer;

/**
 * 绑定到单个 {@link PluginModule} 实例的托管上下文。
 * <p>
 * 通过本上下文注册的 {@link Listener}、命令、{@link UniversalTask} 以及自定义清理回调 / {@link AutoCloseable}
 * 均会在模块停用（或启用中途失败）时自动按安全顺序注销与释放，避免热启停导致的监听残留、命令抢占或定时任务泄漏。
 * </p>
 */
public interface ModuleContext {

    @NotNull
    String getModuleId();

    @NotNull
    Plugin getPlugin();

    @NotNull
    Logger getLogger();

    @NotNull
    UniversalScheduler getScheduler();

    @NotNull
    CommandManager getCommandManager();

    @NotNull
    RespawnService getRespawnService();

    // ========== 事件监听托管 ==========

    /** 注册 Bukkit 事件监听器并托管，模块停用时自动 {@code HandlerList.unregisterAll(listener)}。 */
    @NotNull
    <T extends Listener> T registerListener(@NotNull T listener);

    /** 提前手动注销一个托管监听器。 */
    void unregisterListener(@NotNull Listener listener);

    /** 注册跨平台重生前监听（默认 {@link EventPriority#NORMAL}）并自动纳管，模块停用时自动注销。 */
    @NotNull
    RespawnSubscription onRespawn(@NotNull Consumer<RespawnContext> handler);

    /** 注册跨平台重生前监听并自动纳管，模块停用时自动注销。 */
    @NotNull
    RespawnSubscription onRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler);

    /** 注册跨平台重生后监听（默认 {@link EventPriority#NORMAL}，保证在玩家实体线程安全执行）并自动纳管，模块停用时自动注销。 */
    @NotNull
    RespawnSubscription onPostRespawn(@NotNull Consumer<RespawnContext> handler);

    /** 注册跨平台重生后监听（保证在玩家实体线程安全执行）并自动纳管，模块停用时自动注销。 */
    @NotNull
    RespawnSubscription onPostRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler);

    // ========== 命令托管 ==========

    /** 通过 {@link CommandManager} 注册注解命令并托管，模块停用时自动注销。 */
    void registerCommand(@NotNull Object commandInstance);

    /** 通过 {@link CommandManager} 注册命令树并托管，模块停用时自动注销。 */
    void registerCommand(@NotNull CommandNode root);

    /** 提前手动注销一个托管命令。 */
    boolean unregisterCommand(@NotNull String name);

    // ========== 调度任务托管 ==========

    /** 纳管外部创建的 {@link UniversalTask}，模块停用时自动取消。 */
    @NotNull
    UniversalTask trackTask(@NotNull UniversalTask task);

    @NotNull
    UniversalTask runTask(@NotNull Runnable runnable);

    @NotNull
    UniversalTask runTask(@NotNull Location location, @NotNull Runnable runnable);

    @NotNull
    UniversalTask runTask(@NotNull Entity entity, @NotNull Runnable runnable);

    @NotNull
    UniversalTask runLater(@NotNull Runnable runnable, long delay);

    @NotNull
    UniversalTask runLater(@NotNull Location location, @NotNull Runnable runnable, long delay);

    @NotNull
    UniversalTask runLater(@NotNull Entity entity, @NotNull Runnable runnable, long delay);

    @NotNull
    UniversalTask runTimer(@NotNull Runnable runnable, long delay, long period);

    @NotNull
    UniversalTask runTimer(@NotNull Location location, @NotNull Runnable runnable, long delay, long period);

    @NotNull
    UniversalTask runTimer(@NotNull Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period);

    @NotNull
    UniversalTask runAsync(@NotNull Runnable runnable);

    @NotNull
    UniversalTask runLaterAsync(@NotNull Runnable runnable, long delay);

    @NotNull
    UniversalTask runTimerAsync(@NotNull Runnable runnable, long delay, long period);

    // ========== 自定义资源 / 清理托管 ==========

    /** 注册自定义停用清理动作（按注册逆序 LIFO 执行，适用于 PAPI 占位符退订、跨服频道退订等）。 */
    void addCleanup(@NotNull Runnable cleanup);

    /** 纳管可关闭资源（例如 {@link cn.yvmou.ylib.messaging.BusSubscription}），模块停用时自动调用 {@code close()}。 */
    @NotNull
    <T extends AutoCloseable> T trackCloseable(@NotNull T resource);

    // ========== 运行期状态统计 ==========

    @NotNull
    Set<String> getRegisteredCommands();

    int getListenerCount();

    int getActiveTaskCount();
}
