package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.MenuActions;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 按插件隔离的 yml 声明式动作宿主实现持有者。
 */
public final class MenuActionsHolder {

    private static final Map<Plugin, MenuActions> ACTIONS =
            new ConcurrentHashMap<Plugin, MenuActions>();

    private MenuActionsHolder() {
    }

    /** 为指定插件登记宿主动作实现；传 {@code null} 恢复未登记状态。 */
    public static void set(Plugin plugin, MenuActions implementation) {
        if (plugin == null) {
            return;
        }
        if (implementation == null) {
            ACTIONS.remove(plugin);
        } else {
            ACTIONS.put(plugin, implementation);
        }
    }

    /** 清理指定插件的动作实现。 */
    public static void clear(Plugin plugin) {
        if (plugin != null) {
            ACTIONS.remove(plugin);
        }
    }

    /** 清空全部插件的动作实现。 */
    public static void clearAll() {
        ACTIONS.clear();
    }

    /** 获取指定插件的动作实现；未登记时返回「只记日志」的兜底实现。 */
    public static MenuActions get(final Plugin plugin) {
        MenuActions current = plugin == null ? null : ACTIONS.get(plugin);
        if (current != null) {
            return current;
        }
        return new MenuActions() {
            private void warn(String action) {
                MenuLog.warn(plugin, "yml 里配了 " + action + " 动作，但没有登记 MenuActions 实现"
                        + "（在 onEnable 里调用 Menus.actions(plugin, ...)）");
            }

            @Override
            public void message(Player viewer, String text) {
                warn("message");
            }

            @Override
            public void playerCommand(Player viewer, String command) {
                warn("player_command");
            }

            @Override
            public void consoleCommand(String command) {
                warn("console_command");
            }

            @Override
            public void openMenu(Player viewer, String menu) {
                warn("open_menu");
            }
        };
    }
}
