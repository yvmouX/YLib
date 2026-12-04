package cn.yvmou.ylib.messaging;

import org.jetbrains.annotations.NotNull;

/**
 * 跨服频道订阅句柄。
 * <p>
 * 实现 {@link AutoCloseable}，可直接交由 {@link cn.yvmou.ylib.module.ModuleContext#trackCloseable(AutoCloseable)}
 * 在模块停用时自动退订。
 * </p>
 */
public interface BusSubscription extends AutoCloseable {

    /** 订阅的逻辑频道名；通配全局订阅返回 {@code "*"}。 */
    @NotNull
    String getChannel();

    /** 订阅当前是否仍处于有效状态。 */
    boolean isActive();

    /** 取消本次订阅（幂等）。 */
    void unsubscribe();

    @Override
    default void close() {
        unsubscribe();
    }
}
