package cn.yvmou.ylib.bossbar;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * 跨平台按玩家 + 键名管理的 BossBar 服务（统一兼容 Canvas / Folia / Paper / Spigot）。
 * <p>
 * Paper / Folia / Canvas 环境下优先使用原生 Adventure {@code BossBar}（支持 MiniMessage 渐变与十六进制色）；
 * 纯 Spigot / 无 Adventure 环境下自动降级为 Bukkit {@code org.bukkit.boss.BossBar}。
 * 玩家离线或插件卸载时自动清理，并在 Folia / Canvas 关服期间防 {@code RegionShutdownThread} 异常。
 * </p>
 */
public interface BossBarService {

    /**
     * 为玩家显示指定键名的 BossBar；若该键已存在则原地平滑更新（无闪烁）。
     * 标题支持 MiniMessage 与传统 {@code &} / {@code §} 颜色码（经由 {@code TextRenderer} 渲染），
     * {@code progress} 自动钳制至 {@code [0.0f, 1.0f]}。
     */
    void show(
            @NotNull Player player,
            @NotNull String key,
            @NotNull String title,
            float progress,
            @NotNull BossBarColor color,
            @NotNull BossBarOverlay overlay
    );

    /**
     * 更新玩家当前已显示的指定键名 BossBar（完整字段）；若该键尚未显示则返回 {@code false} 且不新建。
     */
    boolean update(
            @NotNull Player player,
            @NotNull String key,
            @NotNull String title,
            float progress,
            @NotNull BossBarColor color,
            @NotNull BossBarOverlay overlay
    );

    /**
     * 仅更新玩家当前已显示的指定键名 BossBar 的标题与进度（保留原有颜色与分段样式）；
     * 若该键尚未显示则返回 {@code false}。
     */
    boolean update(
            @NotNull Player player,
            @NotNull String key,
            @NotNull String title,
            float progress
    );

    /**
     * 判断玩家当前是否正在显示指定键名的 BossBar。
     */
    boolean isShowing(@NotNull Player player, @NotNull String key);

    /**
     * 隐藏并移除玩家的指定键名 BossBar。
     */
    void hide(@NotNull Player player, @NotNull String key);

    /**
     * 隐藏并移除指定玩家的全部托管 BossBar。
     */
    void hideAll(@NotNull Player player);

    /**
     * 隐藏并移除所有玩家身上指定键名的 BossBar（适用于模块停用、全局活动结束等场景）。
     */
    void hideKeyAll(@NotNull String key);

    /**
     * 隐藏并清理全部玩家的全部托管 BossBar（关服期间安全跳过实体调用，避免 Folia/Canvas 停服异常）。
     */
    void clearAll();

    /**
     * 关闭服务：注销内部离线监听并清理全部托管 BossBar。
     */
    void shutdown();
}
