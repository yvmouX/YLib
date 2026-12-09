package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.YLib;
import org.bukkit.Bukkit;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 按插件隔离的菜单框架警告日志出口。
 */
public final class MenuLog {

    private static final Map<Plugin, Consumer<String>> SINKS =
            new ConcurrentHashMap<Plugin, Consumer<String>>();

    private MenuLog() {
    }

    /** 为指定插件接管菜单警告日志出口；传 {@code null} 移除接管。 */
    public static void sink(Plugin plugin, Consumer<String> consumer) {
        if (plugin == null) {
            return;
        }
        if (consumer == null) {
            SINKS.remove(plugin);
        } else {
            SINKS.put(plugin, consumer);
        }
    }

    /** 查询指定插件当前配置的日志出口；未配置返回 {@code null}。 */
    public static Consumer<String> sink(Plugin plugin) {
        return plugin == null ? null : SINKS.get(plugin);
    }

    /** 清理指定插件的日志出口。 */
    public static void clear(Plugin plugin) {
        if (plugin != null) {
            SINKS.remove(plugin);
        }
    }

    /** 清空全部插件的日志出口。 */
    public static void clearAll() {
        SINKS.clear();
    }

    public static void warn(String message) {
        warn(null, message);
    }

    public static void warn(Plugin plugin, String message) {
        if (plugin != null) {
            Consumer<String> current = SINKS.get(plugin);
            if (current != null) {
                current.accept(message);
                return;
            }
            YLib ylib = YLib.find(plugin);
            if (ylib != null) {
                try {
                    ylib.getLogger().warn("菜单: {}", message);
                    return;
                } catch (Throwable ignored) {
                }
            }
        }
        try {
            String prefix = plugin == null ? "[YLib]" : "[" + plugin.getName() + "]";
            Bukkit.getLogger().warning(prefix + " 菜单: " + message);
        } catch (RuntimeException noServer) {
            // 单测里没有服务端：日志不该成为失败原因
        }
    }
}
