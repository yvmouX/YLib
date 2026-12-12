package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.event.inventory.InventoryType;

import java.util.Locale;

/**
 * 菜单支持的容器类型（覆盖箱子及各类非箱子原版容器）。
 * <p>
 * {@link #CHEST} 按 {@code 9 × (1..6)} 行数创建容器；其余类型按各自固定行列校验布局并通过
 * {@link InventoryType} 创建容器（跨版本缺失的 {@link InventoryType} 自动平滑降级至 {@link InventoryType#CHEST}）。
 */
public enum MenuContainerType {

    CHEST(9, 1, 6, "CHEST"),
    HOPPER(5, 1, 1, "HOPPER"),
    DISPENSER(3, 3, 3, "DISPENSER"),
    DROPPER(3, 3, 3, "DROPPER"),
    WORKBENCH(3, 3, 3, "WORKBENCH"),
    FURNACE(3, 1, 1, "FURNACE"),
    BLAST_FURNACE(3, 1, 1, "BLAST_FURNACE"),
    SMOKER(3, 1, 1, "SMOKER"),
    BREWING(5, 1, 1, "BREWING"),
    SHULKER_BOX(9, 3, 3, "SHULKER_BOX"),
    BARREL(9, 3, 3, "BARREL"),
    ENDER_CHEST(9, 3, 3, "ENDER_CHEST"),
    ANVIL(3, 1, 1, "ANVIL"),
    CARTOGRAPHY(3, 1, 1, "CARTOGRAPHY"),
    GRINDSTONE(3, 1, 1, "GRINDSTONE"),
    LOOM(4, 1, 1, "LOOM"),
    SMITHING(3, 1, 1, "SMITHING"),
    STONECUTTER(2, 1, 1, "STONECUTTER"),
    BEACON(1, 1, 1, "BEACON"),
    ENCHANTING(2, 1, 1, "ENCHANTING"),
    MERCHANT(3, 1, 1, "MERCHANT");

    private final int columns;
    private final int minRows;
    private final int maxRows;
    private final String bukkitTypeName;
    private volatile InventoryType resolvedType;
    private volatile boolean typeResolved;

    MenuContainerType(int columns, int minRows, int maxRows, String bukkitTypeName) {
        this.columns = columns;
        this.minRows = minRows;
        this.maxRows = maxRows;
        this.bukkitTypeName = bukkitTypeName;
    }

    private static InventoryType resolveInventoryType(String name) {
        try {
            return InventoryType.valueOf(name);
        } catch (IllegalArgumentException missing) {
            try {
                return InventoryType.CHEST;
            } catch (Throwable headless) {
                return null;
            }
        } catch (Throwable headless) {
            return null;
        }
    }

    /** 每行槽位数（列数）。 */
    public int columns() {
        return columns;
    }

    /** 允许的最少行数。 */
    public int minRows() {
        return minRows;
    }

    /** 允许的最多行数。 */
    public int maxRows() {
        return maxRows;
    }

    /** 是否为按行数创建的可变高度箱子容器。 */
    public boolean isChest() {
        return this == CHEST;
    }

    /** 固定大小容器的槽位数；可变高度箱子（{@link #CHEST}）返回 {@code -1}。 */
    public int fixedSize() {
        return minRows == maxRows ? columns * maxRows : -1;
    }

    /**
     * 对应的 Bukkit {@link InventoryType}（首次调用懒加载，避免在无头 Paper 1.21.4+/26.3 单测期
     * 触发 {@code InventoryType.<clinit>}；旧版本缺失类型退回 {@link InventoryType#CHEST}，
     * 无头环境无法初始化 {@link InventoryType} 时安全返回 {@code null}）。
     */
    public InventoryType bukkitType() {
        if (!typeResolved) {
            resolvedType = resolveInventoryType(bukkitTypeName);
            typeResolved = true;
        }
        return resolvedType;
    }

    /** 原始 Bukkit 容器类型名。 */
    public String bukkitTypeName() {
        return bukkitTypeName;
    }

    /**
     * 解析容器类型名（大小写不敏感，支持 {@code -}/空格与常见别名）；无法识别时返回 {@code null}。
     */
    public static MenuContainerType parse(String raw) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String norm = raw.trim().toUpperCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if (norm.startsWith("MINECRAFT:")) {
            norm = norm.substring("MINECRAFT:".length());
        }
        if ("CHEST".equals(norm) || "DOUBLE_CHEST".equals(norm)
                || norm.startsWith("GENERIC_9X") || norm.startsWith("CHEST_9X")) {
            return CHEST;
        }
        if ("GENERIC_3X3".equals(norm)) {
            return DISPENSER;
        }
        if ("CRAFTING".equals(norm) || "CRAFTING_TABLE".equals(norm)) {
            return WORKBENCH;
        }
        if ("BREWING_STAND".equals(norm)) {
            return BREWING;
        }
        if ("SHULKER".equals(norm)) {
            return SHULKER_BOX;
        }
        if ("CARTOGRAPHY_TABLE".equals(norm)) {
            return CARTOGRAPHY;
        }
        if ("SMITHING_TABLE".equals(norm)) {
            return SMITHING;
        }
        if ("ENCHANTMENT".equals(norm) || "ENCHANTMENT_TABLE".equals(norm) || "ENCHANTING_TABLE".equals(norm)) {
            return ENCHANTING;
        }
        for (MenuContainerType candidate : values()) {
            if (candidate.name().equals(norm)) {
                return candidate;
            }
        }
        return null;
    }

    /** 解析容器类型名；为空或无法识别时返回 {@code fallback}。 */
    public static MenuContainerType parseOrDefault(String raw, MenuContainerType fallback) {
        MenuContainerType parsed = parse(raw);
        return parsed != null ? parsed : (fallback == null ? CHEST : fallback);
    }
}
