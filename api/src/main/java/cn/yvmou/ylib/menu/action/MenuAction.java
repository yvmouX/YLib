package cn.yvmou.ylib.menu.action;

import cn.yvmou.ylib.menu.ActionContext;

/**
 * 菜单动作执行单元：由 {@link ActionPipeline} 按游标顺序调度执行。
 */
@FunctionalInterface
public interface MenuAction {

    /** 空操作动作。 */
    MenuAction NOOP = new MenuAction() {
        @Override
        public ActionResult execute(ActionContext ctx) {
            return ActionResult.CONTINUE;
        }
    };

    /**
     * 在给定 {@link ActionContext} 中执行本动作并返回控制信号（返回 {@code null} 等同 {@link ActionResult#CONTINUE}）。
     */
    ActionResult execute(ActionContext ctx);
}
