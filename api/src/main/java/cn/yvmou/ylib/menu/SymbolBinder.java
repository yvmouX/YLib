package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.action.ActionRouteMap;
import cn.yvmou.ylib.menu.condition.MenuCondition;
import cn.yvmou.ylib.menu.internal.SymbolState;
import org.bukkit.inventory.ItemStack;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.function.Function;
import java.util.function.Predicate;

/**
 * 一个符号的声明入口：{@code declare()} 里对同一符号的调用全部链在它身上。
 * <p>
 * 物品可由 {@link #of(Items.Builder)}、{@link #icon(MenuCondition, Items.Builder)}、{@link #frames(Items.Builder...)}
 * 或 {@link #pageItems} 提供，{@link #ph} / {@link #visible} / {@link #update(int)} / {@link #slots(int...)} /
 * {@link #actions(ActionRouteMap)} / {@link #onClick} / {@link #onItemDrop} 负责行为与动态修饰。
 */
public final class SymbolBinder {

    private final SymbolState state;

    SymbolBinder(SymbolState state) {
        this.state = state;
    }

    /** 固定物品的外观（名字与 lore 里可以含 {@code {占位符}}）。 */
    public SymbolBinder of(Items.Builder builder) {
        if (builder == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 of(...) 传了 null");
        }
        if (state.isPaged()) {
            throw new MenuConfigException("符号 '" + state.symbol()
                    + "' 同时声明了 pageItems 与静态物品，语义冲突");
        }
        state.items(builder.build());
        return this;
    }

    /** 成品物品：不再解析占位符，也不再重新构造（每次渲染给的都是这一份的克隆）。 */
    public SymbolBinder of(ItemStack stack) {
        return of(Items.of(stack));
    }

    /** 追加一条多态条件态图标（渲染时自顶向下命中首个条件成立的项）。 */
    public SymbolBinder icon(MenuCondition condition, Items.Builder builder) {
        if (builder == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 icon(...) 传了 null 物品");
        }
        return icon(MenuIconState.of(condition, builder.build()));
    }

    /** 追加一条带独立点击路由的多态条件态图标。 */
    public SymbolBinder icon(MenuCondition condition, Items.Builder builder, ActionRouteMap actions) {
        if (builder == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 icon(...) 传了 null 物品");
        }
        return icon(MenuIconState.of(condition, builder.build(), actions));
    }

    /** 追加一条完整配置的 {@link MenuIconState}。 */
    public SymbolBinder icon(MenuIconState iconState) {
        if (iconState == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 icon(...) 传了 null");
        }
        if (state.isPaged()) {
            throw new MenuConfigException("符号 '" + state.symbol()
                    + "' 同时声明了 pageItems 与条件态图标，语义冲突");
        }
        state.addConditionalIcon(iconState);
        return this;
    }

    /** 声明符号级帧动画（多个 {@link Items.Builder} 轮播）。 */
    public SymbolBinder frames(Items.Builder... builders) {
        if (builders == null || builders.length == 0) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 frames(...) 不能为空");
        }
        if (state.isPaged()) {
            throw new MenuConfigException("符号 '" + state.symbol()
                    + "' 同时声明了 pageItems 与帧动画，语义冲突");
        }
        List<Items> built = new ArrayList<Items>(builders.length);
        for (Items.Builder builder : builders) {
            if (builder != null) {
                built.add(builder.build());
            }
        }
        if (built.isEmpty()) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 frames(...) 全为 null");
        }
        state.frames(built);
        return this;
    }

    /** 声明符号级帧动画（已构建的 {@link Items} 列表）。 */
    public SymbolBinder frames(List<Items> frames) {
        if (frames == null || frames.isEmpty()) {
            return this;
        }
        if (state.isPaged()) {
            throw new MenuConfigException("符号 '" + state.symbol()
                    + "' 同时声明了 pageItems 与帧动画，语义冲突");
        }
        state.frames(frames);
        return this;
    }

    /** 设置本符号的定时刷新 / 动画推进周期（tick，{@code 0} 表示不单独轮询）。 */
    public SymbolBinder update(int ticks) {
        state.updateTicks(ticks);
        return this;
    }

    /** 绑定符号级分键位声明式动作路由表。 */
    public SymbolBinder actions(ActionRouteMap routes) {
        state.actionRoutes(routes == null ? ActionRouteMap.EMPTY : routes);
        return this;
    }

    /** 显式绑定直接槽位下标（与 ASCII 布局互补；叠加在所有布局页上）。 */
    public SymbolBinder slots(int... directSlots) {
        state.addDirectSlots(directSlots);
        return this;
    }

    /** 显式绑定直接槽位下标列表。 */
    public SymbolBinder slots(List<Integer> directSlots) {
        state.addDirectSlots(directSlots);
        return this;
    }

    /**
     * 打开时求值的占位符。
     */
    public SymbolBinder ph(String name, Function<MenuContext, String> value) {
        if (value == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的占位符 '" + name + "' 取值函数是 null");
        }
        if (state.isPaged()) {
            throw new MenuConfigException("符号 '" + state.symbol()
                    + "' 是分页符号：条目由数据决定，不能再声明占位符 '" + name + "'");
        }
        state.placeholder(name, value);
        return this;
    }

    /** {@code false} → 该符号的所有槽位回落到 {@code fillEmpty}。 */
    public SymbolBinder visible(Predicate<MenuContext> predicate) {
        if (predicate == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 visible(...) 传了 null");
        }
        state.visible(predicate);
        return this;
    }

    /** 以 {@link MenuCondition} 声明显隐条件（避免与 {@link #visible(Predicate)} 产生 lambda 重载二义性）。 */
    public SymbolBinder visibleWhen(final MenuCondition condition) {
        if (condition == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 visibleWhen(...) 传了 null");
        }
        state.visible(new Predicate<MenuContext>() {
            @Override
            public boolean test(MenuContext ctx) {
                return condition.test(ctx);
            }
        });
        return this;
    }

    /** 全量兜底回调：任何没被更精确规则接住的点击都走它。优先级最低。 */
    public SymbolBinder onClick(ClickHandler handler) {
        requireHandler(handler);
        state.fallbackClick(handler);
        return this;
    }

    /** 精确指定键位。带 Shift 的组合走单独一张表，因此这里注册的是「不按修饰键」的那一种。 */
    public SymbolBinder onClick(ClickKind kind, ClickHandler handler) {
        if (kind == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的点击键位是 null");
        }
        requireHandler(handler);
        state.kindClick(kind, handler);
        return this;
    }

    /** 按精确 {@link ClickType}（含 Shift/Ctrl 修饰键组合）注册点击回调。 */
    public SymbolBinder onClick(ClickType type, ClickHandler handler) {
        if (type == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 ClickType 是 null");
        }
        requireHandler(handler);
        state.exactTypeClick(type, handler);
        return this;
    }

    /** 按 Bukkit 槽位号指定回调：同一个符号想在不同格子上做不同事时用，优先级最高。 */
    public SymbolBinder onClick(Map<Integer, ClickHandler> bySlot) {
        if (bySlot == null) {
            return this;
        }
        for (Map.Entry<Integer, ClickHandler> entry : bySlot.entrySet()) {
            requireHandler(entry.getValue());
            state.slotClick(entry.getKey().intValue(), entry.getValue());
        }
        return this;
    }

    /** 便捷入口：左键（不含 Shift+左键，那一个走 {@link #onShiftLeftClick}）。 */
    public SymbolBinder onLeftClick(ClickHandler handler) {
        return onClick(ClickKind.LEFT, handler);
    }

    /** 便捷入口：右键。 */
    public SymbolBinder onRightClick(ClickHandler handler) {
        return onClick(ClickKind.RIGHT, handler);
    }

    /** 便捷入口：Shift+左键。 */
    public SymbolBinder onShiftLeftClick(ClickHandler handler) {
        requireHandler(handler);
        state.shiftClick(ClickKind.LEFT, handler);
        return this;
    }

    /** 便捷入口：Shift+右键。 */
    public SymbolBinder onShiftRightClick(ClickHandler handler) {
        requireHandler(handler);
        state.shiftClick(ClickKind.RIGHT, handler);
        return this;
    }

    /** 让这一格接收玩家拉进来的物品。 */
    public SymbolBinder onItemDrop(ItemDropHandler handler) {
        if (handler == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的接收物品回调是 null：不接收就不要注册");
        }
        state.itemDrop(handler);
        return this;
    }

    /** 把这个符号变成**分页条目区**：每页条数 = 该符号在布局里出现的格数。 */
    public SymbolBinder pageItems(final Fetcher fetcher) {
        if (fetcher == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 pageItems 数据源是 null");
        }
        return pageItems(new PageSource() {
            @Override
            public List<ItemStack> fetch(org.bukkit.entity.Player viewer, int page, int perPage) {
                return fetcher.fetch(viewer, page, perPage);
            }

            @Override
            public int total(org.bukkit.entity.Player viewer) {
                return -1;
            }
        });
    }

    /** 同上，但由数据源自己报告总条数（{@link PageSource#total}）。 */
    public SymbolBinder pageItems(PageSource source) {
        if (source == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的 pageItems 数据源是 null");
        }
        if (state.items() != null || !state.frames().isEmpty() || !state.conditionalIcons().isEmpty()) {
            throw new MenuConfigException("符号 '" + state.symbol()
                    + "' 同时声明了 pageItems 与静态物品，语义冲突");
        }
        state.pageItems(source);
        return this;
    }

    /** 快捷：上一页按钮（到底了就什么都不做）。 */
    public SymbolBinder previousPage() {
        return onClick(new ClickHandler() {
            @Override
            public void handle(Slot slot, MenuContext ctx) {
                if (ctx.page() > 0) {
                    ctx.page(ctx.page() - 1);
                    ctx.menu().refresh();
                }
            }
        });
    }

    /** 快捷：下一页按钮。 */
    public SymbolBinder nextPage() {
        return onClick(new ClickHandler() {
            @Override
            public void handle(Slot slot, MenuContext ctx) {
                int next = ctx.page() + 1;
                int total = ctx.pageCount();
                boolean allowed = total >= 0 ? next < total : ctx.pageSize() >= ctx.perPage();
                if (allowed) {
                    ctx.page(next);
                    ctx.menu().refresh();
                }
            }
        });
    }

    /** 页码指示器：{@code {page}} 是 1 起的当前页，{@code {pages}} 是总页数（未知时 {@code ?}）。 */
    public SymbolBinder pageIndicator() {
        return ph("page", new Function<MenuContext, String>() {
            @Override
            public String apply(MenuContext ctx) {
                return String.valueOf(ctx.page() + 1);
            }
        }).ph("pages", new Function<MenuContext, String>() {
            @Override
            public String apply(MenuContext ctx) {
                int count = ctx.pageCount();
                return count < 0 ? "?" : String.valueOf(count);
            }
        });
    }

    /** 这个符号声明的槽位（由 {@code MenuBuilder.build()} 回填后才有值）。 */
    List<Slot> slots() {
        return state.slots();
    }

    SymbolState state() {
        return state;
    }

    private void requireHandler(ClickHandler handler) {
        if (handler == null) {
            throw new MenuConfigException("符号 '" + state.symbol() + "' 的点击回调是 null：不想响应就不要注册");
        }
    }
}
