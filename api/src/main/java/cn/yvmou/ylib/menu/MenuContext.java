package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

/**
 * 回调上下文：点击回调、占位符求值、{@code visible()} 判断都用它。
 * <p>
 * 三处共用同一个接口是刻意的——它们要的东西高度重叠（谁在看、第几页、这个符号占哪些格），
 * 分成三个接口只会让「占位符里想读 session」这类需求落空。
 * <p>
 * <b>渲染期的字段是 {@code null} / 空</b>：占位符在「打开 / 刷新」时求值，那时既没有点击也没有事件，
 * 因此 {@link #clickType()} 与 {@link #event()} 返回 {@code null}，{@link #slot()} 返回 {@code null}。
 * 写占位符时不要依赖它们——它们只在点击回调里有值。
 */
public interface MenuContext {

    /** 打开这个界面的玩家。 */
    Player viewer();

    /** 这次点击的类型；渲染期（占位符求值）为 {@code null}。 */
    ClickType clickType();

    /** 原始点击事件，给「需要读光标物品 / 点击的格子」的回调；渲染期为 {@code null}。 */
    InventoryClickEvent event();

    /** 对界面整体的操作（close / refresh / open）。 */
    MenuControl menu();

    /** **跨「打开」的持久状态**（页码、筛选条件）。{@code close()} 不会销毁它，见 {@link MenuSession}。 */
    MenuSession session();

    /**
     * 当前符号占据的全部槽位，按布局的阅读顺序（先上后下、先左后右）。
     * <p>
     * 渲染期与点击回调里都有值——{@link #indexInSymbol(Slot)} 就是靠它的顺序换算的。
     */
    List<Slot> symbolSlots();

    /** 点击落在哪个槽位；渲染期为 {@code null}。 */
    Slot slot();

    // ---------- 分页便捷入口（等价于 session() 里对应方法，少写一层） ----------

    /** 当前页，0 起。 */
    int page();

    /** 写入当前页；只校验 {@code >= 0}，上界由 {@link #pageCount()} 决定。 */
    void page(int page);

    /** 当前符号的每页条数（= 它在布局里占的格数）；当前符号不是分页符号时为该符号的槽位数。 */
    int perPage();

    /**
     * 当前符号**这一页实际取到的条目数**；不是分页符号时为 {@code -1}。
     * <p>
     * 与 {@link #perPage()} 的区别：那是「能放几格」，这是「真放了几条」。总条数未知的数据源
     * （{@code total()} 返回 -1）只能靠它判断有没有下一页——取满了才可能有下一页。
     */
    default int pageSize() {
        return -1;
    }

    /** 总页数；数据源{@code total()} 返回 -1（未知）时也返回 -1。 */
    int pageCount();

    /**
     * 槽位 → **页内下标**。
     * <p>
     * 等价于 {@code symbolSlots().indexOf(slot)}，但由框架直接算出，使用者不必自己反查——
     * 分页条目的全局下标是 {@code page() * perPage() + indexInSymbol(slot)}。
     */
    int indexInSymbol(Slot slot);

    // ---------- Menu v2 上下文扩展（参数 / 多布局 / 热键 / 插件归属 / 统一文本展开） ----------

    /** 打开菜单时传入（或菜单默认声明）的只读参数表。 */
    default Map<String, String> args() {
        return Collections.emptyMap();
    }

    /** 取指定参数值；不存在时返回 {@code null}。 */
    default String arg(String key) {
        return arg(key, null);
    }

    /** 取指定参数值；不存在时返回 {@code fallback}。 */
    default String arg(String key, String fallback) {
        if (key == null) {
            return fallback;
        }
        Map<String, String> current = args();
        if (current == null) {
            return fallback;
        }
        String value = current.get(key);
        return value == null ? fallback : value;
    }

    /** 当前所在多布局页下标，0 起。 */
    default int layoutIndex() {
        return 0;
    }

    /** 菜单总布局页数（单布局菜单返回 1）。 */
    default int layoutCount() {
        return 1;
    }

    /** 数字快捷键（0..8）；非数字键点击或渲染期返回 {@code -1}。 */
    default int hotbarButton() {
        InventoryClickEvent clickEvent = event();
        return clickEvent == null ? -1 : clickEvent.getHotbarButton();
    }

    /** 当前菜单归属的宿主插件；离线或无归属时返回 {@code null}。 */
    default Plugin plugin() {
        return null;
    }

    /**
     * 统一展开文本中的菜单内置占位符（{@code {player}} / {@code {page}} / {@code {pages}} /
     * {@code {layout}} / {@code {layouts}} / {@code {meta.*}} / {@code {arg.*}}）与外部 SPI 占位符。
     */
    default String resolveText(String raw) {
        if (raw == null || raw.isEmpty()) {
            return raw;
        }
        String resolved = raw;
        if (resolved.indexOf('{') >= 0) {
            Map<String, String> vars = new LinkedHashMap<String, String>();
            Player viewer = viewer();
            if (viewer != null && viewer.getName() != null) {
                vars.put("player", viewer.getName());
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
                        vars.putIfAbsent(entry.getKey(), entry.getValue());
                    }
                }
            }
            resolved = Placeholders.apply(resolved, vars);
        }
        return MenuSpiRegistry.resolvePlaceholders(plugin(), viewer(), resolved, this);
    }
}
