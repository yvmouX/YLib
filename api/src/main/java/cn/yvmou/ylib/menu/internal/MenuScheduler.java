package cn.yvmou.ylib.menu.internal;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 「下一 tick 再跑」这件事的唯一实现点（同时支持全局调度与 Folia 玩家实体线程调度）。
 */
public final class MenuScheduler {

    /** 宿主注入的全局「下一 tick 执行」实现；没注入时为 {@code null}。 */
    private static volatile Consumer<Runnable> sink;

    /** 宿主注入的「在目标玩家实体线程下一 tick 执行」实现（Folia / Canvas 强推荐）。 */
    private static volatile BiConsumer<Player, Runnable> entitySink;

    private MenuScheduler() {
    }

    public static void register(Consumer<Runnable> nextTick) {
        sink = nextTick;
    }

    public static void registerEntity(BiConsumer<Player, Runnable> entityNextTick) {
        entitySink = entityNextTick;
    }

    public static void reset() {
        sink = null;
        entitySink = null;
    }

    public static boolean injected() {
        return sink != null || entitySink != null;
    }

    public static void runNextTick(Plugin plugin, Runnable task) {
        runNextTick(plugin, null, task);
    }

    /**
     * 在下一 tick 执行 {@code task}；若传入了 {@code viewer} 且注册了实体调度器，
     * 则保证在目标玩家所属 Folia 区域实体线程运行，杜绝跨区域线程违例。
     */
    public static void runNextTick(Plugin plugin, Player viewer, Runnable task) {
        if (task == null) {
            return;
        }
        BiConsumer<Player, Runnable> injectedEntity = entitySink;
        if (viewer != null && injectedEntity != null) {
            try {
                injectedEntity.accept(viewer, task);
                return;
            } catch (RuntimeException failed) {
                // 回落到下一层策略
            }
        }
        Consumer<Runnable> injected = sink;
        if (injected != null) {
            try {
                injected.accept(task);
                return;
            } catch (RuntimeException failed) {
                // 宿主自己的实现抛了：落到默认回退，而不是把这次刷新丢掉
            }
        }
        if (plugin != null) {
            try {
                Bukkit.getScheduler().runTask(plugin, task);
                return;
            } catch (RuntimeException noServer) {
                // 关服中 / 平台不支持 Bukkit 调度器：落到就地执行，别把刷新吞掉
            }
        }
        task.run();
    }
}
