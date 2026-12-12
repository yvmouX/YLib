package cn.yvmou.ylib.menu.action;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

/**
 * 单条 {@link MenuAction} 执行后返回给 {@link ActionPipeline} 的不可变控制信号。
 * <ul>
 *   <li>{@link #CONTINUE}：继续执行下一条动作；</li>
 *   <li>{@link #BREAK}：立即终止当前整条流水线；</li>
 *   <li>{@link #delay(long, boolean)}：挂起当前游标并在指定 tick 后切回玩家实体线程续跑；</li>
 *   <li>{@link #inline(List)}：将分支子动作无栈插入当前执行游标最前端（确保 {@code if}/{@code chance}/{@code random} 内部包含 {@code delay}/{@code break} 时语义完全一致）。</li>
 * </ul>
 */
public final class ActionResult {

    /** 控制信号类型。 */
    public enum Kind {
        CONTINUE,
        BREAK,
        DELAY,
        INLINE
    }

    /** 继续执行后续动作。 */
    public static final ActionResult CONTINUE =
            new ActionResult(Kind.CONTINUE, 0L, true, Collections.<MenuAction>emptyList());

    /** 立即中止当前动作流水线。 */
    public static final ActionResult BREAK =
            new ActionResult(Kind.BREAK, 0L, true, Collections.<MenuAction>emptyList());

    private final Kind kind;
    private final long delayTicks;
    private final boolean requireOpen;
    private final List<MenuAction> inlineActions;

    private ActionResult(Kind kind, long delayTicks, boolean requireOpen, List<MenuAction> inlineActions) {
        this.kind = kind;
        this.delayTicks = delayTicks;
        this.requireOpen = requireOpen;
        this.inlineActions = inlineActions;
    }

    /** 延迟指定 tick 后续跑（默认要求菜单仍处于打开状态）。 */
    public static ActionResult delay(long ticks) {
        return delay(ticks, true);
    }

    /**
     * 延迟指定 tick 后在玩家实体线程续跑。
     *
     * @param ticks       延迟 tick 数（小于 0 按 0 处理）
     * @param requireOpen 为 {@code true} 时续跑前校验菜单仍对玩家处于打开状态
     */
    public static ActionResult delay(long ticks, boolean requireOpen) {
        return new ActionResult(Kind.DELAY, Math.max(0L, ticks), requireOpen, Collections.<MenuAction>emptyList());
    }

    /** 将子动作列表插入当前流水线游标前端；列表为空时直接返回 {@link #CONTINUE}。 */
    public static ActionResult inline(List<MenuAction> subActions) {
        if (subActions == null || subActions.isEmpty()) {
            return CONTINUE;
        }
        List<MenuAction> copy = new ArrayList<MenuAction>(subActions.size());
        for (MenuAction action : subActions) {
            if (action != null) {
                copy.add(action);
            }
        }
        if (copy.isEmpty()) {
            return CONTINUE;
        }
        return new ActionResult(Kind.INLINE, 0L, true, Collections.unmodifiableList(copy));
    }

    /** 将子流水线插入当前流水线游标前端；子流水线为空时直接返回 {@link #CONTINUE}。 */
    public static ActionResult inline(ActionPipeline pipeline) {
        if (pipeline == null || pipeline.isEmpty()) {
            return CONTINUE;
        }
        return inline(pipeline.actions());
    }

    public Kind kind() {
        return kind;
    }

    /** 延迟 tick 数（仅 {@link Kind#DELAY} 有意义）。 */
    public long delayTicks() {
        return delayTicks;
    }

    /** 续跑前是否校验菜单仍打开（仅 {@link Kind#DELAY} 有意义）。 */
    public boolean requireOpen() {
        return requireOpen;
    }

    /** 待内联插入游标前端的子动作只读列表（仅 {@link Kind#INLINE} 非空）。 */
    public List<MenuAction> inlineActions() {
        return inlineActions;
    }
}
