package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuActionsHolder;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 菜单的入口：**注册**（把模板解析成不可变定义）、**打开**与**按插件隔离回收**。
 */
public final class Menus {

    private Menus() {
    }

    // ---------- 注册与派发 ----------

    /** 注册事件派发（共享运行时下由 {@code YLibPlugin} 统一托管，调用本方法保持幂等）。 */
    public static void init(Plugin plugin) {
        MenuRegistry.init(plugin);
    }

    /** 扫描 {@code @MenuConfig}、执行 {@code layout()} / {@code declare()}、合并 yml 并缓存不可变定义。 */
    public static MenuDefinition register(Plugin plugin, MenuTemplate template) {
        return MenuRegistry.register(plugin, template);
    }

    /** 注销已注册的菜单模板，释放定义/模板引用并关闭正在查看该菜单的视图。 */
    public static boolean unregister(MenuTemplate template) {
        return MenuRegistry.unregister(template);
    }

    /** 按 {@link MenuTemplate#menuId()} 注销已注册的菜单。 */
    public static boolean unregister(String menuId) {
        return MenuRegistry.unregister(menuId);
    }

    // ---------- 打开 / 关闭 / 刷新 ----------

    public static MenuSession open(MenuTemplate template, Player viewer) {
        return MenuRegistry.open(template, viewer, Collections.<String, String>emptyMap());
    }

    public static MenuSession open(MenuTemplate template, Player viewer, Map<String, String> titleVars) {
        return MenuRegistry.open(template, viewer, titleVars);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer) {
        return MenuRegistry.open(definition, viewer);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars) {
        return MenuRegistry.open(definition, viewer, titleVars);
    }

    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars,
                                   Consumer<MenuSession> state) {
        return MenuRegistry.open(definition, viewer, titleVars, state);
    }

    public static MenuSession open(MenuTemplate template, Player viewer, Consumer<MenuSession> state) {
        return open(template, viewer, Collections.<String, String>emptyMap(), state);
    }

    public static MenuSession open(MenuTemplate template, Player viewer, Map<String, String> titleVars,
                                   Consumer<MenuSession> state) {
        MenuSession session = session(template, viewer);
        if (state != null) {
            state.accept(session);
        }
        return open(template, viewer, titleVars);
    }

    public static MenuSession session(Class<?> menu, Player viewer) {
        return MenuRegistry.sessionOf(menu, viewer);
    }

    public static MenuSession session(MenuTemplate template, Player viewer) {
        return MenuRegistry.sessionOf(template, viewer);
    }

    public static MenuSession session(String menuId, Player viewer) {
        return MenuRegistry.sessionOf(menuId, viewer);
    }

    public static void close(MenuTemplate template, Player viewer) {
        MenuRegistry.close(template, viewer);
    }

    public static void refresh(MenuTemplate template, Player viewer) {
        MenuRegistry.refresh(template, viewer);
    }

    public static void resetSession(MenuTemplate template, Player viewer) {
        MenuRegistry.resetSession(template, viewer);
    }

    // ---------- 查询 ----------

    public static MenuDefinition definitionOf(MenuTemplate template) {
        return MenuRegistry.definitionOf(template);
    }

    public static MenuDefinition definitionOf(String menuId) {
        return MenuRegistry.definitionOf(menuId);
    }

    /** 全部插件已注册的定义只读快照。 */
    public static List<MenuDefinition> definitions() {
        return MenuRegistry.definitions();
    }

    /** 指定插件已注册的定义只读快照。 */
    public static List<MenuDefinition> definitions(Plugin plugin) {
        return MenuRegistry.definitions(plugin);
    }

    public static MenuDefinition openingOf(Player viewer) {
        return MenuRegistry.openingOf(viewer);
    }

    /**
     * 按插件隔离卸载：仅清理 {@code plugin} 注册的菜单、视图、session 与回调，绝不影响其他插件。
     * （{@code YLib.shutdown(plugin)} 会自动调用本方法）。
     */
    public static void shutdown(Plugin plugin) {
        MenuRegistry.shutdown(plugin);
    }

    /** 清空全部插件的菜单注册与 session（仅供全服停机或测试收尾调用）。 */
    public static void shutdownAll() {
        MenuRegistry.shutdownAll();
    }

    // ---------- 热重载 ----------

    public static MenuDefinition reload(Plugin plugin, MenuTemplate template) {
        return MenuRegistry.reload(plugin, template);
    }

    /** 仅重载 {@code plugin} 归属的全部菜单（传 {@code null} 时重载全部）。 */
    public static int reloadAll(Plugin plugin) {
        return MenuRegistry.reloadAll(plugin);
    }

    // ---------- 按插件隔离的日志、调度与声明式动作 ----------

    /** 为指定插件接管菜单警告日志出口；未设置时自动回落至该插件的 {@code YLib#getLogger()}。 */
    public static void logger(Plugin plugin, Consumer<String> sink) {
        MenuLog.sink(plugin, sink);
    }

    /** 为指定插件注入「下一 tick 执行」实现；未注入时自动回落至该插件的 {@code YLib#getScheduler()}。 */
    public static void scheduler(Plugin plugin, Consumer<Runnable> nextTick) {
        MenuScheduler.register(plugin, nextTick);
    }

    /** 为指定插件注入按玩家实体线程的「下一 tick 执行」实现（Folia / Canvas）。 */
    public static void entityScheduler(Plugin plugin, BiConsumer<Player, Runnable> entityNextTick) {
        MenuScheduler.registerEntity(plugin, entityNextTick);
    }

    /** 为指定插件登记 yml 声明式动作的宿主实现。 */
    public static void actions(Plugin plugin, MenuActions implementation) {
        MenuActionsHolder.set(plugin, implementation);
    }
}
