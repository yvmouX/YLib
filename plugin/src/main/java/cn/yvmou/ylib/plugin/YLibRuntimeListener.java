package cn.yvmou.ylib.plugin;

import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.Objects;
import java.util.function.BooleanSupplier;

/**
 * YLib 共享运行时核心事件监听器：
 * <ul>
 *   <li>监听 {@link PluginDisableEvent}，在业务插件自身的 {@code onDisable()} 执行完毕后（延迟 1 tick 兜底）
 *       回收其遗漏清理的 {@link YLib} 上下文与资源租约，绝不在 {@code onDisable()} 之前提前关闭数据库或总线；</li>
 *   <li>监听全服唯一 {@link PlayerQuitEvent}，集中派发 {@link SharedEventBridge} 清理钩子并回收 {@link ClientProfileService} 会话缓存。</li>
 * </ul>
 */
public final class YLibRuntimeListener implements Listener {

    private final Plugin runtimePlugin;
    @Nullable
    private final UniversalScheduler scheduler;
    private final BooleanSupplier serverStoppingSupplier;

    public YLibRuntimeListener(@NotNull Plugin runtimePlugin, @Nullable UniversalScheduler scheduler) {
        this(runtimePlugin, scheduler, YLibRuntimeListener::isServerStopping);
    }

    YLibRuntimeListener(
            @NotNull Plugin runtimePlugin,
            @Nullable UniversalScheduler scheduler,
            @NotNull BooleanSupplier serverStoppingSupplier
    ) {
        this.runtimePlugin = Objects.requireNonNull(runtimePlugin, "runtimePlugin");
        this.scheduler = scheduler;
        this.serverStoppingSupplier = Objects.requireNonNull(serverStoppingSupplier, "serverStoppingSupplier");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginDisable(PluginDisableEvent event) {
        if (event == null) {
            return;
        }
        final Plugin disabled = event.getPlugin();
        if (disabled == null || disabled == runtimePlugin) {
            return;
        }
        // Bukkit / Paper / Folia / Canvas 会在调用 plugin.onDisable() 之前派发 PluginDisableEvent，
        // 此时 disabled.isEnabled() 仍为 true。若此时同步调用 YLib.shutdown(disabled)，
        // 会提前关闭业务插件的数据库、跨服总线与模块，导致 onDisable() 落盘抛出 "Database is not open"。
        if (!disabled.isEnabled()) {
            cleanupDisabledPlugin(disabled);
            return;
        }
        // 停服阶段跳过延迟调度：业务插件会在紧随其后的 onDisable() 中自行落盘并调用 YLib.shutdown(this)，
        // 任何遗漏都会在随后 YLibPlugin#onDisable -> YLib.shutdownAll() 时统一兜底回收。
        if (!runtimePlugin.isEnabled() || serverStoppingSupplier.getAsBoolean()) {
            return;
        }
        if (scheduler != null) {
            try {
                scheduler.runLater(runtimePlugin, () -> cleanupDisabledPlugin(disabled), 1L);
            } catch (Throwable ignored) {
                // 若服务端恰好在调度瞬间进入停服状态，交由 YLibPlugin#onDisable 兜底清理
            }
        }
    }

    private void cleanupDisabledPlugin(@NotNull Plugin disabled) {
        // 若插件在延迟兜底触发前已被重新启用，绝不误伤活跃上下文
        if (disabled.isEnabled()) {
            return;
        }
        boolean hadContext = YLib.find(disabled) != null;
        YLib.shutdown(disabled);
        if (hadContext) {
            try {
                runtimePlugin.getLogger().fine("Auto-cleaned YLib context for disabled plugin: " + disabled.getName());
            } catch (Throwable ignored) {
            }
        }
    }

    private static boolean isServerStopping() {
        try {
            Server server = Bukkit.getServer();
            if (server == null) {
                return false;
            }
            Method isStopping = server.getClass().getMethod("isStopping");
            Object result = isStopping.invoke(server);
            return Boolean.TRUE.equals(result);
        } catch (Throwable ignored) {
            return false;
        }
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPlayerQuit(PlayerQuitEvent event) {
        if (event == null) {
            return;
        }
        Player player = event.getPlayer();
        if (player == null) {
            return;
        }
        try {
            SharedEventBridge.dispatchPlayerQuit(player);
        } finally {
            ClientProfileService.get().onPlayerQuit(player.getUniqueId());
        }
    }
}
