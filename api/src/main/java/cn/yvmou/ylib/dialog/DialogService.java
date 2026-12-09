package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.Objects;

/**
 * 跨平台原生 Dialog 弹窗服务入口（通过 {@link cn.yvmou.ylib.YLib#getDialogService()} 获取）。
 * <p>
 * 在 Paper / Folia / Canvas 1.21.6+（JVM 21+）环境下自动启用原生客户端弹窗；
 * 在纯 Spigot、1.19.4–1.21.5 旧版服务端、低于 Java 21 运行环境或基岩版（Geyser / Floodgate）玩家下
 * 安全降级，配合 {@link #showOrFallback(Player, DialogSpec, Runnable)} 无缝回退至箱子菜单等传统界面。
 * </p>
 */
public interface DialogService {

    /**
     * 当前服务端与 JVM 环境是否支持原生 Dialog。
     */
    boolean isSupported();

    /**
     * 指定玩家是否可使用原生 Dialog（综合检查 {@link #isSupported()}、玩家在线且非基岩版玩家）。
     */
    boolean isSupportedFor(@NotNull Player player);

    /**
     * 向玩家展示原生 Dialog 弹窗。
     * <p>
     * 若玩家当前正打开箱子或自定义容器界面，实现会自动先关闭容器并在下一 tick 派发弹窗，
     * 避免客户端将原生 Dialog 直接叠绘在未关闭的容器界面上；若未打开容器（如 Dialog 翻页），
     * 则在当前 tick 原地直接发送，不触发光标重置。
     * </p>
     *
     * @return 成功发送或已安排下一 tick 派发返回 {@code true}；平台/玩家不支持或发送异常返回 {@code false}
     */
    boolean show(@NotNull Player player, @NotNull DialogSpec spec);

    /**
     * 优先向玩家展示原生 Dialog 弹窗；若当前不支持或发送失败，则自动执行 {@code fallback}（若非空）。
     *
     * @return 成功展示原生 Dialog 返回 {@code true}；已走回退或跳过返回 {@code false}
     */
    boolean showOrFallback(@NotNull Player player, @NotNull DialogSpec spec, @Nullable Runnable fallback);

    /**
     * 关闭玩家当前打开的原生 Dialog（若平台支持且玩家在线）。
     */
    void close(@NotNull Player player);

    /**
     * 仅在玩家当前存在活跃原生 Dialog 时才关闭，避免无弹窗时向客户端发送多余的关闭包。
     * <p>
     * 默认实现直接委托给 {@link #close(Player)} 以保持向后二进制兼容；默认实现类会基于活跃会话集合精确判定。
     * </p>
     */
    default void closeIfOpen(@NotNull Player player) {
        close(player);
    }

    /**
     * 从原生 Dialog 平滑切换至箱子/容器菜单：先执行 {@code openMenuAction} 打开目标箱子
     * （使客户端将新容器设为 Dialog 底层 {@code previousScreen}），紧接着调用 {@link #closeIfOpen(Player)}
     * 弹出顶层 Dialog 直接露出新容器，全程不经过 {@code setScreen(null)}，同时杜绝叠屏与鼠标回中。
     * <p>
     * 若玩家当前并未打开 Dialog，则仅执行 {@code openMenuAction}，不会发送多余的关闭包。
     * </p>
     */
    default void transitionToMenu(@NotNull Player player, @NotNull Runnable openMenuAction) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(openMenuAction, "openMenuAction");
        openMenuAction.run();
        closeIfOpen(player);
    }

    /**
     * 从 {@code plugin.getDataFolder()} 下的 {@code resourcePath} 加载 YAML 弹窗配置并创建可热重载的 {@link DialogRegistry}；
     * 若目标文件不存在且 jar 内存在同名资源，则自动释放默认文件。
     */
    @NotNull
    DialogRegistry loadYaml(@NotNull Plugin plugin, @NotNull String resourcePath);

    /**
     * 从指定磁盘文件加载 YAML 弹窗配置并创建可热重载的 {@link DialogRegistry}。
     *
     * @param plugin              宿主插件
     * @param file                用户配置文件路径
     * @param defaultResourcePath 可选的 jar 内默认资源路径（仅用于首次释放及回退 {@code defaults} / 缺失的内置 {@code menus}，
     *                            绝不复活用户已删除的 {@code custom-dialogs}）
     */
    @NotNull
    DialogRegistry loadYaml(@NotNull Plugin plugin, @NotNull File file, @Nullable String defaultResourcePath);

    /**
     * 关闭服务并清理内部状态（由 {@link cn.yvmou.ylib.YLib#shutdown()} 自动调用）。
     */
    void shutdown();
}
