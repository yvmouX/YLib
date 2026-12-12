package cn.yvmou.ylib.menu.condition;

import cn.yvmou.ylib.menu.MenuContext;

import java.util.ArrayList;
import java.util.List;

/**
 * 菜单条件断言：用于多态图标切换、打开准入校验与动作流水线 {@code if} 分支。
 */
@FunctionalInterface
public interface MenuCondition {

    /** 恒为真的条件。 */
    MenuCondition ALWAYS_TRUE = new MenuCondition() {
        @Override
        public boolean test(MenuContext ctx) {
            return true;
        }
    };

    /** 恒为假的条件。 */
    MenuCondition ALWAYS_FALSE = new MenuCondition() {
        @Override
        public boolean test(MenuContext ctx) {
            return false;
        }
    };

    /** 在指定菜单上下文中求值该条件。 */
    boolean test(MenuContext ctx);

    /** 逻辑与（短路求值）。 */
    default MenuCondition and(final MenuCondition other) {
        if (other == null || other == ALWAYS_TRUE) {
            return this;
        }
        if (this == ALWAYS_TRUE) {
            return other;
        }
        if (this == ALWAYS_FALSE || other == ALWAYS_FALSE) {
            return ALWAYS_FALSE;
        }
        final MenuCondition self = this;
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                return self.test(ctx) && other.test(ctx);
            }
        };
    }

    /** 逻辑或（短路求值）。 */
    default MenuCondition or(final MenuCondition other) {
        if (other == null || other == ALWAYS_FALSE) {
            return this;
        }
        if (this == ALWAYS_FALSE) {
            return other;
        }
        if (this == ALWAYS_TRUE || other == ALWAYS_TRUE) {
            return ALWAYS_TRUE;
        }
        final MenuCondition self = this;
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                return self.test(ctx) || other.test(ctx);
            }
        };
    }

    /** 逻辑非。 */
    default MenuCondition negate() {
        if (this == ALWAYS_TRUE) {
            return ALWAYS_FALSE;
        }
        if (this == ALWAYS_FALSE) {
            return ALWAYS_TRUE;
        }
        final MenuCondition self = this;
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                return !self.test(ctx);
            }
        };
    }

    /** 将多个条件组合为逻辑与（空列表返回 {@link #ALWAYS_TRUE}）。 */
    static MenuCondition allOf(List<MenuCondition> conditions) {
        if (conditions == null || conditions.isEmpty()) {
            return ALWAYS_TRUE;
        }
        final List<MenuCondition> filtered = new ArrayList<MenuCondition>(conditions.size());
        for (MenuCondition condition : conditions) {
            if (condition == null || condition == ALWAYS_TRUE) {
                continue;
            }
            if (condition == ALWAYS_FALSE) {
                return ALWAYS_FALSE;
            }
            filtered.add(condition);
        }
        if (filtered.isEmpty()) {
            return ALWAYS_TRUE;
        }
        if (filtered.size() == 1) {
            return filtered.get(0);
        }
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                for (MenuCondition condition : filtered) {
                    if (!condition.test(ctx)) {
                        return false;
                    }
                }
                return true;
            }
        };
    }

    /** 将多个条件组合为逻辑或（空列表返回 {@link #ALWAYS_FALSE}）。 */
    static MenuCondition anyOf(List<MenuCondition> conditions) {
        if (conditions == null || conditions.isEmpty()) {
            return ALWAYS_FALSE;
        }
        final List<MenuCondition> filtered = new ArrayList<MenuCondition>(conditions.size());
        for (MenuCondition condition : conditions) {
            if (condition == null || condition == ALWAYS_FALSE) {
                continue;
            }
            if (condition == ALWAYS_TRUE) {
                return ALWAYS_TRUE;
            }
            filtered.add(condition);
        }
        if (filtered.isEmpty()) {
            return ALWAYS_FALSE;
        }
        if (filtered.size() == 1) {
            return filtered.get(0);
        }
        return new MenuCondition() {
            @Override
            public boolean test(MenuContext ctx) {
                for (MenuCondition condition : filtered) {
                    if (condition.test(ctx)) {
                        return true;
                    }
                }
                return false;
            }
        };
    }
}
