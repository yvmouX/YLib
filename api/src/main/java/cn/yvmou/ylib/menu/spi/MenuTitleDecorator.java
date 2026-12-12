package cn.yvmou.ylib.menu.spi;

import cn.yvmou.ylib.menu.MenuContext;
import org.bukkit.entity.Player;

/**
 * 菜单标题装饰 SPI（宿主用于接入 CraftEngine / ItemsAdder 等位图底板偏移拼接）。
 */
@FunctionalInterface
public interface MenuTitleDecorator {

    /**
     * 基于基础标题与底板配置生成最终标题。
     * <p>
     * 返回值可以是 Adventure {@code Component} 或 {@link String}；返回 {@code null} 表示不做装饰、沿用基础标题。
     *
     * @param viewer        查看菜单的玩家
     * @param baseComponent 已渲染的 Adventure {@code Component} 基础标题；无 Adventure 时可能为 {@code null}
     * @param baseLegacy    已渲染的传统 {@code §} 基础标题字符串
     * @param bg            菜单声明的位图底板规格；无底板时可能为 {@code null}
     * @param ctx           当前菜单上下文；创建容器前调用时可能为 {@code null}
     * @return 装饰后的标题对象（{@code Component} 或 {@link String}），或 {@code null}
     */
    Object decorate(Player viewer, Object baseComponent, String baseLegacy, MenuBackground bg, MenuContext ctx);
}
