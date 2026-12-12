package cn.yvmou.ylib.menu;

/**
 * 菜单调度任务句柄：用于取消由 {@link cn.yvmou.ylib.menu.internal.MenuScheduler} 创建的延迟或定时任务。
 */
@FunctionalInterface
public interface MenuTaskHandle {

    /** 空句柄：取消操作什么也不做。 */
    MenuTaskHandle NOOP = new MenuTaskHandle() {
        @Override
        public void cancel() {
        }
    };

    /** 取消任务（重复调用应保持幂等且不抛异常）。 */
    void cancel();
}
