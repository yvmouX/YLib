package cn.yvmou.ylib.module;

import cn.yvmou.ylib.bossbar.BossBarColor;
import cn.yvmou.ylib.bossbar.BossBarOverlay;
import cn.yvmou.ylib.bossbar.BossBarService;
import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.tree.CommandNode;
import cn.yvmou.ylib.event.RespawnContext;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.event.RespawnSubscription;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Location;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Iterator;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * {@link ModuleContext} 默认实现：托管模块内注册的监听器、命令、调度任务与自定义清理回调。
 */
final class ModuleContextImpl implements ModuleContext {

    private final String moduleId;
    private final Plugin plugin;
    private final Logger logger;
    private final CommandManager commandManager;
    private final Supplier<UniversalScheduler> schedulerSupplier;
    private final Supplier<RespawnService> respawnServiceSupplier;
    private final Supplier<BossBarService> bossBarServiceSupplier;

    private final Object lock = new Object();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Set<Listener> listeners = new LinkedHashSet<Listener>();
    private final Set<String> commands = new LinkedHashSet<String>();
    private final Set<String> bossBarKeys = new LinkedHashSet<String>();
    private final Set<UniversalTask> tasks = Collections.newSetFromMap(new ConcurrentHashMap<UniversalTask, Boolean>());
    private final List<Runnable> cleanups = new ArrayList<Runnable>();

    ModuleContextImpl(
            @NotNull String moduleId,
            @NotNull Plugin plugin,
            @NotNull Logger logger,
            @NotNull CommandManager commandManager,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @NotNull Supplier<RespawnService> respawnServiceSupplier,
            @NotNull Supplier<BossBarService> bossBarServiceSupplier
    ) {
        this.moduleId = moduleId;
        this.plugin = plugin;
        this.logger = logger;
        this.commandManager = commandManager;
        this.schedulerSupplier = schedulerSupplier;
        this.respawnServiceSupplier = respawnServiceSupplier;
        this.bossBarServiceSupplier = bossBarServiceSupplier;
    }

    @Override
    @NotNull
    public String getModuleId() {
        return moduleId;
    }

    @Override
    @NotNull
    public Plugin getPlugin() {
        return plugin;
    }

    @Override
    @NotNull
    public Logger getLogger() {
        return logger;
    }

    @Override
    @NotNull
    public UniversalScheduler getScheduler() {
        return schedulerSupplier.get();
    }

    @Override
    @NotNull
    public CommandManager getCommandManager() {
        return commandManager;
    }

    @Override
    @NotNull
    public RespawnService getRespawnService() {
        RespawnService service = respawnServiceSupplier.get();
        if (service == null) {
            throw new IllegalStateException("RespawnService is not available for module '" + moduleId + "'");
        }
        return service;
    }

    @Override
    @NotNull
    public BossBarService getBossBarService() {
        BossBarService service = bossBarServiceSupplier.get();
        if (service == null) {
            throw new IllegalStateException("BossBarService is not available for module '" + moduleId + "'");
        }
        return service;
    }

    @Override
    public void trackBossBarKey(@NotNull String key) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("BossBar key must not be blank");
        }
        String normalized = key.trim();
        ensureOpen();
        synchronized (lock) {
            if (closed.get()) {
                throw new IllegalStateException("Module '" + moduleId + "' context is closed");
            }
            bossBarKeys.add(normalized);
        }
    }

    @Override
    public void showBossBar(
            @NotNull Player player,
            @NotNull String key,
            @NotNull String title,
            float progress,
            @NotNull BossBarColor color,
            @NotNull BossBarOverlay overlay
    ) {
        trackBossBarKey(key);
        getBossBarService().show(player, key, title, progress, color, overlay);
    }

    @Override
    public boolean updateBossBar(
            @NotNull Player player,
            @NotNull String key,
            @NotNull String title,
            float progress,
            @NotNull BossBarColor color,
            @NotNull BossBarOverlay overlay
    ) {
        ensureOpen();
        return getBossBarService().update(player, key, title, progress, color, overlay);
    }

    @Override
    public boolean updateBossBar(
            @NotNull Player player,
            @NotNull String key,
            @NotNull String title,
            float progress
    ) {
        ensureOpen();
        return getBossBarService().update(player, key, title, progress);
    }

    @Override
    public void hideBossBar(@NotNull Player player, @NotNull String key) {
        getBossBarService().hide(player, key);
    }

    @Override
    public void hideBossBarKeyAll(@NotNull String key) {
        getBossBarService().hideKeyAll(key);
    }

    @Override
    @NotNull
    public <T extends Listener> T registerListener(@NotNull T listener) {
        Objects.requireNonNull(listener, "listener");
        ensureOpen();
        plugin.getServer().getPluginManager().registerEvents(listener, plugin);
        synchronized (lock) {
            if (closed.get()) {
                HandlerList.unregisterAll(listener);
                throw new IllegalStateException("Module '" + moduleId + "' context is closed");
            }
            listeners.add(listener);
        }
        return listener;
    }

    @Override
    public void unregisterListener(@NotNull Listener listener) {
        Objects.requireNonNull(listener, "listener");
        synchronized (lock) {
            listeners.remove(listener);
        }
        HandlerList.unregisterAll(listener);
    }

    @Override
    @NotNull
    public RespawnSubscription onRespawn(@NotNull Consumer<RespawnContext> handler) {
        return onRespawn(EventPriority.NORMAL, handler);
    }

    @Override
    @NotNull
    public RespawnSubscription onRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler) {
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(handler, "handler");
        ensureOpen();
        RespawnSubscription subscription = getRespawnService().onRespawn(plugin, priority, handler);
        if (closed.get()) {
            subscription.close();
            throw new IllegalStateException("Module '" + moduleId + "' context is closed");
        }
        return trackCloseable(subscription);
    }

    @Override
    @NotNull
    public RespawnSubscription onPostRespawn(@NotNull Consumer<RespawnContext> handler) {
        return onPostRespawn(EventPriority.NORMAL, handler);
    }

    @Override
    @NotNull
    public RespawnSubscription onPostRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler) {
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(handler, "handler");
        ensureOpen();
        RespawnSubscription subscription = getRespawnService().onPostRespawn(plugin, priority, handler);
        if (closed.get()) {
            subscription.close();
            throw new IllegalStateException("Module '" + moduleId + "' context is closed");
        }
        return trackCloseable(subscription);
    }

    @Override
    public void registerCommand(@NotNull Object commandInstance) {
        Objects.requireNonNull(commandInstance, "commandInstance");
        ensureOpen();
        String name = extractCommandName(commandInstance);
        commandManager.register(commandInstance);
        if (name != null && !name.isEmpty()) {
            synchronized (lock) {
                if (closed.get()) {
                    commandManager.unregisterCommand(name);
                    throw new IllegalStateException("Module '" + moduleId + "' context is closed");
                }
                commands.add(name);
            }
        }
    }

    @Override
    public void registerCommand(@NotNull CommandNode root) {
        Objects.requireNonNull(root, "root");
        ensureOpen();
        String name = root.getLiteral() == null ? "" : root.getLiteral().trim().toLowerCase(Locale.ROOT);
        commandManager.register(root);
        if (!name.isEmpty()) {
            synchronized (lock) {
                if (closed.get()) {
                    commandManager.unregisterCommand(name);
                    throw new IllegalStateException("Module '" + moduleId + "' context is closed");
                }
                commands.add(name);
            }
        }
    }

    @Override
    public boolean unregisterCommand(@NotNull String name) {
        Objects.requireNonNull(name, "name");
        String normalized = name.trim().toLowerCase(Locale.ROOT);
        synchronized (lock) {
            commands.remove(normalized);
        }
        return commandManager.unregisterCommand(normalized);
    }

    @Override
    @NotNull
    public UniversalTask trackTask(@NotNull UniversalTask task) {
        Objects.requireNonNull(task, "task");
        if (closed.get()) {
            cancelQuietly(task);
            return task;
        }
        if (!task.isCancelled()) {
            tasks.add(task);
            if (closed.get()) {
                tasks.remove(task);
                cancelQuietly(task);
            }
        }
        return task;
    }

    @Override
    @NotNull
    public UniversalTask runTask(@NotNull Runnable runnable) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runTask(plugin, wrapped);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runTask(@NotNull final Location location, @NotNull Runnable runnable) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runTask(plugin, location, wrapped);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runTask(@NotNull final Entity entity, @NotNull Runnable runnable) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runTask(plugin, entity, wrapped);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runLater(@NotNull Runnable runnable, final long delay) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runLater(plugin, wrapped, delay);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runLater(@NotNull final Location location, @NotNull Runnable runnable, final long delay) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runLater(plugin, location, wrapped, delay);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runLater(@NotNull final Entity entity, @NotNull Runnable runnable, final long delay) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runLater(plugin, entity, wrapped, delay);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runTimer(@NotNull Runnable runnable, long delay, long period) {
        ensureOpen();
        return trackTask(getScheduler().runTimer(plugin, runnable, delay, period));
    }

    @Override
    @NotNull
    public UniversalTask runTimer(@NotNull Location location, @NotNull Runnable runnable, long delay, long period) {
        ensureOpen();
        return trackTask(getScheduler().runTimer(plugin, location, runnable, delay, period));
    }

    @Override
    @NotNull
    public UniversalTask runTimer(@NotNull Entity entity, @NotNull Runnable runnable, long delay, @Nullable final Runnable retired, long period) {
        ensureOpen();
        final AtomicReference<UniversalTask> ref = new AtomicReference<UniversalTask>();
        Runnable wrappedRetired = new Runnable() {
            @Override
            public void run() {
                UniversalTask t = ref.get();
                if (t != null) {
                    tasks.remove(t);
                }
                if (retired != null) {
                    retired.run();
                }
            }
        };
        UniversalTask task = getScheduler().runTimer(plugin, entity, runnable, delay, wrappedRetired, period);
        ref.set(task);
        return trackTask(task);
    }

    @Override
    @NotNull
    public UniversalTask runAsync(@NotNull Runnable runnable) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runAsync(plugin, wrapped);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runLaterAsync(@NotNull Runnable runnable, final long delay) {
        return submitOneShot(runnable, new Function<Runnable, UniversalTask>() {
            @Override
            public UniversalTask apply(Runnable wrapped) {
                return getScheduler().runLaterAsync(plugin, wrapped, delay);
            }
        });
    }

    @Override
    @NotNull
    public UniversalTask runTimerAsync(@NotNull Runnable runnable, long delay, long period) {
        ensureOpen();
        return trackTask(getScheduler().runTimerAsync(plugin, runnable, delay, period));
    }

    @Override
    public void addCleanup(@NotNull Runnable cleanup) {
        Objects.requireNonNull(cleanup, "cleanup");
        synchronized (lock) {
            if (closed.get()) {
                runQuietly(cleanup, "cleanup");
                return;
            }
            cleanups.add(cleanup);
        }
    }

    @Override
    @NotNull
    public <T extends AutoCloseable> T trackCloseable(@NotNull final T resource) {
        Objects.requireNonNull(resource, "resource");
        addCleanup(new Runnable() {
            @Override
            public void run() {
                try {
                    resource.close();
                } catch (Exception ex) {
                    logger.warn("Module '{}' failed to close resource {}: {}",
                            moduleId, resource.getClass().getSimpleName(), ex.getMessage());
                }
            }
        });
        return resource;
    }

    @Override
    @NotNull
    public Set<String> getRegisteredCommands() {
        synchronized (lock) {
            return Collections.unmodifiableSet(new LinkedHashSet<String>(commands));
        }
    }

    @Override
    public int getListenerCount() {
        synchronized (lock) {
            return listeners.size();
        }
    }

    @Override
    public int getActiveTaskCount() {
        Iterator<UniversalTask> it = tasks.iterator();
        while (it.hasNext()) {
            UniversalTask task = it.next();
            if (task.isCancelled()) {
                it.remove();
            }
        }
        return tasks.size();
    }

    /**
     * 停用或回滚模块时统一回收全部托管资源（幂等、异常隔离）。
     */
    void cleanup() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }

        List<Runnable> cleanupSnapshot;
        List<Listener> listenerSnapshot;
        List<String> commandSnapshot;
        List<String> bossBarKeySnapshot;
        synchronized (lock) {
            cleanupSnapshot = new ArrayList<Runnable>(cleanups);
            cleanups.clear();
            listenerSnapshot = new ArrayList<Listener>(listeners);
            listeners.clear();
            commandSnapshot = new ArrayList<String>(commands);
            commands.clear();
            bossBarKeySnapshot = new ArrayList<String>(bossBarKeys);
            bossBarKeys.clear();
        }

        // 1. 逆序执行自定义清理（如 PAPI 占位符、跨服订阅、外部资源）
        for (int i = cleanupSnapshot.size() - 1; i >= 0; i--) {
            runQuietly(cleanupSnapshot.get(i), "cleanup");
        }

        // 2. 自动隐藏本模块托管的全部 BossBar 键
        if (!bossBarKeySnapshot.isEmpty()) {
            try {
                BossBarService bossBarService = bossBarServiceSupplier.get();
                if (bossBarService != null) {
                    for (String barKey : bossBarKeySnapshot) {
                        try {
                            bossBarService.hideKeyAll(barKey);
                        } catch (Throwable ex) {
                            logger.warn("Module '{}' failed to hide BossBar key '{}': {}",
                                    moduleId, barKey, ex.getMessage());
                        }
                    }
                }
            } catch (Throwable ex) {
                logger.warn("Module '{}' failed to acquire BossBarService during cleanup: {}",
                        moduleId, ex.getMessage());
            }
        }

        // 3. 取消全部托管调度任务
        List<UniversalTask> taskSnapshot = new ArrayList<UniversalTask>(tasks);
        tasks.clear();
        for (UniversalTask task : taskSnapshot) {
            cancelQuietly(task);
        }

        // 3. 注销全部 Bukkit 监听器
        for (Listener listener : listenerSnapshot) {
            try {
                HandlerList.unregisterAll(listener);
            } catch (Throwable ex) {
                logger.warn("Module '{}' failed to unregister listener {}: {}",
                        moduleId, listener.getClass().getSimpleName(), ex.getMessage());
            }
        }

        // 4. 动态注销全部托管命令
        for (String command : commandSnapshot) {
            try {
                commandManager.unregisterCommand(command);
            } catch (Throwable ex) {
                logger.error(ex, "Module '{}' failed to unregister command '{}': {}",
                        moduleId, command, ex.getMessage());
            }
        }
    }

    private UniversalTask submitOneShot(@NotNull final Runnable runnable, @NotNull Function<Runnable, UniversalTask> submitter) {
        Objects.requireNonNull(runnable, "runnable");
        ensureOpen();
        final AtomicReference<UniversalTask> ref = new AtomicReference<UniversalTask>();
        final AtomicBoolean finished = new AtomicBoolean(false);
        Runnable wrapped = new Runnable() {
            @Override
            public void run() {
                try {
                    runnable.run();
                } finally {
                    finished.set(true);
                    UniversalTask current = ref.get();
                    if (current != null) {
                        tasks.remove(current);
                    }
                }
            }
        };
        UniversalTask task = submitter.apply(wrapped);
        ref.set(task);
        if (task != null && !finished.get() && !task.isCancelled()) {
            if (closed.get()) {
                cancelQuietly(task);
            } else {
                tasks.add(task);
                if (finished.get() || task.isCancelled()) {
                    tasks.remove(task);
                } else if (closed.get()) {
                    tasks.remove(task);
                    cancelQuietly(task);
                }
            }
        }
        return task;
    }

    private void ensureOpen() {
        if (closed.get()) {
            throw new IllegalStateException("Module '" + moduleId + "' context is closed");
        }
    }

    @Nullable
    private static String extractCommandName(@NotNull Object commandInstance) {
        if (commandInstance instanceof CommandNode) {
            String literal = ((CommandNode) commandInstance).getLiteral();
            return literal == null ? null : literal.trim().toLowerCase(Locale.ROOT);
        }
        Command annotation = commandInstance.getClass().getAnnotation(Command.class);
        if (annotation != null && !annotation.name().trim().isEmpty()) {
            return annotation.name().trim().toLowerCase(Locale.ROOT);
        }
        return null;
    }

    private void cancelQuietly(@Nullable UniversalTask task) {
        if (task == null) {
            return;
        }
        try {
            task.cancel();
        } catch (Throwable ex) {
            logger.warn("Module '{}' failed to cancel task: {}", moduleId, ex.getMessage());
        }
    }

    private void runQuietly(@NotNull Runnable action, @NotNull String label) {
        try {
            action.run();
        } catch (Throwable ex) {
            logger.warn("Module '{}' {} error: {}", moduleId, label, ex.getMessage());
        }
    }
}
