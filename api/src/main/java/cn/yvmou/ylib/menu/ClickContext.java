package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.action.ActionPipeline;
import cn.yvmou.ylib.menu.internal.SymbolState;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 点击发生时的 {@link MenuContext}：与渲染期的 {@code MenuView} 实现同一个接口，但多了
 * 「被点的是哪一格、怎么点的、热键下标、命中的条件态图标与原始事件」。
 */
public final class ClickContext implements MenuContext {

    private final MenuView view;
    private final InventoryClickEvent event;
    private final ClickType clickType;
    private final Slot slot;
    private final SymbolState symbol;
    private final MenuIconState iconState;

    public ClickContext(MenuView view, InventoryClickEvent event, ClickType clickType, Slot slot,
                        SymbolState symbol) {
        this(view, event, clickType, slot, symbol, null);
    }

    public ClickContext(MenuView view, InventoryClickEvent event, ClickType clickType, Slot slot,
                        SymbolState symbol, MenuIconState iconState) {
        this.view = view;
        this.event = event;
        this.clickType = clickType;
        this.slot = slot;
        this.symbol = symbol;
        this.iconState = iconState;
    }

    @Override
    public Player viewer() {
        return view.viewer();
    }

    @Override
    public ClickType clickType() {
        return clickType;
    }

    @Override
    public InventoryClickEvent event() {
        return event;
    }

    @Override
    public MenuControl menu() {
        return view;
    }

    @Override
    public MenuSession session() {
        return view.session();
    }

    @Override
    public List<Slot> symbolSlots() {
        return symbol == null ? Collections.<Slot>emptyList() : view.slotsOf(symbol);
    }

    @Override
    public Slot slot() {
        return slot;
    }

    @Override
    public int page() {
        return view.session().page();
    }

    @Override
    public void page(int page) {
        view.page(page);
    }

    @Override
    public int perPage() {
        return view.perPageOf(symbol);
    }

    @Override
    public int pageSize() {
        return view.pageSizeOf(symbol);
    }

    @Override
    public int pageCount() {
        return view.pageCountOf(symbol);
    }

    @Override
    public Map<String, String> args() {
        return view.args();
    }

    @Override
    public String arg(String key) {
        return view.arg(key);
    }

    @Override
    public String arg(String key, String fallback) {
        return view.arg(key, fallback);
    }

    @Override
    public int layoutIndex() {
        return view.layoutIndex();
    }

    @Override
    public int layoutCount() {
        return view.layoutCount();
    }

    @Override
    public int hotbarButton() {
        return event == null ? -1 : event.getHotbarButton();
    }

    @Override
    public Plugin plugin() {
        return view.plugin();
    }

    @Override
    public String resolveText(String raw) {
        return view.resolveTextForSymbol(raw, symbol);
    }

    /** 槽位 → 页内下标。分页条目的全局下标是 {@code page() * perPage() + indexInSymbol(slot)}。 */
    @Override
    public int indexInSymbol(Slot target) {
        if (symbol == null || target == null) {
            return -1;
        }
        List<Slot> slots = view.slotsOf(symbol);
        for (int index = 0; index < slots.size(); index++) {
            if (slots.get(index).index() == target.index()) {
                return index;
            }
        }
        return -1;
    }

    /** 这一格所属的符号；兜底填充物（没有符号）时为 {@code null}。 */
    public SymbolState symbol() {
        return symbol;
    }

    /** 本次渲染命中的多态条件态图标；非条件态符号时为 {@code null}。 */
    public MenuIconState iconState() {
        return iconState;
    }

    /**
     * 解析这一格的点击回调：优先检查渲染命中的 {@link MenuIconState#actions()}，
     * 未命中时回落至符号级回调与路由；均无命中返回 {@code null}。
     */
    public ClickHandler handler() {
        final int hotbar = hotbarButton();
        final Plugin owner = plugin();
        if (iconState != null && iconState.hasActions()) {
            final ActionPipeline pipeline = iconState.actions().resolve(clickType, hotbar);
            if (pipeline != null && !pipeline.isEmpty()) {
                return new ClickHandler() {
                    @Override
                    public void handle(Slot clickedSlot, MenuContext ctx) {
                        pipeline.run(owner, ctx);
                    }
                };
            }
        }
        return symbol == null ? null : symbol.resolve(slot, clickType, hotbar, owner);
    }
}
