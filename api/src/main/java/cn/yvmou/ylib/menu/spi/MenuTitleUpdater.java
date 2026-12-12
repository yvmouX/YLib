package cn.yvmou.ylib.menu.spi;

import cn.yvmou.ylib.menu.MenuView;
import org.bukkit.entity.Player;

/**
 * 已打开菜单的动态标题刷新 SPI（可选：供旧版本服务端用发包覆盖；未注册时默认走反射 {@code InventoryView#setTitle}）。
 */
@FunctionalInterface
public interface MenuTitleUpdater {

    /**
     * 原地更新玩家当前打开的菜单标题。
     *
     * @param viewer         查看菜单的玩家
     * @param view           当前菜单视图
     * @param componentTitle 渲染后的 Adventure {@code Component} 标题；可能为 {@code null}
     * @param legacyTitle    渲染后的传统 {@code §} 标题字符串
     * @return 更新成功返回 {@code true}；返回 {@code false} 时由框架回退到默认实现
     */
    boolean updateTitle(Player viewer, MenuView view, Object componentTitle, String legacyTitle);
}
