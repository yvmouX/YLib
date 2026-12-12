package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.spi.MenuBackground;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 一个菜单模板：**布局 + 声明**，就这两件事。
 *
 * <pre>{@code
 * @MenuConfig(path = "gui/adminmenu.yml", version = 1)
 * public final class AdminMenu implements MenuTemplate {
 *
 *     private final QuestService questService;
 *
 *     public AdminMenu(QuestService questService) {
 *         this.questService = questService;
 *     }
 *
 *     @Override
 *     public String[] layout() {
 *         return new String[]{
 *             "#########",
 *             "##`quests`#c#`create`##",
 *             "#########"
 *         };
 *     }
 *
 *     @Override
 *     public void declare(MenuBuilder b) {
 *         b.symbol('#', "border").of(Items.of(Material.GRAY_STAINED_GLASS_PANE).name(" "));
 *         b.symbol("quests", "quests_btn")
 *             .of(Items.of(Material.WRITABLE_BOOK).name("&f任务列表"))
 *             .ph("count", ctx -> String.valueOf(questService.count(ctx.viewer())))
 *             .onClick((slot, ctx) -> new QuestListMenu(questService).open(ctx.viewer()));
 *         b.fillEmpty(Items.filler());
 *     }
 * }
 *
 * // 装配处（onEnable）：注册一次，之后用模板实例打开
 * Menus.register(plugin, new AdminMenu(questService));
 * new AdminMenu(questService).open(player);
 * }</pre>
 *
 * <h2>生命周期：{@code layout()} 与 {@code declare()} 只在注册期各跑一次</h2>
 * 注册时解析布局、执行声明、跑完全部校验，产出一个**不可变**的 {@code MenuDefinition} 全局复用。
 * 由此推出一条硬约束：<b>「按玩家不同」只能写在 {@code ph()} / {@code visible()} / {@code onClick()}
 * 内部，不能写在 {@code declare()} 的 {@code if} 分支里</b>——后者在注册期就定型了，之后永远不变。
 */
public interface MenuTemplate {

    /**
     * 布局表：一行字符串 = 一行槽位（见 {@code 文档/菜单.md}「布局表」）。
     * <p>
     * 单字符符号裸写、多字符符号用反引号包裹（{@code `quests`}）、空白只用于源码对齐；
     * 行数 1..6，每行格数必须等于 {@link #columns()}。
     */
    String[] layout();

    /**
     * 声明每个符号的物品与行为。
     * <p>
     * 布局里出现的每个符号都必须在这里声明，否则注册期报错并指出未知符号与它首次出现的列号。
     */
    void declare(MenuBuilder b);

    /**
     * 菜单唯一注册 ID，用于注册表索引、热重载、注销与 {@link MenuSession} 隔离。
     * <p>
     * 默认返回实现类全名，与按类注册语义一致；同一模板类需按配置动态注册多个独立菜单实例时，
     * 覆写本方法返回唯一非空 ID（如 {@code "yshop:shop:main"}）。
     */
    default String menuId() {
        return getClass().getName();
    }

    /** 容器类型；默认为 {@link MenuContainerType#CHEST}。 */
    default MenuContainerType containerType() {
        return MenuContainerType.CHEST;
    }

    /** 每行格数；箱子界面固定 9，改成别的值只用于自测布局解析。 */
    default int columns() {
        return 9;
    }

    /**
     * 多布局页列表；默认仅包含单页 {@link #layout()}。
     */
    default List<String[]> layouts() {
        return Collections.singletonList(layout());
    }

    /**
     * 标题模板：支持 MiniMessage、{@code &} 色码与 {@code {占位符}}。
     */
    default String title() {
        return "";
    }

    /** 标题动画帧列表；默认仅包含单帧 {@link #title()}。 */
    default List<String> titleFrames() {
        String single = title();
        return single == null ? Collections.<String>emptyList() : Collections.singletonList(single);
    }

    /** 基岩版客户端回退标题；{@code null} 表示沿用普通标题（跳过位图底板）。 */
    default String bedrockTitle() {
        return null;
    }

    /** 菜单位图底板规格（交由 {@link cn.yvmou.ylib.menu.spi.MenuTitleDecorator} 拼接）；默认 {@code null}。 */
    default MenuBackground background() {
        return null;
    }

    /** 标题定时刷新周期（tick）；{@code <= 0} 表示不自动刷新。 */
    default int titleUpdateTicks() {
        return 0;
    }

    /** 符号默认定时刷新周期（tick）；{@code <= 0} 表示不自动轮询。 */
    default int defaultUpdateTicks() {
        return 0;
    }

    /** 菜单声明式生命周期事件规格；默认空规格。 */
    default MenuEventSpec events() {
        return MenuEventSpec.EMPTY;
    }

    /** 菜单默认参数表（可被 {@code Menus.open(..., args)} 或 {@code open_menu} 覆盖）。 */
    default Map<String, String> defaultArgs() {
        return Collections.emptyMap();
    }

    /** 会话 TTL（秒），默认 1800 秒（30 分钟）。 */
    default long sessionTtl() {
        return 1800L;
    }

    /**
     * Adventure {@link net.kyori.adventure.text.Component} 标题（优先级高于 {@link #title()}）。
     * <p>
     * 适用于 Paper / Folia / Canvas 上的 CraftEngine 自定义 GUI 贴图背景、自定义字体偏移与 MiniMessage 富文本标题；
     * 返回 {@code null} 时回退使用 {@link #title()}。
     */
    default net.kyori.adventure.text.Component componentTitle(
            org.bukkit.entity.Player viewer,
            java.util.Map<String, String> titleVars) {
        return null;
    }

    // ---------- 便捷转发 ----------

    /** 给某个玩家打开这个菜单；在本模板已注册的前提下可用（否则抛并提示先 {@code Menus.register}）。 */
    default MenuSession open(org.bukkit.entity.Player viewer) {
        return Menus.open(this, viewer);
    }

    /** 关掉某个玩家正开着的这个菜单。 */
    default void close(org.bukkit.entity.Player viewer) {
        Menus.close(this, viewer);
    }

    /** 原地重渲染某个玩家正开着的这个菜单。 */
    default void refresh(org.bukkit.entity.Player viewer) {
        Menus.refresh(this, viewer);
    }
}
