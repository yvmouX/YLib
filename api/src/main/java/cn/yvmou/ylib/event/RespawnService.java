package cn.yvmou.ylib.event;

import org.bukkit.event.EventPriority;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.function.Consumer;

/**
 * 跨平台玩家重生事件桥接服务（零外部编译依赖，统一兼容 Canvas / Folia / Paper / Spigot）。
 * <p>
 * 运行期自动按服务端能力精确分流并保证同一次死亡重生零重复触发：
 * </p>
 * <ul>
 *   <li><b>Canvas</b>：动态注册 {@code io.canvasmc.canvas.event.PlayerRespawnAsyncEvent} 与
 *       {@code PlayerPostRespawnAsyncEvent}，支持原地零闪烁修改重生坐标，并保证
 *       {@code onPostRespawn} 在玩家实体线程安全执行；</li>
 *   <li><b>Paper / Spigot</b>：注册标准 {@link org.bukkit.event.player.PlayerRespawnEvent}；
 *       {@code onPostRespawn} 在 Paper 上动态注册 {@code PlayerPostRespawnEvent}，
 *       在纯 Spigot 上自动于重生后下一 tick 派发；</li>
 *   <li><b>原版 Folia</b>：同时监听标准重生事件并挂载轻量死亡复活轮询兜底，
 *       原生事件触发时立即取消兜底防止双触发，跳过时自动补发并经由 {@code teleportAsync} 落地坐标修改。</li>
 * </ul>
 */
public interface RespawnService {

    /**
     * 使用默认所属插件与 {@link EventPriority#NORMAL} 注册玩家重生前监听。
     */
    @NotNull
    RespawnSubscription onRespawn(@NotNull Consumer<RespawnContext> handler);

    /**
     * 使用默认所属插件与指定优先级注册玩家重生前监听。
     */
    @NotNull
    RespawnSubscription onRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler);

    /**
     * 使用指定插件与优先级注册玩家重生前监听。
     */
    @NotNull
    RespawnSubscription onRespawn(
            @NotNull Plugin plugin,
            @NotNull EventPriority priority,
            @NotNull Consumer<RespawnContext> handler
    );

    /**
     * 使用默认所属插件与 {@link EventPriority#NORMAL} 注册玩家重生后监听（保证在玩家实体线程安全执行）。
     */
    @NotNull
    RespawnSubscription onPostRespawn(@NotNull Consumer<RespawnContext> handler);

    /**
     * 使用默认所属插件与指定优先级注册玩家重生后监听（保证在玩家实体线程安全执行）。
     */
    @NotNull
    RespawnSubscription onPostRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler);

    /**
     * 使用指定插件与优先级注册玩家重生后监听（保证在玩家实体线程安全执行）。
     */
    @NotNull
    RespawnSubscription onPostRespawn(
            @NotNull Plugin plugin,
            @NotNull EventPriority priority,
            @NotNull Consumer<RespawnContext> handler
    );

    /**
     * 注销全部通过本服务创建的重生订阅，并清理内部兜底监听器与定时任务。
     */
    void unregisterAll();
}
