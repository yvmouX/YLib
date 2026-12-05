package cn.yvmou.ylib.event;

import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 跨平台玩家重生上下文（统一适配 Canvas / Folia / Paper / Spigot）。
 * <p>
 * 屏蔽 Canvas（{@code PlayerRespawnAsyncEvent} / {@code PlayerPostRespawnAsyncEvent}）、
 * Paper/Spigot（{@link PlayerRespawnEvent} / {@code PlayerPostRespawnEvent}）与原版 Folia
 * 复活兜底路径之间的事件差异。
 * </p>
 */
public interface RespawnContext {

    /**
     * 正在重生或已完成重生的玩家。
     */
    @NotNull
    Player getPlayer();

    /**
     * 当前重生目标位置（副本）；若底层无法提供则返回 {@code null}。
     */
    @Nullable
    Location getRespawnLocation();

    /**
     * 修改玩家的重生目标位置。
     * <p>
     * 当 {@link #canModifyRespawnLocation()} 为 {@code true} 时直接调用底层事件的
     * {@code setRespawnLocation} 实现零闪烁重生；当处于原版 Folia 复活轮询兜底路径
     * 或不支持原地修改的阶段（例如 {@code onPostRespawn}）时记录该目标，并在回调结束后
     * 自动经由 {@link cn.yvmou.ylib.scheduler.UniversalScheduler#teleportAsync} 传送过去。
     * </p>
     *
     * @param location 目标重生位置（不可为 {@code null}，且所属世界不可为 {@code null}）
     * @throws IllegalArgumentException 当 {@code location} 或其世界为 {@code null} 时抛出
     */
    void setRespawnLocation(@NotNull Location location);

    /**
     * 当前阶段底层事件是否支持原地零闪烁修改重生坐标。
     */
    boolean canModifyRespawnLocation();

    /**
     * 本次重生是否使用玩家的床作为重生点。
     */
    boolean isBedSpawn();

    /**
     * 本次重生是否使用玩家的重生锚作为重生点。
     */
    boolean isAnchorSpawn();

    /**
     * 玩家原本绑定的床或重生锚是否缺失或被阻挡。
     */
    boolean isMissingRespawnBlock();

    /**
     * 本次重生原因；在低版本服务端或底层未提供该信息时可能返回 {@code null}。
     */
    @Nullable
    PlayerRespawnEvent.RespawnReason getReason();

    /**
     * 是否经由原版 Folia 死亡复活轮询兜底路径触发。
     */
    boolean isFallback();
}
