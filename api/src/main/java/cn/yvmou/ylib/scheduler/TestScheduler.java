package cn.yvmou.ylib.scheduler;

import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Predicate;

/**
 * 面向单元测试的零依赖 {@link UniversalScheduler} 实现（可直接配合 {@link cn.yvmou.ylib.YLib#init(org.bukkit.plugin.java.JavaPlugin, UniversalScheduler)} 注入）。
 * <p>
 * 支持两种执行模式与调度轨迹断言：
 * <ul>
 *   <li><b>立即模式</b>（{@link #immediate()}，默认）：{@code runTask} / {@code runAsync} / {@code teleportAsync} 同步立即执行，
 *       延迟与周期任务挂载到虚拟时钟上，通过 {@link #tick()} / {@link #tick(long)} 精确推进；</li>
 *   <li><b>手动虚拟时钟模式</b>（{@link #manual()}）：所有任务均入队等待 {@link #runPending()} 或 {@link #tick(long)} 驱动；</li>
 *   <li>完整记录每次调度的作用域（{@link Scope}）、插件、坐标/实体、延迟与周期，支持验证 Folia 区域/实体线程路由契约。</li>
 * </ul>
 */
public class TestScheduler implements UniversalScheduler {

    /** 调度作用域。 */
    public enum Scope {
        GLOBAL,
        LOCATION,
        ENTITY,
        ASYNC,
        TELEPORT
    }

    /** 单次调度记录（不可变快照）。 */
    public static final class Dispatch {
        private final Scope scope;
        @Nullable
        private final Plugin plugin;
        @Nullable
        private final Location location;
        @Nullable
        private final Entity entity;
        private final long delay;
        private final long period;
        private final boolean async;
        private final boolean repeating;
        private final long scheduledTick;

        Dispatch(@NotNull Scope scope,
                 @Nullable Plugin plugin,
                 @Nullable Location location,
                 @Nullable Entity entity,
                 long delay,
                 long period,
                 boolean async,
                 boolean repeating,
                 long scheduledTick) {
            this.scope = scope;
            this.plugin = plugin;
            this.location = location;
            this.entity = entity;
            this.delay = delay;
            this.period = period;
            this.async = async;
            this.repeating = repeating;
            this.scheduledTick = scheduledTick;
        }

        @NotNull
        public Scope getScope() {
            return scope;
        }

        @Nullable
        public Plugin getPlugin() {
            return plugin;
        }

        @Nullable
        public Location getLocation() {
            return location;
        }

        @Nullable
        public Entity getEntity() {
            return entity;
        }

        public long getDelay() {
            return delay;
        }

        public long getPeriod() {
            return period;
        }

        public boolean isAsync() {
            return async;
        }

        public boolean isRepeating() {
            return repeating;
        }

        public long getScheduledTick() {
            return scheduledTick;
        }

        @Override
        public String toString() {
            return "Dispatch{scope=" + scope
                    + ", delay=" + delay
                    + ", period=" + period
                    + ", async=" + async
                    + ", repeating=" + repeating
                    + ", tick=" + scheduledTick + '}';
        }
    }

    private final boolean immediateMode;
    @Nullable
    private volatile Plugin defaultPlugin;
    private volatile boolean executeDelayedImmediately;
    private volatile boolean folia = true;
    private volatile boolean ownedByCurrentRegion = true;
    private volatile Predicate<Location> regionOwnershipPredicate;
    private volatile boolean globalTickThread = true;
    private volatile boolean checkEntityValidity;

    private final AtomicLong currentTick = new AtomicLong(0L);
    private final List<Dispatch> dispatches = new CopyOnWriteArrayList<Dispatch>();
    private final List<ScheduledEntry> queue = new ArrayList<ScheduledEntry>();
    private final Object queueLock = new Object();
    private final Set<Entity> retiredEntities = Collections.newSetFromMap(new ConcurrentHashMap<Entity, Boolean>());

    /** 创建默认立即模式调度器（等价于 {@link #immediate()}）。 */
    public TestScheduler() {
        this(true);
    }

    /**
     * @param immediateMode {@code true} 为立即模式，{@code false} 为手动虚拟时钟模式
     */
    public TestScheduler(boolean immediateMode) {
        this.immediateMode = immediateMode;
    }

    /** 立即模式：即时任务同步立刻执行，延迟与周期任务由 {@link #tick(long)} 推进。 */
    @NotNull
    public static TestScheduler immediate() {
        return new TestScheduler(true);
    }

    /** 手动虚拟时钟模式：所有任务均排队等待 {@link #runPending()} 或 {@link #tick(long)}。 */
    @NotNull
    public static TestScheduler manual() {
        return new TestScheduler(false);
    }

    // ==================== 模拟环境开关 ====================

    @NotNull
    public TestScheduler defaultPlugin(@Nullable Plugin plugin) {
        this.defaultPlugin = plugin;
        return this;
    }

    @NotNull
    public TestScheduler folia(boolean folia) {
        this.folia = folia;
        return this;
    }

    @NotNull
    public TestScheduler ownedByCurrentRegion(boolean owned) {
        this.ownedByCurrentRegion = owned;
        this.regionOwnershipPredicate = null;
        return this;
    }

    @NotNull
    public TestScheduler ownedByCurrentRegion(@NotNull Predicate<Location> predicate) {
        this.regionOwnershipPredicate = Objects.requireNonNull(predicate, "predicate");
        return this;
    }

    @NotNull
    public TestScheduler globalTickThread(boolean global) {
        this.globalTickThread = global;
        return this;
    }

    /** 设为 {@code true} 时，一次性延迟任务（{@code runLater*}）也会在提交时立即同步执行；周期任务仍受虚拟时钟控制。 */
    @NotNull
    public TestScheduler executeDelayedImmediately(boolean enabled) {
        this.executeDelayedImmediately = enabled;
        return this;
    }

    /** 开启后除 {@link #retireEntity(Entity)} 外，还会按 Bukkit 语义校验 {@code Player#isOnline()} / {@code Entity#isValid()}。 */
    @NotNull
    public TestScheduler checkEntityValidity(boolean enabled) {
        this.checkEntityValidity = enabled;
        return this;
    }

    /** 标记某实体已退役，后续实体任务立即取消且已排队的周期任务将在下次 tick 自动取消并触发 {@code retired} 回调。 */
    public void retireEntity(@NotNull Entity entity) {
        retiredEntities.add(Objects.requireNonNull(entity, "entity"));
    }

    // ==================== 虚拟时钟控制 ====================

    public long currentTick() {
        return currentTick.get();
    }

    /** 虚拟时钟前进 1 tick 并执行所有到期任务，返回本次执行次数。 */
    public int tick() {
        return tick(1L);
    }

    /** 虚拟时钟按步前进 {@code ticks} tick，返回总执行次数。 */
    public int tick(long ticks) {
        if (ticks < 0L) {
            throw new IllegalArgumentException("ticks must be >= 0, got: " + ticks);
        }
        int executed = 0;
        for (long step = 0L; step < ticks; step++) {
            currentTick.incrementAndGet();
            executed += runDueTasks();
        }
        return executed;
    }

    /** 不推进时钟，执行当前 tick 及之前所有到期任务，返回执行次数。 */
    public int runPending() {
        return runDueTasks();
    }

    /** 当前队列中尚未取消且尚未完成的待执行任务数。 */
    public int pendingTaskCount() {
        synchronized (queueLock) {
            int count = 0;
            for (ScheduledEntry entry : queue) {
                if (!entry.cancelled && !entry.completed) {
                    count++;
                }
            }
            return count;
        }
    }

    // ==================== 调度记录查询 ====================

    @NotNull
    public List<Dispatch> dispatches() {
        return Collections.unmodifiableList(new ArrayList<Dispatch>(dispatches));
    }

    @NotNull
    public List<Dispatch> dispatches(@NotNull Scope scope) {
        Objects.requireNonNull(scope, "scope");
        List<Dispatch> filtered = new ArrayList<Dispatch>();
        for (Dispatch dispatch : dispatches) {
            if (dispatch.getScope() == scope) {
                filtered.add(dispatch);
            }
        }
        return Collections.unmodifiableList(filtered);
    }

    public void clearDispatches() {
        dispatches.clear();
    }

    /** 取消所有任务、清空记录并重置虚拟时钟与退役实体表。 */
    public void reset() {
        cancelAllTasks(null);
        dispatches.clear();
        retiredEntities.clear();
        currentTick.set(0L);
    }

    // ==================== UniversalScheduler 实现 ====================

    @Override
    public boolean isFolia() {
        return folia;
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull Location location) {
        Predicate<Location> pred = regionOwnershipPredicate;
        return pred != null ? pred.test(location) : ownedByCurrentRegion;
    }

    @Override
    public boolean isOwnedByCurrentRegion(@NotNull World world, int chunkX, int chunkZ) {
        Predicate<Location> pred = regionOwnershipPredicate;
        if (pred != null) {
            return pred.test(new Location(world, (chunkX << 4) + 8, 64, (chunkZ << 4) + 8));
        }
        return ownedByCurrentRegion;
    }

    @Override
    public boolean isGlobalTickThread() {
        return globalTickThread;
    }

    @Override
    public UniversalTask runTask(@NotNull Runnable runnable) {
        return schedule(Scope.GLOBAL, null, null, null, runnable, null, 0L, 0L, false, false);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, @NotNull Runnable runnable) {
        return schedule(Scope.GLOBAL, plugin, null, null, runnable, null, 0L, 0L, false, false);
    }

    @Override
    public UniversalTask runTask(Location location, @NotNull Runnable runnable) {
        return schedule(Scope.LOCATION, null, location, null, runnable, null, 0L, 0L, false, false);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Location location, @NotNull Runnable runnable) {
        return schedule(Scope.LOCATION, plugin, location, null, runnable, null, 0L, 0L, false, false);
    }

    @Override
    public UniversalTask runTask(Entity entity, @NotNull Runnable runnable) {
        return schedule(Scope.ENTITY, null, null, entity, runnable, null, 0L, 0L, false, false);
    }

    @Override
    public UniversalTask runTask(Plugin plugin, Entity entity, @NotNull Runnable runnable) {
        return schedule(Scope.ENTITY, plugin, null, entity, runnable, null, 0L, 0L, false, false);
    }

    @Override
    public UniversalTask runLater(@NotNull Runnable runnable, long delay) {
        return schedule(Scope.GLOBAL, null, null, null, runnable, null, UniversalScheduler.clampDelay(delay), 0L, false, false);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, @NotNull Runnable runnable, long delay) {
        return schedule(Scope.GLOBAL, plugin, null, null, runnable, null, UniversalScheduler.clampDelay(delay), 0L, false, false);
    }

    @Override
    public UniversalTask runLater(Location location, @NotNull Runnable runnable, long delay) {
        return schedule(Scope.LOCATION, null, location, null, runnable, null, UniversalScheduler.clampDelay(delay), 0L, false, false);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Location location, @NotNull Runnable runnable, long delay) {
        return schedule(Scope.LOCATION, plugin, location, null, runnable, null, UniversalScheduler.clampDelay(delay), 0L, false, false);
    }

    @Override
    public UniversalTask runLater(Entity entity, @NotNull Runnable runnable, long delay) {
        return schedule(Scope.ENTITY, null, null, entity, runnable, null, UniversalScheduler.clampDelay(delay), 0L, false, false);
    }

    @Override
    public UniversalTask runLater(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay) {
        return schedule(Scope.ENTITY, plugin, null, entity, runnable, null, UniversalScheduler.clampDelay(delay), 0L, false, false);
    }

    @Override
    public UniversalTask runTimer(@NotNull Runnable runnable, long delay, long period) {
        return schedule(Scope.GLOBAL, null, null, null, runnable, null,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), false, true);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, @NotNull Runnable runnable, long delay, long period) {
        return schedule(Scope.GLOBAL, plugin, null, null, runnable, null,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), false, true);
    }

    @Override
    public UniversalTask runTimer(Location location, @NotNull Runnable runnable, long delay, long period) {
        return schedule(Scope.LOCATION, null, location, null, runnable, null,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), false, true);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Location location, @NotNull Runnable runnable, long delay, long period) {
        return schedule(Scope.LOCATION, plugin, location, null, runnable, null,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), false, true);
    }

    @Override
    public UniversalTask runTimer(Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        return schedule(Scope.ENTITY, null, null, entity, runnable, retired,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), false, true);
    }

    @Override
    public UniversalTask runTimer(Plugin plugin, Entity entity, @NotNull Runnable runnable, long delay, @Nullable Runnable retired, long period) {
        return schedule(Scope.ENTITY, plugin, null, entity, runnable, retired,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), false, true);
    }

    @Override
    public UniversalTask runAsync(@NotNull Runnable runnable) {
        return schedule(Scope.ASYNC, null, null, null, runnable, null, 0L, 0L, true, false);
    }

    @Override
    public UniversalTask runAsync(Plugin plugin, @NotNull Runnable runnable) {
        return schedule(Scope.ASYNC, plugin, null, null, runnable, null, 0L, 0L, true, false);
    }

    @Override
    public UniversalTask runLaterAsync(@NotNull Runnable runnable, long delay) {
        return schedule(Scope.ASYNC, null, null, null, runnable, null, UniversalScheduler.clampDelay(delay), 0L, true, false);
    }

    @Override
    public UniversalTask runLaterAsync(Plugin plugin, @NotNull Runnable runnable, long delay) {
        return schedule(Scope.ASYNC, plugin, null, null, runnable, null, UniversalScheduler.clampDelay(delay), 0L, true, false);
    }

    @Override
    public UniversalTask runTimerAsync(@NotNull Runnable runnable, long delay, long period) {
        return schedule(Scope.ASYNC, null, null, null, runnable, null,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), true, true);
    }

    @Override
    public UniversalTask runTimerAsync(Plugin plugin, @NotNull Runnable runnable, long delay, long period) {
        return schedule(Scope.ASYNC, plugin, null, null, runnable, null,
                UniversalScheduler.clampDelay(delay), UniversalScheduler.clampDelay(period), true, true);
    }

    @Override
    public void cancelAllTasks(Plugin plugin) {
        synchronized (queueLock) {
            List<ScheduledEntry> remaining = new ArrayList<ScheduledEntry>();
            for (ScheduledEntry entry : queue) {
                boolean matches;
                if (plugin == null) {
                    matches = true;
                } else if (entry.scope == Scope.TELEPORT) {
                    matches = false;
                } else if (entry.plugin != null) {
                    matches = plugin.equals(entry.plugin);
                } else {
                    Plugin def = this.defaultPlugin;
                    matches = def == null || plugin.equals(def);
                }
                if (matches) {
                    entry.cancelled = true;
                } else {
                    remaining.add(entry);
                }
            }
            queue.clear();
            queue.addAll(remaining);
        }
    }

    @Override
    public void cancelTask(UniversalTask universalTask) {
        if (universalTask != null) {
            universalTask.cancel();
        }
    }

    @Override
    @NotNull
    public CompletableFuture<Boolean> teleportAsync(@NotNull final Entity entity, @NotNull final Location location) {
        final CompletableFuture<Boolean> future = new CompletableFuture<Boolean>();
        if (entity == null || location == null || isEntityRetired(entity)) {
            dispatches.add(new Dispatch(Scope.TELEPORT, null, location, entity, 0L, 0L, false, false, currentTick.get()));
            future.complete(Boolean.FALSE);
            return future;
        }
        schedule(Scope.TELEPORT, null, location, entity, new Runnable() {
            @Override
            public void run() {
                if (isEntityRetired(entity)) {
                    future.complete(Boolean.FALSE);
                    return;
                }
                try {
                    future.complete(entity.teleport(location));
                } catch (Throwable ex) {
                    future.completeExceptionally(ex);
                }
            }
        }, null, 0L, 0L, false, false);
        return future;
    }

    // ==================== 内部调度执行 ====================

    private UniversalTask schedule(Scope scope,
                                   @Nullable Plugin plugin,
                                   @Nullable Location location,
                                   @Nullable Entity entity,
                                   @NotNull Runnable runnable,
                                   @Nullable Runnable retired,
                                   long delay,
                                   long period,
                                   boolean async,
                                   boolean repeating) {
        long now = currentTick.get();
        dispatches.add(new Dispatch(scope, plugin, location, entity, delay, period, async, repeating, now));

        ScheduledEntry entry = new ScheduledEntry(
                plugin, scope, entity, runnable, retired, now + delay, period, async, repeating);

        if (scope == Scope.ENTITY && isEntityRetired(entity)) {
            entry.cancelled = true;
            return entry;
        }

        boolean runInline = !repeating && (
                (delay == 0L && immediateMode)
                        || (delay > 0L && executeDelayedImmediately)
        );
        if (runInline) {
            executeEntry(entry);
            return entry;
        }

        synchronized (queueLock) {
            queue.add(entry);
        }
        return entry;
    }

    private int runDueTasks() {
        int executed = 0;
        long now = currentTick.get();

        while (true) {
            List<ScheduledEntry> due = new ArrayList<ScheduledEntry>();
            synchronized (queueLock) {
                List<ScheduledEntry> stillQueued = new ArrayList<ScheduledEntry>();
                for (ScheduledEntry entry : queue) {
                    if (entry.cancelled || entry.completed) {
                        continue;
                    }
                    if (entry.nextRunTick <= now) {
                        due.add(entry);
                    } else {
                        stillQueued.add(entry);
                    }
                }
                queue.clear();
                queue.addAll(stillQueued);
            }

            if (due.isEmpty()) {
                break;
            }

            for (ScheduledEntry entry : due) {
                if (entry.cancelled || entry.completed) {
                    continue;
                }
                if (executeEntry(entry)) {
                    executed++;
                }
                if (entry.repeating && !entry.cancelled && !entry.completed) {
                    entry.nextRunTick = now + entry.period;
                    synchronized (queueLock) {
                        if (!entry.cancelled) {
                            queue.add(entry);
                        }
                    }
                }
            }
        }

        return executed;
    }

    private boolean executeEntry(ScheduledEntry entry) {
        if (entry.scope == Scope.ENTITY && isEntityRetired(entry.entity)) {
            entry.cancelled = true;
            if (entry.retiredInvoked.compareAndSet(false, true) && entry.retired != null) {
                entry.retired.run();
            }
            return false;
        }
        entry.running = true;
        try {
            entry.runnable.run();
        } finally {
            entry.running = false;
            if (!entry.repeating) {
                entry.completed = true;
            }
        }
        return true;
    }

    private boolean isEntityRetired(@Nullable Entity entity) {
        if (entity == null) {
            return true;
        }
        if (retiredEntities.contains(entity)) {
            return true;
        }
        if (!checkEntityValidity) {
            return false;
        }
        if (entity instanceof Player) {
            return !((Player) entity).isOnline();
        }
        return entity.isDead() || !entity.isValid();
    }

    private final class ScheduledEntry implements UniversalTask {
        @Nullable
        private final Plugin plugin;
        private final Scope scope;
        @Nullable
        private final Entity entity;
        private final Runnable runnable;
        @Nullable
        private final Runnable retired;
        private volatile long nextRunTick;
        private final long period;
        private final boolean async;
        private final boolean repeating;
        private final AtomicBoolean retiredInvoked = new AtomicBoolean(false);
        private volatile boolean cancelled;
        private volatile boolean running;
        private volatile boolean completed;

        private ScheduledEntry(@Nullable Plugin plugin,
                               Scope scope,
                               @Nullable Entity entity,
                               Runnable runnable,
                               @Nullable Runnable retired,
                               long nextRunTick,
                               long period,
                               boolean async,
                               boolean repeating) {
            this.plugin = plugin;
            this.scope = scope;
            this.entity = entity;
            this.runnable = runnable;
            this.retired = retired;
            this.nextRunTick = nextRunTick;
            this.period = period;
            this.async = async;
            this.repeating = repeating;
        }

        @Override
        public Plugin getOwningPlugin() {
            return plugin;
        }

        @Override
        public void cancel() {
            this.cancelled = true;
            synchronized (queueLock) {
                queue.remove(this);
            }
        }

        @Override
        public boolean isCancelled() {
            return cancelled;
        }

        @Override
        public boolean isCurrentlyRunning() {
            return running;
        }

        @Override
        public TaskType getType() {
            if (repeating) {
                return TaskType.REPEATING;
            }
            return async ? TaskType.ASYNC : TaskType.SYNC;
        }
    }
}
