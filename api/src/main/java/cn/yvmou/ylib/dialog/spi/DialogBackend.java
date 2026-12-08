package cn.yvmou.ylib.dialog.spi;

import cn.yvmou.ylib.dialog.DialogSpec;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.Executor;

/**
 * 原生 Dialog 平台后端 SPI（由 {@code :platform:dialog} 实现并通过 {@link java.util.ServiceLoader} 暴露）。
 * <p>
 * 后端实现类应放在同一包 {@code cn.yvmou.ylib.dialog.spi} 下（默认类名 {@code PaperDialogBackend}），
 * 以便 Shadow 重定位后通过包内类名回退安全定位。本接口严禁引入任何 {@code io.papermc.*} 或 Adventure 类型，
 * 确保在纯 Spigot 或低于 Java 21 的环境中可安全加载。
 * </p>
 */
public interface DialogBackend {

    /**
     * 当前服务端平台与运行环境是否支持此后端。
     */
    boolean isAvailable();

    /**
     * 将不可变弹窗规格渲染并发送给指定玩家。
     *
     * @param player         目标玩家
     * @param spec           弹窗规格
     * @param textRenderer   富文本规整器
     * @param callbackRunner 回调派发执行器（在 Folia/Canvas 上绑定至玩家实体线程）
     */
    void show(
            @NotNull Player player,
            @NotNull DialogSpec spec,
            @NotNull DialogTextRenderer textRenderer,
            @NotNull Executor callbackRunner
    );

    /**
     * 关闭玩家当前打开的原生 Dialog。
     */
    void close(@NotNull Player player);
}
