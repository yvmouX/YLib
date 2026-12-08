package cn.yvmou.ylib.dialog;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 玩家点击 Dialog 按钮时提交的表单输入视图（不可变）。
 * <p>
 * 支持按输入键读取文本、整数、浮点数与布尔值；对数字/布尔控件保留原始类型，对文本输入自动尝试安全解析并在失败时返回默认值。
 * </p>
 */
public final class DialogResponse {

    private static final DialogResponse EMPTY = new DialogResponse(
            Collections.<String, Object>emptyMap(),
            Collections.<String, String>emptyMap()
    );

    private final Map<String, Object> rawValues;
    private final Map<String, String> stringValues;

    private DialogResponse(
            @NotNull Map<String, Object> rawValues,
            @NotNull Map<String, String> stringValues
    ) {
        this.rawValues = rawValues;
        this.stringValues = stringValues;
    }

    /** 返回空响应（无表单输入时复用）。 */
    @NotNull
    public static DialogResponse empty() {
        return EMPTY;
    }

    /**
     * 根据键值对构造不可变表单响应。值为 {@code null} 的条目会被忽略。
     */
    @NotNull
    public static DialogResponse of(@Nullable Map<String, ?> values) {
        if (values == null || values.isEmpty()) {
            return EMPTY;
        }
        Map<String, Object> raw = new LinkedHashMap<String, Object>(values.size());
        Map<String, String> strings = new LinkedHashMap<String, String>(values.size());
        for (Map.Entry<String, ?> entry : values.entrySet()) {
            String key = entry.getKey();
            Object value = entry.getValue();
            if (key == null || value == null) {
                continue;
            }
            raw.put(key, value);
            strings.put(key, formatValue(value));
        }
        if (raw.isEmpty()) {
            return EMPTY;
        }
        return new DialogResponse(
                Collections.unmodifiableMap(raw),
                Collections.unmodifiableMap(strings)
        );
    }

    /** 判断响应中是否包含指定键。 */
    public boolean has(@NotNull String key) {
        return rawValues.containsKey(key);
    }

    /** 是否没有任何输入值。 */
    public boolean isEmpty() {
        return rawValues.isEmpty();
    }

    /**
     * 读取指定键的文本值；不存在时返回 {@code null}。
     */
    @Nullable
    public String getText(@NotNull String key) {
        return stringValues.get(key);
    }

    /**
     * 读取指定键的字符串值；不存在时返回 {@code fallback}。
     */
    @NotNull
    public String getString(@NotNull String key, @NotNull String fallback) {
        String value = stringValues.get(key);
        return value != null ? value : fallback;
    }

    /**
     * 读取指定键的整数值；不存在或无法解析时返回 {@code fallback}。
     */
    public int getInt(@NotNull String key, int fallback) {
        Object value = rawValues.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number) {
            return ((Number) value).intValue();
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return fallback;
        }
        try {
            return Integer.parseInt(text);
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 读取指定键的双精度浮点值；不存在、非数字或非有限值时返回 {@code fallback}。
     */
    public double getDouble(@NotNull String key, double fallback) {
        Object value = rawValues.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number) {
            double d = ((Number) value).doubleValue();
            return Double.isNaN(d) || Double.isInfinite(d) ? fallback : d;
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return fallback;
        }
        try {
            double d = Double.parseDouble(text);
            return Double.isNaN(d) || Double.isInfinite(d) ? fallback : d;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 读取指定键的单精度浮点值；不存在、非数字或非有限值时返回 {@code fallback}。
     */
    public float getFloat(@NotNull String key, float fallback) {
        Object value = rawValues.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Number) {
            float f = ((Number) value).floatValue();
            return Float.isNaN(f) || Float.isInfinite(f) ? fallback : f;
        }
        String text = value.toString().trim();
        if (text.isEmpty()) {
            return fallback;
        }
        try {
            float f = Float.parseFloat(text);
            return Float.isNaN(f) || Float.isInfinite(f) ? fallback : f;
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    /**
     * 读取指定键的布尔值；对文本值仅识别 {@code true} / {@code false}（忽略大小写），其余返回 {@code fallback}。
     */
    public boolean getBoolean(@NotNull String key, boolean fallback) {
        Object value = rawValues.get(key);
        if (value == null) {
            return fallback;
        }
        if (value instanceof Boolean) {
            return ((Boolean) value).booleanValue();
        }
        String text = value.toString().trim().toLowerCase(Locale.ROOT);
        if ("true".equals(text)) {
            return true;
        }
        if ("false".equals(text)) {
            return false;
        }
        return fallback;
    }

    /** 返回全部键与对应字符串表示的只读映射。 */
    @NotNull
    public Map<String, String> asStringMap() {
        return stringValues;
    }

    /** 返回全部已提交的输入键名（只读集合）。 */
    @NotNull
    public Set<String> rawKeys() {
        return rawValues.keySet();
    }

    private static String formatValue(@NotNull Object value) {
        if (value instanceof String) {
            return (String) value;
        }
        if (value instanceof Float || value instanceof Double) {
            double d = ((Number) value).doubleValue();
            if (!Double.isNaN(d) && !Double.isInfinite(d) && d == Math.rint(d)
                    && d >= Long.MIN_VALUE && d <= Long.MAX_VALUE) {
                return Long.toString((long) d);
            }
            return value.toString();
        }
        return value.toString();
    }
}
