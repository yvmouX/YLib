package cn.yvmou.ylib.menu.spi;

import cn.yvmou.ylib.menu.MenuContext;
import org.bukkit.inventory.ItemStack;

/**
 * 自定义物品提供者 SPI（按前缀注册，例如 {@code ce}、{@code ia}、{@code mm}）。
 * <p>
 * 用于将 {@code ce:pt:forge_token} 这类带前缀的物品表达式解析为成品 {@link ItemStack}，
 * 并在 {@code has_item} / {@code take_item} 场景下判断玩家背包中的物品是否匹配指定 ID。
 */
@FunctionalInterface
public interface MenuItemProvider {

    /**
     * 按外部物品 ID 解析为成品 {@link ItemStack}；找不到时返回 {@code null}。
     *
     * @param id  去掉前缀与冒号后的物品标识（例如 {@code pt:forge_token}）
     * @param ctx 当前菜单上下文；无上下文解析时可能为 {@code null}
     * @return 解析出的物品实例，或 {@code null}
     */
    ItemStack resolve(String id, MenuContext ctx);

    /**
     * 判断指定物品堆叠是否匹配该外部物品 ID。
     * <p>
     * 默认实现调用 {@link #resolve(String, MenuContext)} 并通过 {@link ItemStack#isSimilar(ItemStack)} 比对；
     * 建议外部物品插件覆写为基于 PDC / CustomID 的轻量判定，避免反复构造模板物品。
     */
    default boolean matches(ItemStack stack, String id, MenuContext ctx) {
        if (stack == null) {
            return false;
        }
        ItemStack expected = resolve(id, ctx);
        return expected != null && expected.isSimilar(stack);
    }
}
