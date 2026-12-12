package cn.yvmou.ylib.menu.spi;

import cn.yvmou.ylib.menu.MenuContext;
import org.bukkit.entity.Player;

/**
 * 外部占位符解析 SPI（宿主用于桥接 PlaceholderAPI 等占位符系统）。
 */
@FunctionalInterface
public interface MenuPlaceholderResolver {

    /**
     * 解析文本中的外部占位符。
     *
     * @param viewer 当前查看菜单的玩家；无玩家上下文时可能为 {@code null}
     * @param text   待解析文本
     * @param ctx    当前菜单上下文；可能为 {@code null}
     * @return 解析后的文本；返回 {@code null} 时调用方按原文本保留
     */
    String resolve(Player viewer, String text, MenuContext ctx);
}
