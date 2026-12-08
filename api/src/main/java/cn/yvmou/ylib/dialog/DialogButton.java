package cn.yvmou.ylib.dialog;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * Dialog 按钮模型（不可变）。
 * <p>
 * 支持服务端回调（{@link ActionType#CALLBACK}）、客户端静态打开链接（{@link ActionType#OPEN_URL}）、
 * 复制到剪贴板（{@link ActionType#COPY_TO_CLIPBOARD}）、显式关闭当前弹窗（{@link ActionType#CLOSE}）
 * 以及纯展示无动作按钮（{@link ActionType#NONE}）。
 * </p>
 */
public final class DialogButton {

    /** 按钮点击行为类型。 */
    public enum ActionType {
        /** 纯展示无动作。 */
        NONE,
        /** 触发服务端 {@link DialogClickHandler} 回调。 */
        CALLBACK,
        /** 客户端原生打开网页链接（静态 ClickEvent）。 */
        OPEN_URL,
        /** 客户端原生复制文本到剪贴板（静态 ClickEvent）。 */
        COPY_TO_CLIPBOARD,
        /** 显式关闭当前 Dialog（在 {@link DialogAfterAction#NONE} 模式下同样可靠关闭）。 */
        CLOSE
    }

    private final String label;
    private final String tooltip;
    private final Integer width;
    private final String sound;
    private final ActionType actionType;
    private final DialogClickHandler clickHandler;
    private final String actionValue;

    private DialogButton(
            @NotNull String label,
            @Nullable String tooltip,
            @Nullable Integer width,
            @Nullable String sound,
            @NotNull ActionType actionType,
            @Nullable DialogClickHandler clickHandler,
            @Nullable String actionValue
    ) {
        this.label = label;
        this.tooltip = tooltip;
        this.width = width;
        this.sound = sound;
        this.actionType = actionType;
        this.clickHandler = clickHandler;
        this.actionValue = actionValue;
    }

    /** 创建指定文案的按钮构建器（默认行为为 {@link ActionType#NONE}）。 */
    @NotNull
    public static Builder of(@NotNull String label) {
        if (label == null) {
            throw new IllegalArgumentException("Button label must not be null");
        }
        return new Builder(label);
    }

    /** 快捷创建显式关闭弹窗的按钮。 */
    @NotNull
    public static DialogButton closeButton(@NotNull String label) {
        return of(label).close().build();
    }

    /** 快捷创建指定宽度并显式关闭弹窗的按钮。 */
    @NotNull
    public static DialogButton closeButton(@NotNull String label, int width) {
        return of(label).width(width).close().build();
    }

    @NotNull
    public String label() {
        return label;
    }

    @Nullable
    public String tooltip() {
        return tooltip;
    }

    /** 按钮显式宽度；{@code null} 表示继承 {@link DialogSpec#buttonWidth()}。 */
    @Nullable
    public Integer width() {
        return width;
    }

    /** 解析有效按钮宽度；未显式指定时使用 {@code defaultWidth}。 */
    public int widthOrDefault(int defaultWidth) {
        return width != null ? width.intValue() : defaultWidth;
    }

    /**
     * 点击音效名（支持 Bukkit {@code Sound} 枚举名如 {@code UI_BUTTON_CLICK} 或命名空间键如 {@code minecraft:ui.button.click}）。
     * 在服务端回调或关闭触发时于玩家实体线程自动播放。
     */
    @Nullable
    public String sound() {
        return sound;
    }

    @NotNull
    public ActionType actionType() {
        return actionType;
    }

    @Nullable
    public DialogClickHandler clickHandler() {
        return clickHandler;
    }

    /** 对 {@link ActionType#OPEN_URL} 为目标链接，对 {@link ActionType#COPY_TO_CLIPBOARD} 为复制文本，其余为 {@code null}。 */
    @Nullable
    public String actionValue() {
        return actionValue;
    }

    /** 按钮流式构建器。 */
    public static final class Builder {
        private String label;
        private String tooltip;
        private Integer width;
        private String sound;
        private ActionType actionType = ActionType.NONE;
        private DialogClickHandler clickHandler;
        private String actionValue;

        private Builder(@NotNull String label) {
            this.label = label;
        }

        @NotNull
        public Builder label(@NotNull String label) {
            if (label == null) {
                throw new IllegalArgumentException("Button label must not be null");
            }
            this.label = label;
            return this;
        }

        @NotNull
        public Builder tooltip(@Nullable String tooltip) {
            this.tooltip = tooltip;
            return this;
        }

        @NotNull
        public Builder width(@Nullable Integer width) {
            this.width = width == null ? null : Integer.valueOf(Math.max(40, Math.min(1024, width.intValue())));
            return this;
        }

        @NotNull
        public Builder sound(@Nullable String sound) {
            this.sound = sound;
            return this;
        }

        @NotNull
        public Builder onClick(@NotNull DialogClickHandler handler) {
            if (handler == null) {
                throw new IllegalArgumentException("DialogClickHandler must not be null");
            }
            this.actionType = ActionType.CALLBACK;
            this.clickHandler = handler;
            this.actionValue = null;
            return this;
        }

        @NotNull
        public Builder openUrl(@NotNull String url) {
            if (url == null || url.trim().isEmpty()) {
                throw new IllegalArgumentException("url must not be blank");
            }
            this.actionType = ActionType.OPEN_URL;
            this.clickHandler = null;
            this.actionValue = url.trim();
            return this;
        }

        @NotNull
        public Builder copyToClipboard(@NotNull String text) {
            if (text == null) {
                throw new IllegalArgumentException("clipboard text must not be null");
            }
            this.actionType = ActionType.COPY_TO_CLIPBOARD;
            this.clickHandler = null;
            this.actionValue = text;
            return this;
        }

        @NotNull
        public Builder close() {
            this.actionType = ActionType.CLOSE;
            this.clickHandler = null;
            this.actionValue = null;
            return this;
        }

        @NotNull
        public Builder staticNoOp() {
            this.actionType = ActionType.NONE;
            this.clickHandler = null;
            this.actionValue = null;
            return this;
        }

        @NotNull
        public DialogButton build() {
            return new DialogButton(label, tooltip, width, sound, actionType, clickHandler, actionValue);
        }
    }
}
