package cn.yvmou.ylib.messaging;

import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;

/**
 * 通用跨服消息总线接口。
 * <p>
 * 屏蔽底层传输差异（{@link CrossServerMode#NONE}、{@link CrossServerMode#REDIS}、
 * {@link CrossServerMode#MYSQL_POLL}、{@link CrossServerMode#PLUGIN_MESSAGE}），
 * 统一提供按逻辑频道发布/订阅能力，并自动过滤本服 {@code serverId} 回环消息。
 * </p>
 */
public interface CrossServerBus extends AutoCloseable {

    /** 当前使用的传输模式。 */
    @NotNull
    CrossServerMode getMode();

    /** 本服唯一标识。 */
    @NotNull
    String getServerId();

    /** 人类可读的传输通道描述（不含密码，适用于日志和状态命令）。 */
    @NotNull
    String describe();

    /** 启动跨服传输（幂等）。 */
    void start();

    /** 总线当前是否处于运行状态。 */
    boolean isRunning();

    /**
     * 向指定逻辑频道异步广播消息（自动附加本服 {@code serverId} 与当前时间戳）。
     *
     * @param channel 逻辑频道名（不含 {@link CrossServerConfig#getChannelPrefix()}）
     * @param payload 负载字符串（如 JSON）
     */
    void publish(@NotNull String channel, @NotNull String payload);

    /**
     * 订阅指定逻辑频道（自动过滤本服发出的回环消息）。
     * 支持在 {@link #start()} 之前或之后动态订阅与退订。
     *
     * @param channel  逻辑频道名
     * @param listener 消息回调（在异步线程执行，操作实体/世界前请切回对应调度器）
     * @return 可用于退订的 {@link BusSubscription} 句柄
     */
    @NotNull
    BusSubscription subscribe(@NotNull String channel, @NotNull Consumer<BusMessage> listener);

    /**
     * 订阅全部逻辑频道（自动过滤本服回环消息）。
     *
     * @param listener 消息回调
     * @return 订阅句柄
     */
    @NotNull
    BusSubscription subscribeAll(@NotNull Consumer<BusMessage> listener);

    /** 停止传输并释放连接/定时任务/监听器（幂等）。 */
    @Override
    void close();
}
