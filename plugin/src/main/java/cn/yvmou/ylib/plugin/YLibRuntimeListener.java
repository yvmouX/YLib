package cn.yvmou.ylib.plugin;

import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * YLib 共享运行时核心事件监听器：
 * <ul>
 *   <li>监听 {@link PluginDisableEvent}，自动兜底回收已卸载业务插件的 {@link YLib} 上下文与资源租约；</li>
 *   <li>监听全服唯一 {@link PlayerQuitEvent}，集中派发 {@link SharedEventBridge} 清理钩子并回收 {@link ClientProfileService} 会话缓存。</li>
 * </ul>
 */
public final class YLibRuntimeListener implements Listener {

    private final Plugin runtimePlugin;

    public YLibRuntimeListener(@NotNull Plugin runtimePlugin) {
        this.runtimePlugin = Objects.requireNonNull(runtimePlugin, "runtimePlugin");
    }

    @EventHandler(priority = EventPriority.MONITOR)
    public void onPluginDisable(PluginDisableEvent event) {
        if (event == null) {
            return;
        }
        Plugin disabled = event.getPlugin();
        if (disabled == null || disabled == runtimePlugin) {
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
