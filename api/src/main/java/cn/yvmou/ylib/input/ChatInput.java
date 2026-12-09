package cn.yvmou.ylib.input;

import cn.yvmou.ylib.input.internal.InputRegistry;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.text.TextRenderer;
import cn.yvmou.ylib.utils.LegacyCodes;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

/**
 * 按插件隔离的聊天栏取值入口：问一个问题，把玩家的下一句话交回所属插件的回调与线程。
 */
public final class ChatInput {

    private ChatInput() {
    }

    /** 为指定插件装配聊天输入调度器与事件监听（共享运行时下事件由 {@code YLibPlugin} 统一监听）。 */
    public static void init(Plugin owner, UniversalScheduler scheduler) {
        InputRegistry.init(owner, scheduler);
    }

    /** 玩家此刻挂着的提问作废，不跑任何回调。 */
    public static void cancel(Player player) {
        InputRegistry.cancel(player == null ? null : player.getUniqueId());
    }

    /** 按插件隔离卸载：仅清理 {@code owner} 发起的提问，绝不影响其他插件。 */
    public static void shutdown(Plugin owner) {
        InputRegistry.shutdown(owner);
    }

    /** 清空全部插件的聊天输入状态（停服或测试收尾用）。 */
    public static void shutdownAll() {
        InputRegistry.shutdownAll();
    }

    /** 开始一次归属于 {@code owner} 的提问；链式配完参数后以 {@link Builder#ask()} 收口。 */
    public static Builder of(Plugin owner, Player player) {
        return new Builder(owner, player);
    }

    /** 一次提问的参数集；{@code ask()} 之后即作废，一次一问。 */
    public static final class Builder {

        private static final long DEFAULT_TIMEOUT_MS = 60_000L;

        private final Plugin owner;
        private final Player player;
        private String prompt;
        private Consumer<String> onAnswer;
        private Runnable onCancel;
        private long timeoutMs = DEFAULT_TIMEOUT_MS;

        private Builder(Plugin owner, Player player) {
            this.owner = owner;
            this.player = player;
        }

        public Builder prompt(String prompt) {
            this.prompt = prompt;
            return this;
        }

        public Builder onAnswer(Consumer<String> onAnswer) {
            this.onAnswer = onAnswer;
            return this;
        }

        public Builder onCancel(Runnable onCancel) {
            this.onCancel = onCancel;
            return this;
        }

        public Builder timeout(long duration, TimeUnit unit) {
            if (unit == null) {
                throw new IllegalArgumentException("ChatInput.timeout 的 unit 是 null");
            }
            if (duration <= 0) {
                throw new IllegalArgumentException("ChatInput.timeout 必须为正，收到 " + duration);
            }
            this.timeoutMs = unit.toMillis(duration);
            return this;
        }

        public void ask() {
            if (owner == null) {
                throw new IllegalArgumentException("ChatInput.of 的 plugin 是 null");
            }
            if (player == null) {
                throw new IllegalArgumentException("ChatInput.of 的 player 是 null");
            }
            if (prompt == null || prompt.trim().isEmpty()) {
                throw new IllegalArgumentException("ChatInput 的 prompt 是空，玩家不知道要答什么");
            }
            InputRegistry.ask(owner, player, renderPrompt(prompt), onAnswer, onCancel, timeoutMs);
        }

        private static String renderPrompt(String raw) {
            try {
                return TextRenderer.render(raw);
            } catch (NoClassDefFoundError noAdventure) {
                String rendered = LegacyCodes.toSection(raw);
                return rendered == null ? "" : rendered;
            }
        }
    }
}
