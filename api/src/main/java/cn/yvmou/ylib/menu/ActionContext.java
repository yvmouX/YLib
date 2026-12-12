package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuActionsHolder;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 动作执行上下文：用于声明式动作流水线、内置动作以及宿主实现的 {@link MenuActions}。
 * <p>
 * 保留既有核心方法不变，并通过 {@code default} 方法扩展了 {@link MenuContext} 访问、
 * 槽位/点击类型、菜单参数、插件归属、统一占位符展开、局部刷新、标题刷新、多布局切换与带参开菜单能力。
 */
public interface ActionContext {

    /** 触发动作的玩家。 */
    Player viewer();

    /** 玩家在这个菜单上的持久状态（页码、布局下标、自定义键值）。 */
    MenuSession session();

    /** 当前页，0 起。 */
    int page();

    /** 写入当前页。 */
    void page(int page);

    /** 原始点击事件：需要读光标物品、点击的格子这类信息时用；非点击生命周期事件中可为 {@code null}。 */
    InventoryClickEvent event();

    /** 关掉这个界面。 */
    void close();

    /** 原地重渲染。 */
    void refresh();

    // ---------- Menu v2 扩展默认方法 ----------

    /** 底层渲染/点击上下文；独立构造的最小上下文可返回 {@code null}。 */
    default MenuContext menuContext() {
        return null;
    }

    /** 菜单整体控制句柄；无视图绑定时可返回 {@code null}。 */
    default MenuControl menu() {
        MenuContext mc = menuContext();
        return mc == null ? null : mc.menu();
    }

    /** 当前点击槽位；非点击上下文返回 {@code null}。 */
    default Slot slot() {
        MenuContext mc = menuContext();
        return mc == null ? null : mc.slot();
    }

    /** 当前点击类型；非点击上下文返回 {@code null}。 */
    default ClickType clickType() {
        MenuContext mc = menuContext();
        return mc == null ? null : mc.clickType();
    }

    /** 打开菜单时传入（或默认声明）的只读参数表。 */
    default Map<String, String> args() {
        MenuContext mc = menuContext();
        return mc == null ? Collections.<String, String>emptyMap() : mc.args();
    }

    /** 当前菜单归属的宿主插件；无归属时返回 {@code null}。 */
    default Plugin plugin() {
        MenuContext mc = menuContext();
        return mc == null ? null : mc.plugin();
    }

    /** 总页数；未知或非分页场景返回 {@code -1}。 */
    default int pageCount() {
        MenuContext mc = menuContext();
        return mc == null ? -1 : mc.pageCount();
    }

    /** 当前多布局页下标，0 起。 */
    default int layoutIndex() {
        MenuContext mc = menuContext();
        if (mc != null) {
            return mc.layoutIndex();
        }
        MenuSession currentSession = session();
        return currentSession == null ? 0 : currentSession.layoutIndex();
    }

    /** 菜单总布局页数（单布局菜单返回 1）。 */
    default int layoutCount() {
        MenuContext mc = menuContext();
        return mc == null ? 1 : mc.layoutCount();
    }

    /**
     * 统一展开文本中的菜单内置占位符（{@code {player}} / {@code {page}} / {@code {pages}} /
     * {@code {layout}} / {@code {layouts}} / {@code {meta.*}} / {@code {arg.*}}）与外部 SPI 占位符。
     */
    default String resolveText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        MenuContext mc = menuContext();
        if (mc != null) {
            String resolved = mc.resolveText(raw);
            Plugin owner = plugin();
            if (owner != null && mc.plugin() == null) {
                resolved = MenuSpiRegistry.resolvePlaceholders(owner, viewer(), resolved, mc);
            }
            return resolved;
        }
        String resolved = raw;
        if (resolved.indexOf('{') >= 0) {
            Map<String, String> vars = new LinkedHashMap<String, String>();
            Player player = viewer();
            if (player != null && player.getName() != null) {
                vars.put("player", player.getName());
            }
            vars.put("page", String.valueOf(page() + 1));
            int pages = pageCount();
            vars.put("pages", pages > 0 ? String.valueOf(pages) : "?");
            vars.put("layout", String.valueOf(layoutIndex() + 1));
            vars.put("layouts", String.valueOf(Math.max(1, layoutCount())));

            MenuSession currentSession = session();
            if (currentSession != null) {
                for (String key : currentSession.keys()) {
                    Object value = currentSession.get(key);
                    if (value != null) {
                        vars.put("meta." + key, String.valueOf(value));
                    }
                }
            }
            Map<String, String> currentArgs = args();
            if (currentArgs != null && !currentArgs.isEmpty()) {
                for (Map.Entry<String, String> entry : currentArgs.entrySet()) {
                    if (entry.getKey() != null && entry.getValue() != null) {
                        vars.put("arg." + entry.getKey(), entry.getValue());
                        if (!vars.containsKey(entry.getKey())) {
                            vars.put(entry.getKey(), entry.getValue());
                        }
                    }
                }
            }
            resolved = Placeholders.apply(resolved, vars);
        }
        return MenuSpiRegistry.resolvePlaceholders(plugin(), viewer(), resolved, null);
    }

    /** 仅重绘指定符号占据的槽位（无视图支持时退化为 {@link #refresh()}）。 */
    default void refreshSymbol(String symbol) {
        MenuControl control = menu();
        if (control != null) {
            control.refreshSymbol(symbol);
        } else {
            refresh();
        }
    }

    /** 仅重绘指定槽位下标集合（无视图支持时退化为 {@link #refresh()}）。 */
    default void refreshSlots(int... slots) {
        MenuControl control = menu();
        if (control != null) {
            control.refreshSlots(slots);
        } else {
            refresh();
        }
    }

    /** 原地刷新当前打开菜单的标题。 */
    default void refreshTitle() {
        MenuControl control = menu();
        if (control != null) {
            control.refreshTitle();
        }
    }

    /** 切换到指定多布局页（0 起）。 */
    default void switchLayout(int index) {
        MenuControl control = menu();
        if (control != null) {
            control.switchLayout(index);
        }
    }

    /** 打开指定菜单并传递参数表（默认经 {@link MenuActionsHolder} 委托当前生效的 {@link MenuActions}）。 */
    default void openMenu(String menuId, Map<String, String> args) {
        Player player = viewer();
        if (player == null || menuId == null || menuId.trim().isEmpty()) {
            return;
        }
        Map<String, String> safeArgs = args == null ? Collections.<String, String>emptyMap() : args;
        MenuActionsHolder.get(plugin()).openMenu(player, menuId, safeArgs);
    }
}
