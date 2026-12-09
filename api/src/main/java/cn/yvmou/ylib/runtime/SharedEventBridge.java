package cn.yvmou.ylib.runtime;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/**
 * 共享运行时事件桥接中心。
 * <p>
 * 当独立前置插件 {@code YLibPlugin} 运行时，全服仅向 Bukkit 注册一份公共的 {@code PlayerQuitEvent}、
 * 菜单事件与聊天输入监听器，由本桥接分发至各业务插件注册的清理回调，消除多插件重复注册的监听开销；
 * 在脱离 {@code YLibPlugin} 的单元测试环境中，{@link #isSharedRuntimeActive()} 返回 {@code false}，
 * 各模块自动回落为独立监听器。
 * </p>
 */
public final class SharedEventBridge {

    private static volatile Plugin sharedPlugin;
    private static final CopyOnWriteArrayList<Consumer<Player>> QUIT_HOOKS =
            new CopyOnWriteArrayList<Consumer<Player>>();

    private SharedEventBridge() {
    }

    /** 由 {@code YLibPlugin#onEnable} 绑定共享宿主插件。 */
    public static void attachSharedPlugin(@NotNull Plugin plugin) {
        sharedPlugin = Objects.requireNonNull(plugin, "plugin");
    }

    /** 由 {@code YLibPlugin#onDisable} 解绑共享宿主插件并清空残留回调。 */
    public static void detachSharedPlugin() {
        sharedPlugin = null;
        QUIT_HOOKS.clear();
    }

    public static boolean isSharedRuntimeActive() {
        return sharedPlugin != null;
    }

    @Nullable
    public static Plugin getSharedPlugin() {
        return sharedPlugin;
    }

    /**
     * 在共享运行时激活时注册一个玩家退出清理钩子，返回用于注销的 {@link AutoCloseable}；
     * 若当前非共享运行时模式（如独立单测），返回 {@code null} 以提示调用方注册本地监听器。
     */
    @Nullable
    public static AutoCloseable registerQuitHook(@NotNull final Consumer<Player> hook) {
        Objects.requireNonNull(hook, "hook");
        if (sharedPlugin == null) {
            return null;
        }
        QUIT_HOOKS.add(hook);
        return new AutoCloseable() {
            @Override
            public void close() {
                QUIT_HOOKS.remove(hook);
            }
        };
    }

    /** 由 {@code YLibPlugin} 公共 {@code PlayerQuitEvent} 监听器派发。 */
    public static void dispatchPlayerQuit(@NotNull Player player) {
        for (Consumer<Player> hook : QUIT_HOOKS) {
            try {
                hook.accept(player);
            } catch (Throwable ignored) {
            }
        }
    }

    public static int getQuitHookCount() {
        return QUIT_HOOKS.size();
    }
}
