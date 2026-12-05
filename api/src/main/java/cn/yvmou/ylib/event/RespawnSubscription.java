package cn.yvmou.ylib.event;

/**
 * 跨平台重生事件订阅句柄。
 * <p>
 * 实现 {@link AutoCloseable} 且 {@link #close()} 不抛出受检异常，可直接交由
 * {@link cn.yvmou.ylib.module.ModuleContext#trackCloseable(AutoCloseable)} 在模块停用时自动注销。
 * </p>
 */
public interface RespawnSubscription extends AutoCloseable {

    /**
     * 当前订阅是否仍处于有效激活状态。
     */
    boolean isActive();

    /**
     * 幂等注销本次重生事件订阅。
     */
    void unregister();

    @Override
    default void close() {
        unregister();
    }
}
