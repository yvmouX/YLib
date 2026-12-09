package cn.yvmou.ylib.input.internal;

import org.bukkit.plugin.Plugin;

import java.util.Iterator;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * 聊天输入状态机（按插件标记归属，支持单插件隔离清理）。
 */
final class Inputs {

    private static final String CANCEL_ZH = "取消";
    private static final String CANCEL_EN = "cancel";

    private static final Map<UUID, Pending> PENDING = new ConcurrentHashMap<UUID, Pending>();

    private Inputs() {
    }

    static boolean isCancelWord(String text) {
        return CANCEL_ZH.equals(text) || CANCEL_EN.equalsIgnoreCase(text);
    }

    static Pending put(Pending pending) {
        return PENDING.put(pending.playerId(), pending);
    }

    static Pending peek(UUID playerId) {
        return playerId == null ? null : PENDING.get(playerId);
    }

    static Pending take(UUID playerId) {
        return playerId == null ? null : PENDING.remove(playerId);
    }

    static boolean removeExact(UUID playerId, Pending expected) {
        return playerId != null && expected != null && PENDING.remove(playerId, expected);
    }

    /** 仅清理归属于 {@code owner} 的挂起提问，绝不影响其他插件。 */
    static void clearForPlugin(Plugin owner) {
        if (owner == null) {
            return;
        }
        Iterator<Map.Entry<UUID, Pending>> it = PENDING.entrySet().iterator();
        while (it.hasNext()) {
            Map.Entry<UUID, Pending> entry = it.next();
            Pending pending = entry.getValue();
            if (pending != null && owner.equals(pending.owner())) {
                PENDING.remove(entry.getKey(), pending);
            }
        }
    }

    /** 清空全部插件的挂起提问（停服或测试收尾用）。 */
    static void clear() {
        PENDING.clear();
    }

    enum Decision {
        CANCEL,
        SUBMIT;

        static Decision of(String raw, long deadline) {
            String text = raw == null ? "" : raw.trim();
            if (isCancelWord(text) || System.currentTimeMillis() > deadline) {
                return CANCEL;
            }
            return SUBMIT;
        }
    }

    static final class Pending {

        private final Plugin owner;
        private final UUID playerId;
        private final Consumer<String> onAnswer;
        private final Runnable onCancel;
        private final long deadline;

        Pending(Plugin owner, UUID playerId, Consumer<String> onAnswer, Runnable onCancel, long deadline) {
            this.owner = owner;
            this.playerId = playerId;
            this.onAnswer = onAnswer;
            this.onCancel = onCancel;
            this.deadline = deadline;
        }

        Plugin owner() {
            return owner;
        }

        UUID playerId() {
            return playerId;
        }

        Consumer<String> onAnswer() {
            return onAnswer;
        }

        Runnable onCancel() {
            return onCancel;
        }

        long deadline() {
            return deadline;
        }
    }
}
