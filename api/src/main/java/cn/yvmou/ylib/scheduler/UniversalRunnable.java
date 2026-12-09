package cn.yvmou.ylib.scheduler;

import cn.yvmou.ylib.YLib;
import org.bukkit.Location;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;

import java.util.Objects;

/**
 * 类似 {@code BukkitRunnable} 的跨平台任务基类，所有调度重载均显式绑定所属 {@link Plugin}。
 */
public class UniversalRunnable implements Runnable {
    private UniversalTask task;

    public synchronized boolean isCancelled() throws IllegalStateException {
        checkScheduled();
        return task.isCancelled();
    }

    public synchronized void cancel() throws IllegalStateException {
        checkScheduled();
        task.cancel();
    }

    @NotNull
    public synchronized UniversalTask runTask(@NotNull Plugin plugin) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runTask(plugin, this));
    }

    @NotNull
    public synchronized UniversalTask runTask(@NotNull Plugin plugin, @NotNull Location location) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runTask(plugin, location, this));
    }

    @NotNull
    public synchronized UniversalTask runAsync(@NotNull Plugin plugin) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runAsync(plugin, this));
    }

    @NotNull
    public synchronized UniversalTask runLater(@NotNull Plugin plugin, long delay) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runLater(plugin, this, delay));
    }

    @NotNull
    public synchronized UniversalTask runLater(@NotNull Plugin plugin, @NotNull Location location, long delay) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runLater(plugin, location, this, delay));
    }

    @NotNull
    public synchronized UniversalTask runLaterAsync(@NotNull Plugin plugin, long delay) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runLaterAsync(plugin, this, delay));
    }

    @NotNull
    public synchronized UniversalTask runTimer(@NotNull Plugin plugin, long delay, long period) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runTimer(plugin, this, delay, period));
    }

    @NotNull
    public synchronized UniversalTask runTimer(@NotNull Plugin plugin, @NotNull Location location, long delay, long period) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runTimer(plugin, location, this, delay, period));
    }

    @NotNull
    public synchronized UniversalTask runTimerAsync(@NotNull Plugin plugin, long delay, long period) throws IllegalArgumentException, IllegalStateException {
        checkNotYetScheduled();
        return setupTask(getScheduler(plugin).runTimerAsync(plugin, this, delay, period));
    }

    @Override
    public void run() {
    }

    private UniversalScheduler getScheduler(@NotNull Plugin plugin) {
        Objects.requireNonNull(plugin, "plugin must not be null");
        return YLib.of(plugin).getScheduler();
    }

    private void checkScheduled() {
        if (task == null) {
            throw new IllegalStateException("Not scheduled yet");
        }
    }

    private void checkNotYetScheduled() {
        if (task != null) {
            throw new IllegalStateException("Already scheduled");
        }
    }

    @NotNull
    private UniversalTask setupTask(@NotNull final UniversalTask task) {
        this.task = task;
        return task;
    }
}
