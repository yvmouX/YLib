package cn.yvmou.ylib.input.internal;

import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 按插件隔离的聊天输入派发器（支持共享运行时单监听器模式与独立单测回落模式）。
 */
public final class InputRegistry implements Listener {

    private static final Object LOCK = new Object();
    private static final Map<Plugin, UniversalScheduler> SCHEDULERS =
            new ConcurrentHashMap<Plugin, UniversalScheduler>();
    private static final Map<Plugin, InputRegistry> LISTENERS =
            new ConcurrentHashMap<Plugin, InputRegistry>();

    private static volatile InputRegistry sharedListener;

    @Nullable
    private final Plugin boundPlugin;

    public InputRegistry() {
        this(null);
    }

    public InputRegistry(@Nullable Plugin boundPlugin) {
        this.boundPlugin = boundPlugin;
    }

    /** 由 {@code YLibPlugin#onEnable} 挂载全服唯一的聊天输入监听器。 */
    public static void attachSharedListener(Plugin runtimePlugin) {
        if (runtimePlugin == null) {
            return;
        }
        synchronized (LOCK) {
            if (sharedListener != null) {
                return;
            }
            InputRegistry listener = new InputRegistry(null);
            try {
                Bukkit.getPluginManager().registerEvents(listener, runtimePlugin);
                sharedListener = listener;
            } catch (RuntimeException noServer) {
            }
        }
    }

    /** 由 {@code YLibPlugin#onDisable} 卸载共享聊天输入监听器。 */
    public static void detachSharedListener() {
        InputRegistry listener;
        synchronized (LOCK) {
            listener = sharedListener;
            sharedListener = null;
        }
        if (listener != null) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
            }
        }
    }

    /** 为指定插件登记调度器；无共享监听器时为该插件登记独立监听器。 */
    public static void init(Plugin owner, @Nullable UniversalScheduler injected) {
        if (owner == null) {
            throw new IllegalArgumentException("ChatInput.init 的 plugin 是 null");
        }
        if (injected != null) {
            SCHEDULERS.put(owner, injected);
        }
        if (sharedListener != null) {
            return;
        }
        InputRegistry listener = new InputRegistry(owner);
        if (LISTENERS.putIfAbsent(owner, listener) != null) {
            return;
        }
        try {
            Bukkit.getPluginManager().registerEvents(listener, owner);
        } catch (RuntimeException noServer) {
            LISTENERS.remove(owner, listener);
        }
    }

    /** 发起一次归属于 {@code owner} 的聊天栏提问。 */
    public static void ask(
            Plugin owner,
            Player player,
            String prompt,
            Consumer<String> onAnswer,
            Runnable onCancel,
            long timeoutMs
    ) {
        Inputs.put(new Inputs.Pending(
                owner,
                player.getUniqueId(),
                onAnswer,
                onCancel,
                System.currentTimeMillis() + timeoutMs
        ));
        dispatch(owner, player, () -> {
            try {
                player.closeInventory();
            } catch (Throwable noServer) {
            }
            player.sendMessage(prompt);
        });
    }

    /** 玩家此刻挂着的提问作废，不跑任何回调。 */
    public static void cancel(UUID playerId) {
        Inputs.take(playerId);
    }

    /** 仅释放归属于 {@code owner} 的挂起提问、调度器与独立监听器，绝不影响其他插件。 */
    public static void shutdown(@Nullable Plugin owner) {
        if (owner == null) {
            return;
        }
        SCHEDULERS.remove(owner);
        Inputs.clearForPlugin(owner);
        InputRegistry listener = LISTENERS.remove(owner);
        if (listener != null) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
            }
        }
    }

    /** 清空全部插件的聊天输入状态（停服或测试收尾用）。 */
    public static void shutdownAll() {
        detachSharedListener();
        for (InputRegistry listener : new ArrayList<InputRegistry>(LISTENERS.values())) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (RuntimeException noServer) {
            }
        }
        LISTENERS.clear();
        SCHEDULERS.clear();
        Inputs.clear();
    }

    private boolean handles(@Nullable Inputs.Pending pending) {
        if (pending == null) {
            return false;
        }
        return boundPlugin == null || boundPlugin.equals(pending.owner());
    }

    @EventHandler(priority = EventPriority.LOWEST, ignoreCancelled = false)
    public void onChat(AsyncPlayerChatEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Inputs.Pending peeked = Inputs.peek(uuid);
        if (!handles(peeked)) {
            return;
        }
        if (!Inputs.removeExact(uuid, peeked)) {
            return;
        }
        event.setCancelled(true);
        String raw = event.getMessage();
        if (Inputs.Decision.of(raw, peeked.deadline()) == Inputs.Decision.CANCEL) {
            if (peeked.onCancel() != null) {
                dispatch(peeked.owner(), event.getPlayer(), peeked.onCancel());
            }
            return;
        }
        if (peeked.onAnswer() != null) {
            String answer = raw == null ? "" : raw.trim();
            dispatch(peeked.owner(), event.getPlayer(), () -> peeked.onAnswer().accept(answer));
        }
    }

    @EventHandler
    public void onQuit(PlayerQuitEvent event) {
        UUID uuid = event.getPlayer().getUniqueId();
        Inputs.Pending peeked = Inputs.peek(uuid);
        if (handles(peeked)) {
            Inputs.removeExact(uuid, peeked);
        }
    }

    static void dispatch(@Nullable Plugin owner, Player player, Runnable action) {
        if (action == null) {
            return;
        }
        UniversalScheduler s = schedulerOf(owner);
        if (owner == null || s == null) {
            action.run();
            return;
        }
        s.runTask(owner, player, action);
    }

    @Nullable
    private static UniversalScheduler schedulerOf(@Nullable Plugin owner) {
        if (owner == null) {
            return null;
        }
        UniversalScheduler bound = SCHEDULERS.get(owner);
        if (bound != null) {
            return bound;
        }
        YLib lib = YLib.find(owner);
        if (lib == null) {
            return null;
        }
        try {
            return lib.getScheduler();
        } catch (Throwable unavailable) {
            return null;
        }
    }
}
