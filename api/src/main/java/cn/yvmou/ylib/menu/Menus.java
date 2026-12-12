package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.action.ActionFactory;
import cn.yvmou.ylib.menu.action.MenuActionParser;
import cn.yvmou.ylib.menu.condition.ConditionFactory;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import cn.yvmou.ylib.menu.internal.MenuActionsHolder;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import cn.yvmou.ylib.menu.spi.MenuEconomyProvider;
import cn.yvmou.ylib.menu.spi.MenuItemProvider;
import cn.yvmou.ylib.menu.spi.MenuPlaceholderResolver;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.spi.MenuTextRenderer;
import cn.yvmou.ylib.menu.spi.MenuTitleDecorator;
import cn.yvmou.ylib.menu.spi.MenuTitleUpdater;
import cn.yvmou.ylib.menu.yaml.YamlMenuLoader;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.io.File;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.function.BiConsumer;
import java.util.function.Consumer;

/**
 * 菜单的统一入口：**注册**（Java 模板 / 纯 YAML）、**打开**（支持传参）、**热重载**、**SPI 与扩展注册**与**按插件隔离回收**。
 */
public final class Menus {

    private Menus() {
    }

    // ---------- 注册、纯 YAML 加载与派发 ----------

    /** 注册事件派发（共享运行时下由 {@code YLibPlugin} 统一托管，调用本方法保持幂等）。 */
    public static void init(Plugin plugin) {
        MenuRegistry.init(plugin);
    }

    /** 扫描 {@code @MenuConfig}、执行 {@code layout()} / {@code declare()}、合并 yml 并缓存不可变定义。 */
    public static MenuDefinition register(Plugin plugin, MenuTemplate template) {
        return MenuRegistry.register(plugin, template);
    }

    /** 从内存 {@link YamlConfiguration} 加载并注册纯 YAML 菜单。 */
    public static MenuDefinition loadYaml(Plugin plugin, String id, YamlConfiguration yaml) {
        return YamlMenuLoader.loadYaml(plugin, id, yaml);
    }

    /** 从磁盘 YAML 文件加载并注册纯 YAML 菜单（支持后续 {@link #reload}/{@link #reloadAll} 热重载）。 */
    public static MenuDefinition loadYaml(Plugin plugin, File file) {
        return YamlMenuLoader.loadFile(plugin, file);
    }

    /** 递归扫描目录下所有 {@code .yml}/{@code .yaml} 菜单文件并逐一注册（单文件出错自动隔离并记警告）。 */
    public static List<MenuDefinition> loadDirectory(Plugin plugin, File directory) {
        return YamlMenuLoader.loadDirectory(plugin, directory);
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

    /** 按菜单 ID 打开已注册菜单（适用于纯 YAML 与自定义 ID 模板）。 */
    public static MenuSession open(String menuId, Player viewer) {
        return MenuRegistry.open(menuId, viewer);
    }

    /** 按菜单 ID 并携带动态参数 {@code args} 打开已注册菜单。 */
    public static MenuSession open(String menuId, Player viewer, Map<String, String> args) {
        return MenuRegistry.open(menuId, viewer, args);
    }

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

    /** 完整打开入口：同时传入标题变量 {@code titleVars}、参数表 {@code args} 与会话初始化回调。 */
    public static MenuSession open(MenuDefinition definition, Player viewer, Map<String, String> titleVars,
                                   Map<String, String> args, Consumer<MenuSession> state) {
        return MenuRegistry.open(definition, viewer, titleVars, args, state);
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

    /** 完整模板打开入口：同时传入标题变量 {@code titleVars}、参数表 {@code args} 与会话初始化回调。 */
    public static MenuSession open(MenuTemplate template, Player viewer, Map<String, String> titleVars,
                                   Map<String, String> args, Consumer<MenuSession> state) {
        return MenuRegistry.open(template, viewer, titleVars, args, state);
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
     * 按插件隔离卸载：仅清理 {@code plugin} 注册的菜单、视图、session、SPI、自定义条件/动作与回调。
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

    /** 按菜单 ID 热重载单个菜单（兼容 {@code @MenuConfig} 与纯 YAML 磁盘文件）。 */
    public static MenuDefinition reload(Plugin plugin, String menuId) {
        return MenuRegistry.reload(plugin, menuId);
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

    /** 为指定插件登记 yml 声明式动作的宿主覆写实现。 */
    public static void actions(Plugin plugin, MenuActions implementation) {
        MenuActionsHolder.set(plugin, implementation);
    }

    // ---------- Menu v2 SPI 与条件/动作扩展快捷注册（plugin == null 为全局默认） ----------

    /** 按前缀注册自定义物品提供者（如 {@code "ce"}/{@code "ia"}/{@code "mm"}）；传 {@code null} 移除。 */
    public static void itemProvider(Plugin plugin, String prefix, MenuItemProvider provider) {
        MenuSpiRegistry.registerItemProvider(plugin, prefix, provider);
    }

    /** 注册外部占位符解析器（如 PlaceholderAPI）；传 {@code null} 移除。 */
    public static void placeholderResolver(Plugin plugin, MenuPlaceholderResolver resolver) {
        MenuSpiRegistry.registerPlaceholderResolver(plugin, resolver);
    }

    /** 注册自定义文本渲染器覆盖内置默认实现；传 {@code null} 恢复默认。 */
    public static void textRenderer(Plugin plugin, MenuTextRenderer renderer) {
        MenuSpiRegistry.registerTextRenderer(plugin, renderer);
    }

    /** 注册标题位图底板装饰器；传 {@code null} 移除。 */
    public static void titleDecorator(Plugin plugin, MenuTitleDecorator decorator) {
        MenuSpiRegistry.registerTitleDecorator(plugin, decorator);
    }

    /** 注册动态标题更新器；传 {@code null} 移除。 */
    public static void titleUpdater(Plugin plugin, MenuTitleUpdater updater) {
        MenuSpiRegistry.registerTitleUpdater(plugin, updater);
    }

    /** 注册经济提供者；传 {@code null} 移除。 */
    public static void economyProvider(Plugin plugin, MenuEconomyProvider provider) {
        MenuSpiRegistry.registerEconomyProvider(plugin, provider);
    }

    /** 注册自定义条件类型工厂；传 {@code null} 移除。 */
    public static void registerCondition(Plugin plugin, String type, ConditionFactory factory) {
        MenuConditions.register(plugin, type, factory);
    }

    /** 注册自定义动作类型工厂；传 {@code null} 移除。 */
    public static void registerAction(Plugin plugin, String type, ActionFactory factory) {
        MenuActionParser.register(plugin, type, factory);
    }
}
