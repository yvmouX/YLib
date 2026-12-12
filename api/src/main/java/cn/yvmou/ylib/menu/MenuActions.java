package cn.yvmou.ylib.menu;

import org.bukkit.entity.Player;

import java.util.Map;

/**
 * yml 里声明式动作的**宿主侧实现与覆写接口**。
 * <p>
 * 自 Menu v2 起，框架内置开箱默认实现（默认 {@code message} 走 {@link cn.yvmou.ylib.menu.spi.MenuTextRenderer}、
 * {@code playerCommand} 走玩家实体线程、{@code consoleCommand} 走全局线程、{@code openMenu} 按注册表菜单 ID 打开、
 * {@code actionBar}/{@code title}/{@code sound} 自动做 Paper/Spigot 反射适配）。
 * <p>
 * 宿主只需在需要自定义文本前缀、权限审计拦截或自定义菜单路由时，通过 {@link Menus#actions(org.bukkit.plugin.Plugin, MenuActions)}
 * 覆写关心的若干方法；未覆写的方法会自动回落至开箱默认实现。
 *
 * <h2>安全边界</h2>
 * <ul>
 *   <li>{@code player_command} 一律**不带前导斜杠**（yml 里写了也会剥掉）；</li>
 *   <li>{@code console_command} 是提权动作，会在全局 tick 线程以控制台身份执行。</li>
 * </ul>
 */
public interface MenuActions {

    /** {@code type: message}：给玩家发一条文本（占位符已展开）。 */
    default void message(Player viewer, String text) {
    }

    /** {@code type: player_command}：以玩家身份执行一条命令（**已去掉前导斜杠**）。 */
    default void playerCommand(Player viewer, String command) {
    }

    /** {@code type: console_command}：以控制台身份执行一条命令（提权动作）。 */
    default void consoleCommand(String command) {
    }

    /** {@code type: open_menu}：打开另一个菜单；{@code menu} 是 yml 里写的目标菜单名或 ID。 */
    default void openMenu(Player viewer, String menu) {
    }

    // ---------- Menu v2 扩展可选覆写 ----------

    /** {@code type: open_menu}（带参数表重载）：默认转发至 {@link #openMenu(Player, String)}。 */
    default void openMenu(Player viewer, String menu, Map<String, String> args) {
        openMenu(viewer, menu);
    }

    /** {@code type: actionbar}：给玩家发送 ActionBar 文案（占位符已展开）。 */
    default void actionBar(Player viewer, String text) {
    }

    /**
     * {@code type: title}：给玩家发送标题与副标题（占位符已展开）。
     *
     * @param viewer   目标玩家
     * @param title    主标题
     * @param subtitle 副标题
     * @param fadeIn   淡入（tick）
     * @param stay     停留（tick）
     * @param fadeOut  淡出（tick）
     */
    default void title(Player viewer, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
    }

    /**
     * {@code type: sound}：在玩家所在位置播放音效。
     *
     * @param viewer 目标玩家
     * @param sound  音效名（Bukkit 枚举名或命名空间键，如 {@code ui.button.click}）
     * @param volume 音量
     * @param pitch  音高
     */
    default void sound(Player viewer, String sound, float volume, float pitch) {
    }
}
