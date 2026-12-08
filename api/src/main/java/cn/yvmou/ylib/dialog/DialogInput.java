package cn.yvmou.ylib.dialog;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;

/**
 * Dialog 表单输入控件（不可变），覆盖 Minecraft 原生全部 4 种输入控件：
 * <ul>
 *     <li>{@link Type#TEXT} — 单行或多行文本输入框</li>
 *     <li>{@link Type#BOOLEAN} — 开关复选框</li>
 *     <li>{@link Type#NUMBER_RANGE} — 数值滑块</li>
 *     <li>{@link Type#SINGLE_OPTION} — 单选切换按钮</li>
 * </ul>
 */
public final class DialogInput {

    /** 输入控件类型。 */
    public enum Type {
        TEXT,
        BOOLEAN,
        NUMBER_RANGE,
        SINGLE_OPTION
    }

    /** {@link Type#SINGLE_OPTION} 的单个候选项（不可变）。 */
    public static final class Option {
        private final String id;
        private final String display;
        private final boolean initial;

        private Option(@NotNull String id, @NotNull String display, boolean initial) {
            this.id = id;
            this.display = display;
            this.initial = initial;
        }

        @NotNull
        public static Option of(@NotNull String id) {
            return of(id, id, false);
        }

        @NotNull
        public static Option of(@NotNull String id, @NotNull String display) {
            return of(id, display, false);
        }

        @NotNull
        public static Option of(@NotNull String id, @NotNull String display, boolean initial) {
            if (id == null || id.trim().isEmpty()) {
                throw new IllegalArgumentException("Option id must not be blank");
            }
            if (display == null) {
                throw new IllegalArgumentException("Option display must not be null");
            }
            return new Option(id, display, initial);
        }

        @NotNull
        public String id() {
            return id;
        }

        @NotNull
        public String display() {
            return display;
        }

        public boolean initial() {
            return initial;
        }
    }

    private final Type type;
    private final String key;
    private final String label;
    private final int width;
    private final boolean labelVisible;

    private final String initialText;
    private final int maxLength;
    private final Integer multilineMaxLines;
    private final Integer multilineHeight;

    private final boolean initialBool;
    private final String onTrue;
    private final String onFalse;

    private final float min;
    private final float max;
    private final Float initialFloat;
    private final Float step;
    private final String labelFormat;

    private final List<Option> options;

    private DialogInput(
            @NotNull Type type,
            @NotNull String key,
            @NotNull String label,
            int width,
            boolean labelVisible,
            @Nullable String initialText,
            int maxLength,
            @Nullable Integer multilineMaxLines,
            @Nullable Integer multilineHeight,
            boolean initialBool,
            @NotNull String onTrue,
            @NotNull String onFalse,
            float min,
            float max,
            @Nullable Float initialFloat,
            @Nullable Float step,
            @Nullable String labelFormat,
            @NotNull List<Option> options
    ) {
        this.type = type;
        this.key = key;
        this.label = label;
        this.width = width;
        this.labelVisible = labelVisible;
        this.initialText = initialText;
        this.maxLength = maxLength;
        this.multilineMaxLines = multilineMaxLines;
        this.multilineHeight = multilineHeight;
        this.initialBool = initialBool;
        this.onTrue = onTrue;
        this.onFalse = onFalse;
        this.min = min;
        this.max = max;
        this.initialFloat = initialFloat;
        this.step = step;
        this.labelFormat = labelFormat;
        this.options = options;
    }

    /** 创建文本输入框构建器。 */
    @NotNull
    public static TextBuilder text(@NotNull String key, @NotNull String label) {
        validateKey(key);
        validateLabel(label);
        return new TextBuilder(key, label);
    }

    /** 创建布尔开关构建器。 */
    @NotNull
    public static BoolBuilder bool(@NotNull String key, @NotNull String label) {
        validateKey(key);
        validateLabel(label);
        return new BoolBuilder(key, label);
    }

    /** 创建数值滑块构建器（要求 {@code max > min}）。 */
    @NotNull
    public static NumberRangeBuilder numberRange(@NotNull String key, @NotNull String label, float min, float max) {
        validateKey(key);
        validateLabel(label);
        if (Float.isNaN(min) || Float.isNaN(max) || Float.isInfinite(min) || Float.isInfinite(max) || max <= min) {
            throw new IllegalArgumentException("numberRange requires finite bounds with max > min, got [" + min + ", " + max + "]");
        }
        return new NumberRangeBuilder(key, label, min, max);
    }

    /** 创建单选控件构建器（可随后通过 {@code .option(...)} 添加候选项）。 */
    @NotNull
    public static SingleOptionBuilder singleOption(@NotNull String key, @NotNull String label) {
        validateKey(key);
        validateLabel(label);
        return new SingleOptionBuilder(key, label, Collections.<Option>emptyList());
    }

    /** 创建单选控件构建器并预置候选项列表。 */
    @NotNull
    public static SingleOptionBuilder singleOption(
            @NotNull String key,
            @NotNull String label,
            @NotNull List<Option> options
    ) {
        validateKey(key);
        validateLabel(label);
        if (options == null) {
            throw new IllegalArgumentException("options must not be null");
        }
        return new SingleOptionBuilder(key, label, options);
    }

    @NotNull
    public Type type() {
        return type;
    }

    @NotNull
    public String key() {
        return key;
    }

    @NotNull
    public String label() {
        return label;
    }

    public int width() {
        return width;
    }

    public boolean labelVisible() {
        return labelVisible;
    }

    @Nullable
    public String initialText() {
        return initialText;
    }

    public int maxLength() {
        return maxLength;
    }

    @Nullable
    public Integer multilineMaxLines() {
        return multilineMaxLines;
    }

    @Nullable
    public Integer multilineHeight() {
        return multilineHeight;
    }

    public boolean initialBool() {
        return initialBool;
    }

    @NotNull
    public String onTrue() {
        return onTrue;
    }

    @NotNull
    public String onFalse() {
        return onFalse;
    }

    public float min() {
        return min;
    }

    public float max() {
        return max;
    }

    @Nullable
    public Float initialFloat() {
        return initialFloat;
    }

    @Nullable
    public Float step() {
        return step;
    }

    @Nullable
    public String labelFormat() {
        return labelFormat;
    }

    @NotNull
    public List<Option> options() {
        return options;
    }

    /** 文本输入构建器。 */
    public static final class TextBuilder {
        private final String key;
        private final String label;
        private int width = 220;
        private boolean labelVisible = true;
        private String initial;
        private int maxLength = 64;
        private Integer multilineMaxLines;
        private Integer multilineHeight;

        private TextBuilder(@NotNull String key, @NotNull String label) {
            this.key = key;
            this.label = label;
        }

        @NotNull
        public TextBuilder width(int width) {
            this.width = clamp(width, 40, 1024);
            return this;
        }

        @NotNull
        public TextBuilder labelVisible(boolean labelVisible) {
            this.labelVisible = labelVisible;
            return this;
        }

        @NotNull
        public TextBuilder initial(@Nullable String initial) {
            this.initial = initial;
            return this;
        }

        @NotNull
        public TextBuilder maxLength(int maxLength) {
            this.maxLength = clamp(maxLength, 1, 1024);
            return this;
        }

        @NotNull
        public TextBuilder multiline(@Nullable Integer maxLines, @Nullable Integer height) {
            this.multilineMaxLines = maxLines != null && maxLines.intValue() > 0 ? maxLines : null;
            this.multilineHeight = height != null && height.intValue() > 0 ? height : null;
            return this;
        }

        @NotNull
        public DialogInput build() {
            return new DialogInput(
                    Type.TEXT, key, label, width, labelVisible,
                    initial, maxLength, multilineMaxLines, multilineHeight,
                    false, "true", "false",
                    0f, 1f, null, null, null,
                    Collections.<Option>emptyList()
            );
        }
    }

    /** 布尔开关构建器。 */
    public static final class BoolBuilder {
        private final String key;
        private final String label;
        private boolean initial;
        private String onTrue = "true";
        private String onFalse = "false";

        private BoolBuilder(@NotNull String key, @NotNull String label) {
            this.key = key;
            this.label = label;
        }

        @NotNull
        public BoolBuilder initial(boolean initial) {
            this.initial = initial;
            return this;
        }

        @NotNull
        public BoolBuilder onTrue(@NotNull String onTrue) {
            if (onTrue == null) {
                throw new IllegalArgumentException("onTrue must not be null");
            }
            this.onTrue = onTrue;
            return this;
        }

        @NotNull
        public BoolBuilder onFalse(@NotNull String onFalse) {
            if (onFalse == null) {
                throw new IllegalArgumentException("onFalse must not be null");
            }
            this.onFalse = onFalse;
            return this;
        }

        @NotNull
        public DialogInput build() {
            return new DialogInput(
                    Type.BOOLEAN, key, label, 220, true,
                    null, 64, null, null,
                    initial, onTrue, onFalse,
                    0f, 1f, null, null, null,
                    Collections.<Option>emptyList()
            );
        }
    }

    /** 数值滑块构建器。 */
    public static final class NumberRangeBuilder {
        private final String key;
        private final String label;
        private final float min;
        private final float max;
        private int width = 220;
        private Float initial;
        private Float step;
        private String labelFormat;

        private NumberRangeBuilder(@NotNull String key, @NotNull String label, float min, float max) {
            this.key = key;
            this.label = label;
            this.min = min;
            this.max = max;
        }

        @NotNull
        public NumberRangeBuilder width(int width) {
            this.width = clamp(width, 40, 1024);
            return this;
        }

        @NotNull
        public NumberRangeBuilder initial(@Nullable Float initial) {
            if (initial == null) {
                this.initial = null;
            } else {
                float v = initial.floatValue();
                if (Float.isNaN(v) || Float.isInfinite(v)) {
                    throw new IllegalArgumentException("initial value must be finite");
                }
                this.initial = Float.valueOf(Math.max(min, Math.min(max, v)));
            }
            return this;
        }

        @NotNull
        public NumberRangeBuilder step(@Nullable Float step) {
            if (step == null) {
                this.step = null;
            } else {
                float v = step.floatValue();
                if (Float.isNaN(v) || Float.isInfinite(v) || v <= 0f) {
                    throw new IllegalArgumentException("step must be a positive finite number");
                }
                this.step = step;
            }
            return this;
        }

        @NotNull
        public NumberRangeBuilder labelFormat(@Nullable String labelFormat) {
            this.labelFormat = labelFormat;
            return this;
        }

        @NotNull
        public DialogInput build() {
            return new DialogInput(
                    Type.NUMBER_RANGE, key, label, width, true,
                    null, 64, null, null,
                    false, "true", "false",
                    min, max, initial, step, labelFormat,
                    Collections.<Option>emptyList()
            );
        }
    }

    /** 单选控件构建器。 */
    public static final class SingleOptionBuilder {
        private final String key;
        private final String label;
        private final List<Option> options = new ArrayList<Option>();
        private int width = 220;
        private boolean labelVisible = true;

        private SingleOptionBuilder(@NotNull String key, @NotNull String label, @NotNull Collection<Option> initialOptions) {
            this.key = key;
            this.label = label;
            for (Option option : initialOptions) {
                if (option != null) {
                    this.options.add(option);
                }
            }
        }

        @NotNull
        public SingleOptionBuilder width(int width) {
            this.width = clamp(width, 40, 1024);
            return this;
        }

        @NotNull
        public SingleOptionBuilder labelVisible(boolean labelVisible) {
            this.labelVisible = labelVisible;
            return this;
        }

        @NotNull
        public SingleOptionBuilder option(@NotNull Option option) {
            if (option == null) {
                throw new IllegalArgumentException("option must not be null");
            }
            this.options.add(option);
            return this;
        }

        @NotNull
        public SingleOptionBuilder option(@NotNull String id, @NotNull String display) {
            return option(Option.of(id, display, false));
        }

        @NotNull
        public SingleOptionBuilder option(@NotNull String id, @NotNull String display, boolean initial) {
            return option(Option.of(id, display, initial));
        }

        @NotNull
        public DialogInput build() {
            if (options.isEmpty()) {
                throw new IllegalArgumentException("SingleOption DialogInput '" + key + "' requires at least one option");
            }
            int initialCount = 0;
            for (Option option : options) {
                if (option.initial()) {
                    initialCount++;
                }
            }
            if (initialCount > 1) {
                throw new IllegalArgumentException(
                        "SingleOption DialogInput '" + key + "' cannot have multiple initial options (found " + initialCount + ")");
            }
            return new DialogInput(
                    Type.SINGLE_OPTION, key, label, width, labelVisible,
                    null, 64, null, null,
                    false, "true", "false",
                    0f, 1f, null, null, null,
                    Collections.unmodifiableList(new ArrayList<Option>(options))
            );
        }
    }

    private static void validateKey(@Nullable String key) {
        if (key == null || key.isEmpty()) {
            throw new IllegalArgumentException("DialogInput key must not be empty");
        }
        for (int i = 0; i < key.length(); i++) {
            char c = key.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '_';
            if (!ok) {
                throw new IllegalArgumentException("DialogInput key must match [a-zA-Z0-9_]+: " + key);
            }
        }
    }

    private static void validateLabel(@Nullable String label) {
        if (label == null) {
            throw new IllegalArgumentException("DialogInput label must not be null");
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
