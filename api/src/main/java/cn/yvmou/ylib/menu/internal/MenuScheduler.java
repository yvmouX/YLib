package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 按插件隔离的「下一 tick 再跑」调度入口（自动回落至各插件独立的 {@link YLib#getScheduler()}，兼容 Folia 实体线程）。
 */
public final class MenuScheduler {

    private static final Map<Plugin, Consumer<Runnable>> SINKS =
            new ConcurrentHashMap<Plugin, Consumer<Runnable>>();
    private static final Map<Plugin, BiConsumer<Player, Runnable>> ENTITY_SINKS =
            new ConcurrentHashMap<Plugin, BiConsumer<Player, Runnable>>();

    private MenuScheduler() {
    }

    public static void register(Plugin plugin, Consumer<Runnable> nextTick) {
        if (plugin == null) {
            return;
        }
        if (nextTick == null) {
            SINKS.remove(plugin);
        } else {
            SINKS.put(plugin, nextTick);
        }
    }

    public static void registerEntity(Plugin plugin, BiConsumer<Player, Runnable> entityNextTick) {
        if (plugin == null) {
            return;
        }
        if (entityNextTick == null) {
            ENTITY_SINKS.remove(plugin);
        } else {
            ENTITY_SINKS.put(plugin, entityNextTick);
        }
    }

    public static void clear(Plugin plugin) {
        if (plugin != null) {
            SINKS.remove(plugin);
            ENTITY_SINKS.remove(plugin);
        }
    }

    public static void reset() {
        SINKS.clear();
        ENTITY_SINKS.clear();
    }

    public static boolean injected(Plugin plugin) {
        if (plugin == null) {
            return false;
        }
        return SINKS.containsKey(plugin) || ENTITY_SINKS.containsKey(plugin) || YLib.find(plugin) != null;
    }

    public static void runNextTick(Plugin plugin, Runnable task) {
        runNextTick(plugin, null, task);
    }

    /**
     * 在下一 tick 执行 {@code task}；若传入了 {@code viewer}，优先使用对应插件的实体调度器保证 Folia 区域线程安全。
     */
    public static void runNextTick(Plugin plugin, Player viewer, Runnable task) {
        if (task == null) {
            return;
        }
        if (plugin != null) {
            BiConsumer<Player, Runnable> injectedEntity = ENTITY_SINKS.get(plugin);
            if (viewer != null && injectedEntity != null) {
                try {
                    injectedEntity.accept(viewer, task);
                    return;
                } catch (RuntimeException ignored) {
                }
            }
            Consumer<Runnable> injected = SINKS.get(plugin);
            if (injected != null) {
                try {
                    injected.accept(task);
                    return;
                } catch (RuntimeException ignored) {
                }
            }
            YLib ylib = YLib.find(plugin);
            if (ylib != null) {
                try {
                    UniversalScheduler scheduler = ylib.getScheduler();
                    if (viewer != null) {
                        scheduler.runLater(plugin, viewer, task, 1L);
                    } else {
                        scheduler.runLater(plugin, task, 1L);
                    }
                    return;
                } catch (Throwable ignored) {
                }
            }
            try {
                Bukkit.getScheduler().runTask(plugin, task);
                return;
            } catch (RuntimeException noServer) {
            }
        }
        task.run();
    }
}
