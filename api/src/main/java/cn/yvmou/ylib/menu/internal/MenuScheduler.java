package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.menu.MenuTaskHandle;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.scheduler.BukkitScheduler;
import org.bukkit.scheduler.BukkitTask;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 按插件隔离的菜单调度入口（自动回落至各插件独立的 {@link YLib#getScheduler()}，兼容 Folia 实体线程与全局线程）。
 */
public final class MenuScheduler {

    private static final Map<Plugin, Consumer<Runnable>> SINKS =
            new ConcurrentHashMap<Plugin, Consumer<Runnable>>();
    private static final Map<Plugin, BiConsumer<Player, Runnable>> ENTITY_SINKS =
            new ConcurrentHashMap<Plugin, BiConsumer<Player, Runnable>>();
    private static final Map<Plugin, UniversalScheduler> SCHEDULERS =
            new ConcurrentHashMap<Plugin, UniversalScheduler>();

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

    /** 为指定插件直接注入 {@link UniversalScheduler}（主要用于单测或自定义调度托管）。 */
    public static void registerScheduler(Plugin plugin, UniversalScheduler scheduler) {
        if (plugin == null) {
            return;
        }
        if (scheduler == null) {
            SCHEDULERS.remove(plugin);
        } else {
            SCHEDULERS.put(plugin, scheduler);
        }
    }

    public static void clear(Plugin plugin) {
        if (plugin != null) {
            SINKS.remove(plugin);
            ENTITY_SINKS.remove(plugin);
            SCHEDULERS.remove(plugin);
        }
    }

    public static void reset() {
        SINKS.clear();
        ENTITY_SINKS.clear();
        SCHEDULERS.clear();
    }

    public static boolean injected(Plugin plugin) {
        if (plugin == null) {
            return false;
        }
        return SINKS.containsKey(plugin)
                || ENTITY_SINKS.containsKey(plugin)
                || SCHEDULERS.containsKey(plugin)
                || YLib.find(plugin) != null;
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
            UniversalScheduler injectedScheduler = SCHEDULERS.get(plugin);
            if (injectedScheduler != null) {
                try {
                    if (viewer != null) {
                        injectedScheduler.runLater(plugin, viewer, task, 1L);
                    } else {
                        injectedScheduler.runLater(plugin, task, 1L);
                    }
                    return;
                } catch (Throwable ignored) {
                }
            }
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
                BukkitScheduler bukkitScheduler = Bukkit.getScheduler();
                if (bukkitScheduler != null) {
                    bukkitScheduler.runTask(plugin, task);
                    return;
                }
            } catch (RuntimeException noServer) {
            }
        }
        task.run();
    }

    /**
     * 延迟执行任务并返回可取消句柄；传入 {@code viewer} 时优先在玩家实体线程执行（Folia / Canvas 安全）。
     */
    public static MenuTaskHandle runLater(Plugin plugin, Player viewer, final Runnable task, long delayTicks) {
        if (task == null) {
            return MenuTaskHandle.NOOP;
        }
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Runnable guarded = guard(task, cancelled);
        long safeDelay = Math.max(0L, delayTicks);

        if (plugin != null) {
            UniversalScheduler injectedScheduler = SCHEDULERS.get(plugin);
            if (injectedScheduler != null) {
                try {
                    UniversalTask scheduled = scheduleLater(injectedScheduler, plugin, viewer, guarded, safeDelay);
                    return handleFor(cancelled, scheduled);
                } catch (Throwable ignored) {
                }
            }
            BiConsumer<Player, Runnable> injectedEntity = ENTITY_SINKS.get(plugin);
            if (viewer != null && injectedEntity != null) {
                try {
                    injectedEntity.accept(viewer, guarded);
                    return cancelFlagHandle(cancelled);
                } catch (RuntimeException ignored) {
                }
            }
            Consumer<Runnable> injected = SINKS.get(plugin);
            if (injected != null) {
                try {
                    injected.accept(guarded);
                    return cancelFlagHandle(cancelled);
                } catch (RuntimeException ignored) {
                }
            }
            YLib ylib = YLib.find(plugin);
            if (ylib != null) {
                try {
                    UniversalScheduler scheduler = ylib.getScheduler();
                    UniversalTask scheduled = scheduleLater(scheduler, plugin, viewer, guarded, safeDelay);
                    return handleFor(cancelled, scheduled);
                } catch (Throwable ignored) {
                }
            }
            try {
                BukkitScheduler bukkitScheduler = Bukkit.getScheduler();
                if (bukkitScheduler != null) {
                    BukkitTask scheduled = safeDelay <= 0L
                            ? bukkitScheduler.runTask(plugin, guarded)
                            : bukkitScheduler.runTaskLater(plugin, guarded, safeDelay);
                    return handleFor(cancelled, scheduled);
                }
            } catch (RuntimeException noServer) {
            }
        }
        guarded.run();
        return MenuTaskHandle.NOOP;
    }

    /**
     * 按固定周期执行定时任务并返回可取消句柄；传入 {@code viewer} 时优先绑定目标玩家实体线程（Folia / Canvas 安全）。
     * 无服务端定时调度器的离线单测环境下返回可取消空句柄，避免同步死循环。
     */
    public static MenuTaskHandle runTimer(Plugin plugin, Player viewer, final Runnable task,
                                          long delayTicks, long periodTicks) {
        if (task == null) {
            return MenuTaskHandle.NOOP;
        }
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Runnable guarded = guard(task, cancelled);
        long safeDelay = Math.max(1L, delayTicks);
        long safePeriod = Math.max(1L, periodTicks);

        if (plugin != null) {
            UniversalScheduler injectedScheduler = SCHEDULERS.get(plugin);
            if (injectedScheduler != null) {
                try {
                    UniversalTask scheduled = scheduleTimer(
                            injectedScheduler, plugin, viewer, guarded, safeDelay, safePeriod);
                    return handleFor(cancelled, scheduled);
                } catch (Throwable ignored) {
                }
            }
            YLib ylib = YLib.find(plugin);
            if (ylib != null) {
                try {
                    UniversalScheduler scheduler = ylib.getScheduler();
                    UniversalTask scheduled = scheduleTimer(
                            scheduler, plugin, viewer, guarded, safeDelay, safePeriod);
                    return handleFor(cancelled, scheduled);
                } catch (Throwable ignored) {
                }
            }
            try {
                BukkitScheduler bukkitScheduler = Bukkit.getScheduler();
                if (bukkitScheduler != null) {
                    BukkitTask scheduled = bukkitScheduler.runTaskTimer(plugin, guarded, safeDelay, safePeriod);
                    return handleFor(cancelled, scheduled);
                }
            } catch (RuntimeException noServer) {
            }
        }
        return cancelFlagHandle(cancelled);
    }

    /**
     * 在全局 tick 线程（非 Folia 端为主线程）执行任务，供控制台命令等全局操作使用。
     */
    public static MenuTaskHandle runGlobal(Plugin plugin, final Runnable task) {
        if (task == null) {
            return MenuTaskHandle.NOOP;
        }
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        final Runnable guarded = guard(task, cancelled);

        if (plugin != null) {
            UniversalScheduler injectedScheduler = SCHEDULERS.get(plugin);
            if (injectedScheduler != null) {
                try {
                    UniversalTask scheduled = injectedScheduler.runTask(plugin, guarded);
                    return handleFor(cancelled, scheduled);
                } catch (Throwable ignored) {
                }
            }
            Consumer<Runnable> injected = SINKS.get(plugin);
            if (injected != null) {
                try {
                    injected.accept(guarded);
                    return cancelFlagHandle(cancelled);
                } catch (RuntimeException ignored) {
                }
            }
            YLib ylib = YLib.find(plugin);
            if (ylib != null) {
                try {
                    UniversalTask scheduled = ylib.getScheduler().runTask(plugin, guarded);
                    return handleFor(cancelled, scheduled);
                } catch (Throwable ignored) {
                }
            }
            try {
                BukkitScheduler bukkitScheduler = Bukkit.getScheduler();
                if (bukkitScheduler != null) {
                    BukkitTask scheduled = bukkitScheduler.runTask(plugin, guarded);
                    return handleFor(cancelled, scheduled);
                }
            } catch (RuntimeException noServer) {
            }
        }
        guarded.run();
        return MenuTaskHandle.NOOP;
    }

    private static UniversalTask scheduleLater(UniversalScheduler scheduler, Plugin plugin, Player viewer,
                                               Runnable task, long delayTicks) {
        if (viewer != null) {
            return delayTicks <= 0L
                    ? scheduler.runTask(plugin, viewer, task)
                    : scheduler.runLater(plugin, viewer, task, delayTicks);
        }
        return delayTicks <= 0L
                ? scheduler.runTask(plugin, task)
                : scheduler.runLater(plugin, task, delayTicks);
    }

    private static UniversalTask scheduleTimer(UniversalScheduler scheduler, Plugin plugin, Player viewer,
                                               Runnable task, long delayTicks, long periodTicks) {
        if (viewer != null) {
            return scheduler.runTimer(plugin, viewer, task, delayTicks, null, periodTicks);
        }
        return scheduler.runTimer(plugin, task, delayTicks, periodTicks);
    }

    private static Runnable guard(final Runnable task, final AtomicBoolean cancelled) {
        return new Runnable() {
            @Override
            public void run() {
                if (!cancelled.get()) {
                    task.run();
                }
            }
        };
    }

    private static MenuTaskHandle cancelFlagHandle(final AtomicBoolean cancelled) {
        return new MenuTaskHandle() {
            @Override
            public void cancel() {
                cancelled.set(true);
            }
        };
    }

    private static MenuTaskHandle handleFor(final AtomicBoolean cancelled, final UniversalTask task) {
        return new MenuTaskHandle() {
            @Override
            public void cancel() {
                cancelled.set(true);
                if (task != null) {
                    try {
                        task.cancel();
                    } catch (Throwable ignored) {
                    }
                }
            }
        };
    }

    private static MenuTaskHandle handleFor(final AtomicBoolean cancelled, final BukkitTask task) {
        return new MenuTaskHandle() {
            @Override
            public void cancel() {
                cancelled.set(true);
                if (task != null) {
                    try {
                        task.cancel();
                    } catch (Throwable ignored) {
                    }
                }
            }
        };
    }
}
