package cn.yvmou.ylib.menu.action;

import cn.yvmou.ylib.menu.ActionContext;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.MenuControl;
import cn.yvmou.ylib.menu.MenuSession;
import cn.yvmou.ylib.menu.MenuView;
import cn.yvmou.ylib.menu.internal.ActionBinder;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.List;

/**
 * 不可变游标式动作流水线执行器。
 * <ul>
 *   <li>支持 {@link ActionResult#inline(List)} 无栈嵌套插入游标前端，使 {@code if}/{@code chance}/{@code random}
 *       分支内包含 {@code delay} 或 {@code break} 时仍按预期暂停、续跑或中止；</li>
 *   <li>遇到 {@link ActionResult.Kind#DELAY} 时通过 {@link MenuScheduler#runLater(Plugin, Player, Runnable, long)}
 *       在目标玩家实体线程续跑，续跑前校验 {@code viewer.isOnline()} 与 {@code requireOpen}；</li>
 *   <li>单条动作抛出的 {@link RuntimeException} 会被捕获记录警告日志，不影响后续动作或拖垮事件派发。</li>
 * </ul>
 */
public final class ActionPipeline {

    /** 单次同步执行切片的最大步数保护，防止异常自定义动作循环内联导致死循环。 */
    private static final int MAX_SYNC_STEPS = 4096;

    /** 空流水线单例。 */
    public static final ActionPipeline EMPTY = new ActionPipeline(Collections.<MenuAction>emptyList());

    private final List<MenuAction> actions;

    private ActionPipeline(List<MenuAction> actions) {
        this.actions = actions;
    }

    /** 从动作列表构造不可变流水线（自动过滤 {@code null} 项）。 */
    public static ActionPipeline of(List<MenuAction> actions) {
        if (actions == null || actions.isEmpty()) {
            return EMPTY;
        }
        List<MenuAction> copy = new ArrayList<MenuAction>(actions.size());
        for (MenuAction action : actions) {
            if (action != null) {
                copy.add(action);
            }
        }
        if (copy.isEmpty()) {
            return EMPTY;
        }
        return new ActionPipeline(Collections.unmodifiableList(copy));
    }

    /** 从可变参数构造不可变流水线。 */
    public static ActionPipeline of(MenuAction... actions) {
        if (actions == null || actions.length == 0) {
            return EMPTY;
        }
        return of(Arrays.asList(actions));
    }

    public boolean isEmpty() {
        return actions.isEmpty();
    }

    public int size() {
        return actions.size();
    }

    /** 返回流水线内动作的只读视图。 */
    public List<MenuAction> actions() {
        return actions;
    }

    /** 在指定 {@link ActionContext} 上执行整条流水线。 */
    public void run(ActionContext ctx) {
        if (actions.isEmpty() || ctx == null) {
            return;
        }
        Deque<MenuAction> queue = new ArrayDeque<MenuAction>(actions);
        step(queue, ctx, ctx.plugin());
    }

    /** 便捷入口：将 {@link MenuContext} 适配为 {@link ActionContext} 后执行流水线。 */
    public void run(Plugin plugin, MenuContext ctx) {
        if (actions.isEmpty() || ctx == null) {
            return;
        }
        run(ActionBinder.toActionContext(plugin, ctx));
    }

    private static void step(final Deque<MenuAction> queue, final ActionContext ctx, final Plugin plugin) {
        int steps = 0;
        while (!queue.isEmpty()) {
            if (++steps > MAX_SYNC_STEPS) {
                MenuLog.warn(plugin, "动作流水线单轮执行步数超过上限(" + MAX_SYNC_STEPS + ")，已中止以防死循环");
                return;
            }
            MenuAction action = queue.pollFirst();
            if (action == null) {
                continue;
            }
            ActionResult result;
            try {
                result = action.execute(ctx);
            } catch (RuntimeException failure) {
                MenuLog.warn(plugin, "菜单动作执行失败: " + failure);
                continue;
            }
            if (result == null || result.kind() == ActionResult.Kind.CONTINUE) {
                continue;
            }
            if (result.kind() == ActionResult.Kind.BREAK) {
                return;
            }
            if (result.kind() == ActionResult.Kind.INLINE) {
                List<MenuAction> inline = result.inlineActions();
                for (int i = inline.size() - 1; i >= 0; i--) {
                    MenuAction child = inline.get(i);
                    if (child != null) {
                        queue.addFirst(child);
                    }
                }
                continue;
            }
            if (result.kind() == ActionResult.Kind.DELAY) {
                if (queue.isEmpty()) {
                    return;
                }
                final boolean requireOpen = result.requireOpen();
                final Player viewer = ctx.viewer();
                final OpenGuard openGuard = requireOpen ? captureOpenGuard(ctx, viewer) : null;
                MenuScheduler.runLater(plugin, viewer, new Runnable() {
                    @Override
                    public void run() {
                        if (viewer != null && !viewer.isOnline()) {
                            return;
                        }
                        if (requireOpen && openGuard != null && !openGuard.isStillOpen(ctx, viewer)) {
                            return;
                        }
                        step(queue, ctx, plugin);
                    }
                }, result.delayTicks());
                return;
            }
        }
    }

    private static OpenGuard captureOpenGuard(ActionContext ctx, Player viewer) {
        MenuControl control = ctx.menu();
        MenuView registeredView = currentRegisteredView(viewer);
        MenuView expectedView = (control instanceof MenuView) ? (MenuView) control : registeredView;
        boolean boundInRegistry = expectedView != null && registeredView == expectedView;
        boolean controlOpenInitially = control != null && viewer != null && control.isOpen(viewer);
        return new OpenGuard(control, expectedView, boundInRegistry, controlOpenInitially);
    }

    private static MenuView currentRegisteredView(Player viewer) {
        if (viewer == null || viewer.getUniqueId() == null) {
            return null;
        }
        return MenuRegistry.viewOf(viewer);
    }

    /**
     * 捕获延迟发起瞬间的视图身份快照，防止玩家在延迟期间关闭并重开同一菜单时旧延迟回调跨代串台。
     */
    private static final class OpenGuard {

        private final MenuControl control;
        private final MenuView expectedView;
        private final boolean boundInRegistry;
        private final boolean controlOpenInitially;

        OpenGuard(MenuControl control, MenuView expectedView, boolean boundInRegistry,
                  boolean controlOpenInitially) {
            this.control = control;
            this.expectedView = expectedView;
            this.boundInRegistry = boundInRegistry;
            this.controlOpenInitially = controlOpenInitially;
        }

        boolean isStillOpen(ActionContext ctx, Player viewer) {
            if (expectedView != null) {
                MenuView current = currentRegisteredView(viewer);
                if (boundInRegistry) {
                    if (current != expectedView) {
                        return false;
                    }
                } else if (current != null && current != expectedView) {
                    return false;
                }
            }
            MenuSession session = ctx.session();
            if (session != null) {
                if (!session.isOpen()) {
                    return false;
                }
                if (controlOpenInitially && control != null && viewer != null && !control.isOpen(viewer)) {
                    return false;
                }
                return true;
            }
            if (control != null && viewer != null) {
                return control.isOpen(viewer);
            }
            return true;
        }
    }
}
