package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;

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
     *
     * @return 成功发送返回 {@code true}；平台/玩家不支持或发送异常返回 {@code false}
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
