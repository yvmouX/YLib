package cn.yvmou.ylib.dialog;

import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * Dialog 正文条目（不可变），支持纯文本（{@link Type#TEXT}）与物品展示（{@link Type#ITEM}）。
 * <p>
 * 物品展示既可以直接传入 {@link ItemStack}，也可以以声明式字段（材质名、数量、名称、Lore、CustomModelData）描述，
 * 便于纯 YAML 配置零代码复用。
 * </p>
 */
public final class DialogBody {

    /** 正文条目类型。 */
    public enum Type {
        TEXT,
        ITEM
    }

    private final Type type;
    private final String text;
    private final int width;

    private final ItemStack itemStack;
    private final String material;
    private final int amount;
    private final String name;
    private final List<String> lore;
    private final Integer customModelData;
    private final String description;
    private final int descriptionWidth;
    private final boolean showDecorations;
    private final boolean showTooltip;
    private final int height;

    private DialogBody(
            @NotNull Type type,
            @NotNull String text,
            int width,
            @Nullable ItemStack itemStack,
            @Nullable String material,
            int amount,
            @Nullable String name,
            @NotNull List<String> lore,
            @Nullable Integer customModelData,
            @Nullable String description,
            int descriptionWidth,
            boolean showDecorations,
            boolean showTooltip,
            int height
    ) {
        this.type = type;
        this.text = text;
        this.width = width;
        this.itemStack = itemStack == null ? null : itemStack.clone();
        this.material = material;
        this.amount = amount;
        this.name = name;
        this.lore = lore;
        this.customModelData = customModelData;
        this.description = description;
        this.descriptionWidth = descriptionWidth;
        this.showDecorations = showDecorations;
        this.showTooltip = showTooltip;
        this.height = height;
    }

    /**
     * 创建纯文本正文条目（宽度继承所属 {@link DialogSpec#bodyWidth()}）。
     */
    @NotNull
    public static DialogBody text(@NotNull String text) {
        if (text == null) {
            throw new IllegalArgumentException("text must not be null");
        }
        return new DialogBody(
                Type.TEXT, text, -1,
                null, null, 1, null, Collections.<String>emptyList(), null,
                null, -1, true, true, 16
        );
    }

    /**
     * 创建指定宽度的纯文本正文条目（宽度自动钳制至 {@code [40, 1024]}）。
     */
    @NotNull
    public static DialogBody text(@NotNull String text, int width) {
        if (text == null) {
            throw new IllegalArgumentException("text must not be null");
        }
        return new DialogBody(
                Type.TEXT, text, clamp(width, 40, 1024),
                null, null, 1, null, Collections.<String>emptyList(), null,
                null, -1, true, true, 16
        );
    }

    /**
     * 直接以 {@link ItemStack} 创建物品正文条目（使用默认图标尺寸 16×16 且显示装饰与悬浮提示）。
     */
    @NotNull
    public static DialogBody itemStack(@NotNull ItemStack itemStack) {
        return item(itemStack).build();
    }

    /**
     * 基于已有 {@link ItemStack} 创建物品正文构建器。
     */
    @NotNull
    public static ItemBuilder item(@NotNull ItemStack itemStack) {
        if (itemStack == null) {
            throw new IllegalArgumentException("itemStack must not be null");
        }
        return new ItemBuilder(itemStack, null);
    }

    /**
     * 基于声明式材质名创建物品正文构建器（适用于 YAML 配置或无须手写 {@code ItemMeta} 的场景）。
     */
    @NotNull
    public static ItemBuilder item(@NotNull String material) {
        if (material == null || material.trim().isEmpty()) {
            throw new IllegalArgumentException("material must not be blank");
        }
        return new ItemBuilder(null, material.trim());
    }

    @NotNull
    public Type type() {
        return type;
    }

    @NotNull
    public String text() {
        return text;
    }

    /**
     * 对 {@link Type#TEXT} 为文本换行宽度（{@code <= 0} 表示继承 {@link DialogSpec#bodyWidth()}）；
     * 对 {@link Type#ITEM} 为物品图标宽度（默认 16）。
     */
    public int width() {
        return width;
    }

    /**
     * 解析有效宽度：当未显式指定（{@code <= 0}）时回退至 {@code defaultWidth}。
     */
    public int widthOrDefault(int defaultWidth) {
        return width > 0 ? width : defaultWidth;
    }

    /** 返回直接传入的 {@link ItemStack} 副本；若为声明式物品或文本条目则返回 {@code null}。 */
    @Nullable
    public ItemStack itemStack() {
        return itemStack == null ? null : itemStack.clone();
    }

    @Nullable
    public String material() {
        return material;
    }

    public int amount() {
        return amount;
    }

    @Nullable
    public String name() {
        return name;
    }

    @NotNull
    public List<String> lore() {
        return lore;
    }

    @Nullable
    public Integer customModelData() {
        return customModelData;
    }

    @Nullable
    public String description() {
        return description;
    }

    /** 物品右侧说明文字宽度（{@code <= 0} 表示继承 {@link DialogSpec#bodyWidth()}）。 */
    public int descriptionWidth() {
        return descriptionWidth;
    }

    /** 解析有效的物品说明文字宽度。 */
    public int descriptionWidthOrDefault(int defaultWidth) {
        return descriptionWidth > 0 ? descriptionWidth : defaultWidth;
    }

    public boolean showDecorations() {
        return showDecorations;
    }

    public boolean showTooltip() {
        return showTooltip;
    }

    public int height() {
        return height;
    }

    /** 物品正文条目构建器。 */
    public static final class ItemBuilder {

        private final ItemStack itemStack;
        private final String material;
        private int amount = 1;
        private String name;
        private List<String> lore = Collections.emptyList();
        private Integer customModelData;
        private String description;
        private int descriptionWidth = -1;
        private boolean showDecorations = true;
        private boolean showTooltip = true;
        private int width = 16;
        private int height = 16;

        private ItemBuilder(@Nullable ItemStack itemStack, @Nullable String material) {
            this.itemStack = itemStack == null ? null : itemStack.clone();
            this.material = material;
            if (itemStack != null) {
                this.amount = clamp(itemStack.getAmount(), 1, 99);
            }
        }

        @NotNull
        public ItemBuilder amount(int amount) {
            this.amount = clamp(amount, 1, 99);
            return this;
        }

        @NotNull
        public ItemBuilder name(@Nullable String name) {
            this.name = name;
            return this;
        }

        @NotNull
        public ItemBuilder lore(@Nullable List<String> lore) {
            if (lore == null || lore.isEmpty()) {
                this.lore = Collections.emptyList();
            } else {
                List<String> copy = new ArrayList<String>(lore.size());
                for (String line : lore) {
                    if (line != null) {
                        copy.add(line);
                    }
                }
                this.lore = Collections.unmodifiableList(copy);
            }
            return this;
        }

        @NotNull
        public ItemBuilder lore(@NotNull String... lines) {
            return lore(lines == null ? Collections.<String>emptyList() : Arrays.asList(lines));
        }

        @NotNull
        public ItemBuilder customModelData(@Nullable Integer customModelData) {
            this.customModelData = customModelData;
            return this;
        }

        @NotNull
        public ItemBuilder description(@Nullable String description) {
            this.description = description;
            return this;
        }

        @NotNull
        public ItemBuilder description(@Nullable String description, int descriptionWidth) {
            this.description = description;
            this.descriptionWidth = clamp(descriptionWidth, 40, 1024);
            return this;
        }

        @NotNull
        public ItemBuilder descriptionWidth(int descriptionWidth) {
            this.descriptionWidth = clamp(descriptionWidth, 40, 1024);
            return this;
        }

        @NotNull
        public ItemBuilder showDecorations(boolean showDecorations) {
            this.showDecorations = showDecorations;
            return this;
        }

        @NotNull
        public ItemBuilder showTooltip(boolean showTooltip) {
            this.showTooltip = showTooltip;
            return this;
        }

        @NotNull
        public ItemBuilder width(int width) {
            this.width = clamp(width, 1, 256);
            return this;
        }

        @NotNull
        public ItemBuilder height(int height) {
            this.height = clamp(height, 1, 256);
            return this;
        }

        @NotNull
        public ItemBuilder size(int width, int height) {
            this.width = clamp(width, 1, 256);
            this.height = clamp(height, 1, 256);
            return this;
        }

        @NotNull
        public DialogBody build() {
            return new DialogBody(
                    Type.ITEM, "", width,
                    itemStack, material, amount, name, lore, customModelData,
                    description, descriptionWidth, showDecorations, showTooltip, height
            );
        }
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
