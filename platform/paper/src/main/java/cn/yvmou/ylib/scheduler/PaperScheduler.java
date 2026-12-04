package cn.yvmou.ylib.scheduler;

import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.concurrent.CompletableFuture;

/**
 * Paper调度器管理器实现。
 * <p>
 * Paper（非 Folia）的调度行为与 Spigot 完全一致，全部复用 {@link SpigotScheduler}，
 * 仅异步传送使用 Paper API。
 *
 * @author yvmoux
 * @since 1.0.0
 */
public class PaperScheduler extends SpigotScheduler implements UniversalScheduler {

    public PaperScheduler(Plugin plugin) {
        super(plugin);
    }

    @Override
    @NotNull
    public CompletableFuture<Boolean> teleportAsync(@NotNull Entity entity, @NotNull Location location) {
        if (entity == null || location == null) {
            return CompletableFuture.completedFuture(Boolean.FALSE);
        }
        CompletableFuture<Boolean> future = entity.teleportAsync(location);
        return future != null ? future : CompletableFuture.completedFuture(Boolean.FALSE);
    }
}
