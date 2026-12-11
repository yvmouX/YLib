package cn.yvmou.ylib.plugin;

import cn.yvmou.ylib.ServerType;
import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.YLibVersion;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.input.internal.InputRegistry;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.command.PluginCommand;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.java.JavaPlugin;

/**
 * YLib 共享运行时前置插件入口（{@code load: STARTUP}，{@code folia-supported: true}）。
 * <ul>
 *   <li>全服仅加载一份 {@code YLib.jar} 及统一 JDBC 驱动（SQLite / MySQL / MariaDB）；</li>
 *   <li>挂载全服唯一公共事件监听器（菜单、聊天输入、玩家退服、业务插件卸载自动兜底清理）；</li>
 *   <li>托管共享 MySQL 连接池策略、共享 Redis 跨服多路复用器与共享客户端画像服务；</li>
 *   <li>提供 Folia 安全的 {@code /ylib status} 运维诊断命令。</li>
 * </ul>
 */
public final class YLibPlugin extends JavaPlugin {

    private UniversalScheduler runtimeScheduler;
    private YLibRuntimeListener runtimeListener;

    @Override
    public void onEnable() {
        saveDefaultConfig();

        int maxPoolSize = Math.max(1, getConfig().getInt("database.mysql.max-pool-size-per-pool", 10));
        int minIdle = Math.max(0, getConfig().getInt("database.mysql.min-idle", 1));
        long idleTimeoutSeconds = Math.max(0L, getConfig().getLong("database.mysql.idle-timeout-seconds", 60L));
        YLib.configureDatabasePools(maxPoolSize, minIdle, idleTimeoutSeconds * 1000L);

        SharedEventBridge.attachSharedPlugin(this);
        MenuRegistry.attachSharedListener(this);
        InputRegistry.attachSharedListener(this);

        this.runtimeScheduler = YLib.createScheduler(this);
        this.runtimeListener = new YLibRuntimeListener(this, this.runtimeScheduler);
        getServer().getPluginManager().registerEvents(this.runtimeListener, this);

        PluginCommand ylibCmd = getCommand("ylib");
        if (ylibCmd != null) {
            YLibAdminCommand adminCommand = new YLibAdminCommand();
            ylibCmd.setExecutor(adminCommand);
            ylibCmd.setTabCompleter(adminCommand);
        }

        YLibVersion version = YLib.getVersionInfo();
        getLogger().info("YLib Shared Runtime enabled (v" + version.version()
                + ", commit=" + version.commitShort()
                + ", branch=" + version.branch()
                + ", server=" + ServerType.detectServerType()
                + ", mysqlPoolCap=" + maxPoolSize + ")");
    }

    @Override
    public void onDisable() {
        if (this.runtimeListener != null) {
            try {
                HandlerList.unregisterAll(this.runtimeListener);
            } catch (Throwable ignored) {
            }
            this.runtimeListener = null;
        }
        if (this.runtimeScheduler != null) {
            try {
                this.runtimeScheduler.cancelAllTasks(this);
            } catch (Throwable ignored) {
            }
            this.runtimeScheduler = null;
        }
        YLib.shutdownAll();
        MenuRegistry.detachSharedListener();
        InputRegistry.detachSharedListener();
        SharedEventBridge.detachSharedPlugin();
        ClientProfileService.get().clear();
        getLogger().info("YLib Shared Runtime disabled.");
    }
}
