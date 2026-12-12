package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.action.ActionRouteMap;
import cn.yvmou.ylib.menu.condition.MenuCondition;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;

/**
 * 单个符号的一个条件态图标规格（不可变）。
 * <p>
 * 同一符号可按优先级配置多个 {@link MenuIconState}；渲染时自顶向下取首个 {@link #matches(MenuContext)}
 * 成立的条目展示其物品（或动画帧）并在点击时优先路由其 {@link #actions()}。
 * {@link #condition()} 为 {@code null} 表示兜底态（始终匹配）。
 */
public final class MenuIconState {

    private final String id;
    private final MenuCondition condition;
    private final Items items;
    private final List<Items> frames;
    private final ActionRouteMap actions;
    private final int updateTicks;

    public MenuIconState(String id, MenuCondition condition, Items items, List<Items> frames,
                         ActionRouteMap actions, int updateTicks) {
        this.id = id;
        this.condition = condition;
        List<Items> safeFrames = sanitizeFrames(frames);
        this.frames = safeFrames;
        this.items = items != null ? items : (safeFrames.isEmpty() ? null : safeFrames.get(0));
        this.actions = actions == null ? ActionRouteMap.EMPTY : actions;
        this.updateTicks = Math.max(0, updateTicks);
    }

    private static List<Items> sanitizeFrames(List<Items> raw) {
        if (raw == null || raw.isEmpty()) {
            return Collections.emptyList();
        }
        List<Items> copy = new ArrayList<Items>(raw.size());
        for (Items frame : raw) {
            if (frame != null) {
                copy.add(frame);
            }
        }
        return copy.isEmpty() ? Collections.<Items>emptyList() : Collections.unmodifiableList(copy);
    }

    /** 快捷构造无动画、无动作的条件态图标。 */
    public static MenuIconState of(MenuCondition condition, Items items) {
        return new MenuIconState(null, condition, items, null, ActionRouteMap.EMPTY, 0);
    }

    /** 快捷构造带点击路由的条件态图标。 */
    public static MenuIconState of(MenuCondition condition, Items items, ActionRouteMap actions) {
        return new MenuIconState(null, condition, items, null, actions, 0);
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 可选标识名（用于调试或区分状态）；可能为 {@code null}。 */
    public String id() {
        return id;
    }

    /** 命中条件；{@code null} 表示兜底态（总是匹配）。 */
    public MenuCondition condition() {
        return condition;
    }

    /** 主物品定义；若仅提供了帧列表，返回首帧。 */
    public Items items() {
        return items;
    }

    /** 动画帧列表（不可变）；无动画时为空表或单元素表。 */
    public List<Items> frames() {
        return frames;
    }

    /** 本状态专属的分键位点击动作路由表（永不为 {@code null}）。 */
    public ActionRouteMap actions() {
        return actions;
    }

    /** 本状态期望的定时刷新周期（tick）；{@code 0} 表示沿用符号或菜单默认周期。 */
    public int updateTicks() {
        return updateTicks;
    }

    /** 判断本条件态是否在给定上下文下命中。 */
    public boolean matches(MenuContext ctx) {
        return condition == null || condition.test(ctx);
    }

    /** 是否包含多帧动画。 */
    public boolean isAnimated() {
        return frames.size() > 1;
    }

    /** 是否有可渲染的物品或帧。 */
    public boolean hasVisual() {
        return items != null || !frames.isEmpty();
    }

    /** 是否绑定了专属动作路由。 */
    public boolean hasActions() {
        return !actions.isEmpty();
    }

    /** 按帧下标取当前应展示的 {@link Items}（自动循环取模）。 */
    public Items itemAtFrame(int frameIndex) {
        if (!frames.isEmpty()) {
            int size = frames.size();
            int mod = frameIndex % size;
            return frames.get(mod < 0 ? mod + size : mod);
        }
        return items;
    }

    /** {@link MenuIconState} 构建器。 */
    public static final class Builder {

        private String id;
        private MenuCondition condition;
        private Items items;
        private List<Items> frames;
        private ActionRouteMap actions = ActionRouteMap.EMPTY;
        private int updateTicks;

        public Builder id(String id) {
            this.id = id;
            return this;
        }

        public Builder condition(MenuCondition condition) {
            this.condition = condition;
            return this;
        }

        public Builder items(Items items) {
            this.items = items;
            return this;
        }

        public Builder items(Items.Builder builder) {
            this.items = builder == null ? null : builder.build();
            return this;
        }

        public Builder frames(List<Items> frames) {
            this.frames = frames;
            return this;
        }

        public Builder frames(Items.Builder... builders) {
            if (builders == null || builders.length == 0) {
                this.frames = null;
                return this;
            }
            List<Items> built = new ArrayList<Items>(builders.length);
            for (Items.Builder builder : builders) {
                if (builder != null) {
                    built.add(builder.build());
                }
            }
            this.frames = built;
            return this;
        }

        public Builder frames(Items... items) {
            this.frames = items == null ? null : Arrays.asList(items);
            return this;
        }

        public Builder actions(ActionRouteMap actions) {
            this.actions = actions == null ? ActionRouteMap.EMPTY : actions;
            return this;
        }

        public Builder updateTicks(int updateTicks) {
            this.updateTicks = Math.max(0, updateTicks);
            return this;
        }

        public MenuIconState build() {
            return new MenuIconState(id, condition, items, frames, actions, updateTicks);
        }
    }
}
