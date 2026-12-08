package cn.yvmou.ylib.dialog;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * 不可变原生 Dialog 弹窗规格，包含标题、正文、表单控件、按钮布局与交互参数。
 * <p>
 * 默认采用防光标重置配置：{@code pause = false}、{@link DialogAfterAction#NONE}、
 * {@code canCloseWithEscape = true}、{@code columns = 2}、{@code bodyWidth = 340}、
 * {@code buttonWidth = 148}、{@code callbackTimeoutSeconds = 300}。
 * </p>
 * <p>
 * 强制校验 Minecraft 协议约束：不允许同时设置 {@code pause = true} 与 {@link DialogAfterAction#NONE}。
 * </p>
 */
public final class DialogSpec {

    public static final int DEFAULT_COLUMNS = 2;
    public static final int DEFAULT_BODY_WIDTH = 340;
    public static final int DEFAULT_BUTTON_WIDTH = 148;
    public static final int DEFAULT_CALLBACK_TIMEOUT_SECONDS = 300;
    public static final boolean DEFAULT_CAN_CLOSE_WITH_ESCAPE = true;
    public static final boolean DEFAULT_PAUSE = false;
    public static final DialogAfterAction DEFAULT_AFTER_ACTION = DialogAfterAction.NONE;

    private final DialogKind kind;
    private final String title;
    private final String externalTitle;
    private final boolean canCloseWithEscape;
    private final boolean pause;
    private final DialogAfterAction afterAction;
    private final int columns;
    private final int bodyWidth;
    private final int buttonWidth;
    private final int callbackTimeoutSeconds;
    private final List<DialogBody> bodies;
    private final List<DialogInput> inputs;
    private final List<DialogButton> buttons;
    private final DialogButton actionButton;
    private final DialogButton yesButton;
    private final DialogButton noButton;
    private final DialogButton exitButton;

    private DialogSpec(@NotNull Builder builder) {
        if (builder.pause && builder.afterAction == DialogAfterAction.NONE) {
            throw new IllegalArgumentException(
                    "DialogSpec cannot set pause=true with afterAction=NONE (Minecraft rejects this combination); "
                            + "use afterAction=CLOSE or WAIT_FOR_RESPONSE, or keep pause=false."
            );
        }
        this.kind = builder.kind;
        this.title = builder.title;
        this.externalTitle = builder.externalTitle;
        this.canCloseWithEscape = builder.canCloseWithEscape;
        this.pause = builder.pause;
        this.afterAction = builder.afterAction;
        this.columns = builder.columns;
        this.bodyWidth = builder.bodyWidth;
        this.buttonWidth = builder.buttonWidth;
        this.callbackTimeoutSeconds = builder.callbackTimeoutSeconds;
        this.bodies = Collections.unmodifiableList(new ArrayList<DialogBody>(builder.bodies));
        this.inputs = Collections.unmodifiableList(new ArrayList<DialogInput>(builder.inputs));
        this.buttons = Collections.unmodifiableList(new ArrayList<DialogButton>(builder.buttons));
        this.actionButton = builder.actionButton;
        this.yesButton = builder.yesButton;
        this.noButton = builder.noButton;
        this.exitButton = builder.exitButton;
    }

    /** 创建单按钮提示弹窗构建器（{@link DialogKind#NOTICE}）。 */
    @NotNull
    public static Builder notice(@NotNull String title) {
        return builder(DialogKind.NOTICE, title);
    }

    /** 创建双按钮确认弹窗构建器（{@link DialogKind#CONFIRMATION}）。 */
    @NotNull
    public static Builder confirm(@NotNull String title) {
        return builder(DialogKind.CONFIRMATION, title);
    }

    /** 创建多按钮网格弹窗构建器（{@link DialogKind#MULTI_ACTION}）。 */
    @NotNull
    public static Builder multiAction(@NotNull String title) {
        return builder(DialogKind.MULTI_ACTION, title);
    }

    /** 按指定 {@link DialogKind} 创建弹窗构建器。 */
    @NotNull
    public static Builder builder(@NotNull DialogKind kind, @NotNull String title) {
        if (kind == null) {
            throw new IllegalArgumentException("kind must not be null");
        }
        if (title == null) {
            throw new IllegalArgumentException("title must not be null");
        }
        return new Builder(kind, title);
    }

    /** 创建分页多按钮弹窗构建器。 */
    @NotNull
    public static <T> PagedDialogBuilder<T> paged(@NotNull String title, @NotNull List<T> items) {
        return new PagedDialogBuilder<T>(title, items);
    }

    @NotNull
    public DialogKind kind() {
        return kind;
    }

    @NotNull
    public String title() {
        return title;
    }

    @Nullable
    public String externalTitle() {
        return externalTitle;
    }

    public boolean canCloseWithEscape() {
        return canCloseWithEscape;
    }

    public boolean pause() {
        return pause;
    }

    @NotNull
    public DialogAfterAction afterAction() {
        return afterAction;
    }

    public int columns() {
        return columns;
    }

    public int bodyWidth() {
        return bodyWidth;
    }

    public int buttonWidth() {
        return buttonWidth;
    }

    public int callbackTimeoutSeconds() {
        return callbackTimeoutSeconds;
    }

    @NotNull
    public List<DialogBody> bodies() {
        return bodies;
    }

    @NotNull
    public List<DialogInput> inputs() {
        return inputs;
    }

    @NotNull
    public List<DialogButton> buttons() {
        return buttons;
    }

    @Nullable
    public DialogButton actionButton() {
        return actionButton;
    }

    @Nullable
    public DialogButton yesButton() {
        return yesButton;
    }

    @Nullable
    public DialogButton noButton() {
        return noButton;
    }

    @Nullable
    public DialogButton exitButton() {
        return exitButton;
    }

    /** {@link DialogSpec} 流式构建器。 */
    public static final class Builder {

        private final DialogKind kind;
        private String title;
        private String externalTitle;
        private boolean canCloseWithEscape = DEFAULT_CAN_CLOSE_WITH_ESCAPE;
        private boolean pause = DEFAULT_PAUSE;
        private DialogAfterAction afterAction = DEFAULT_AFTER_ACTION;
        private int columns = DEFAULT_COLUMNS;
        private int bodyWidth = DEFAULT_BODY_WIDTH;
        private int buttonWidth = DEFAULT_BUTTON_WIDTH;
        private int callbackTimeoutSeconds = DEFAULT_CALLBACK_TIMEOUT_SECONDS;
        private final List<DialogBody> bodies = new ArrayList<DialogBody>();
        private final List<DialogInput> inputs = new ArrayList<DialogInput>();
        private final List<DialogButton> buttons = new ArrayList<DialogButton>();
        private DialogButton actionButton;
        private DialogButton yesButton;
        private DialogButton noButton;
        private DialogButton exitButton;

        private Builder(@NotNull DialogKind kind, @NotNull String title) {
            this.kind = kind;
            this.title = title;
        }

        @NotNull
        public Builder title(@NotNull String title) {
            if (title == null) {
                throw new IllegalArgumentException("title must not be null");
            }
            this.title = title;
            return this;
        }

        @NotNull
        public Builder externalTitle(@Nullable String externalTitle) {
            this.externalTitle = externalTitle;
            return this;
        }

        @NotNull
        public Builder columns(int columns) {
            this.columns = Math.max(1, columns);
            return this;
        }

        @NotNull
        public Builder bodyWidth(int bodyWidth) {
            this.bodyWidth = clamp(bodyWidth, 40, 1024);
            return this;
        }

        @NotNull
        public Builder buttonWidth(int buttonWidth) {
            this.buttonWidth = clamp(buttonWidth, 40, 1024);
            return this;
        }

        @NotNull
        public Builder canCloseWithEscape(boolean canCloseWithEscape) {
            this.canCloseWithEscape = canCloseWithEscape;
            return this;
        }

        @NotNull
        public Builder pause(boolean pause) {
            this.pause = pause;
            return this;
        }

        @NotNull
        public Builder afterAction(@NotNull DialogAfterAction afterAction) {
            if (afterAction == null) {
                throw new IllegalArgumentException("afterAction must not be null");
            }
            this.afterAction = afterAction;
            return this;
        }

        @NotNull
        public Builder callbackTimeoutSeconds(int seconds) {
            this.callbackTimeoutSeconds = Math.max(1, Math.min(3600, seconds));
            return this;
        }

        // ---------- 正文 ----------

        @NotNull
        public Builder bodyText(@NotNull String text) {
            return body(DialogBody.text(text));
        }

        @NotNull
        public Builder bodyText(@NotNull String text, int width) {
            return body(DialogBody.text(text, width));
        }

        @NotNull
        public Builder bodyItem(@NotNull ItemStack item) {
            return body(DialogBody.itemStack(item));
        }

        @NotNull
        public Builder bodyItem(@NotNull ItemStack item, @Nullable String description) {
            return body(DialogBody.item(item).description(description).build());
        }

        @NotNull
        public Builder bodyItem(@NotNull DialogBody body) {
            return body(body);
        }

        @NotNull
        public Builder body(@NotNull DialogBody body) {
            if (body == null) {
                throw new IllegalArgumentException("body must not be null");
            }
            this.bodies.add(body);
            return this;
        }

        @NotNull
        public Builder bodies(@NotNull Collection<DialogBody> bodies) {
            if (bodies != null) {
                for (DialogBody item : bodies) {
                    if (item != null) {
                        this.bodies.add(item);
                    }
                }
            }
            return this;
        }

        // ---------- 表单输入 ----------

        @NotNull
        public Builder input(@NotNull DialogInput input) {
            if (input == null) {
                throw new IllegalArgumentException("input must not be null");
            }
            this.inputs.add(input);
            return this;
        }

        @NotNull
        public Builder inputs(@NotNull Collection<DialogInput> inputs) {
            if (inputs != null) {
                for (DialogInput item : inputs) {
                    if (item != null) {
                        this.inputs.add(item);
                    }
                }
            }
            return this;
        }

        @NotNull
        public Builder inputText(@NotNull String key, @NotNull String label) {
            return input(DialogInput.text(key, label).build());
        }

        @NotNull
        public Builder inputText(@NotNull String key, @NotNull String label, @Nullable String initial) {
            return input(DialogInput.text(key, label).initial(initial).build());
        }

        @NotNull
        public Builder inputBool(@NotNull String key, @NotNull String label, boolean initial) {
            return input(DialogInput.bool(key, label).initial(initial).build());
        }

        @NotNull
        public Builder inputNumberRange(@NotNull String key, @NotNull String label, float min, float max, float initial) {
            return input(DialogInput.numberRange(key, label, min, max).initial(Float.valueOf(initial)).build());
        }

        @NotNull
        public Builder inputSingleOption(
                @NotNull String key,
                @NotNull String label,
                @NotNull List<DialogInput.Option> options
        ) {
            return input(DialogInput.singleOption(key, label, options).build());
        }

        // ---------- 按钮 ----------

        @NotNull
        public Builder button(@NotNull DialogButton button) {
            if (button == null) {
                throw new IllegalArgumentException("button must not be null");
            }
            this.buttons.add(button);
            return this;
        }

        @NotNull
        public Builder button(@NotNull String label, @NotNull DialogClickHandler handler) {
            return button(DialogButton.of(label).onClick(handler).build());
        }

        @NotNull
        public Builder button(@NotNull String label, @Nullable String tooltip, @NotNull DialogClickHandler handler) {
            return button(DialogButton.of(label).tooltip(tooltip).onClick(handler).build());
        }

        @NotNull
        public Builder buttons(@NotNull Collection<DialogButton> buttons) {
            if (buttons != null) {
                for (DialogButton item : buttons) {
                    if (item != null) {
                        this.buttons.add(item);
                    }
                }
            }
            return this;
        }

        @NotNull
        public Builder actionButton(@Nullable DialogButton button) {
            this.actionButton = button;
            return this;
        }

        @NotNull
        public Builder actionButton(@NotNull String label, @NotNull DialogClickHandler handler) {
            this.actionButton = DialogButton.of(label).onClick(handler).build();
            return this;
        }

        @NotNull
        public Builder yesButton(@Nullable DialogButton button) {
            this.yesButton = button;
            return this;
        }

        @NotNull
        public Builder yesButton(@NotNull String label, @NotNull DialogClickHandler handler) {
            this.yesButton = DialogButton.of(label).onClick(handler).build();
            return this;
        }

        @NotNull
        public Builder noButton(@Nullable DialogButton button) {
            this.noButton = button;
            return this;
        }

        @NotNull
        public Builder noButton(@NotNull String label, @NotNull DialogClickHandler handler) {
            this.noButton = DialogButton.of(label).onClick(handler).build();
            return this;
        }

        @NotNull
        public Builder exitButton(@Nullable DialogButton button) {
            this.exitButton = button;
            return this;
        }

        @NotNull
        public Builder exitButton(@NotNull String label, @NotNull DialogClickHandler handler) {
            this.exitButton = DialogButton.of(label).onClick(handler).build();
            return this;
        }

        @NotNull
        public DialogSpec build() {
            return new DialogSpec(this);
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
