package cn.yvmou.ylib.event;

import cn.yvmou.ylib.ServerType;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.block.Block;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.entity.PlayerDeathEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

/**
 * {@link RespawnService} 默认实现：三平台（Canvas / Folia / Paper-Spigot）精确分流与零重复触发保证。
 */
public final class RespawnServiceImpl implements RespawnService {

    enum Mode {
        CANVAS,
        FOLIA,
        STANDARD
    }

    interface ClassLookup {
        @Nullable
        Class<? extends Event> loadEventClass(@NotNull String className);
    }

    private static final long DEFAULT_DUPLICATE_WINDOW_NANOS = TimeUnit.SECONDS.toNanos(5L);
    private static final long DEFAULT_FALLBACK_TIMEOUT_NANOS = TimeUnit.MINUTES.toNanos(30L);
    private static final long FALLBACK_POLL_DELAY_TICKS = 1L;
    private static final long FALLBACK_POLL_PERIOD_TICKS = 5L;
    // 30 分钟 * 60 秒 * 20 TPS / 5 ticks = 7200 次轮询
    private static final int DEFAULT_MAX_FALLBACK_POLLS = 7200;
    private static final double RESPAWN_BLOCK_MATCH_DISTANCE_SQ = 64.0D;

    private static final Object FALLBACK_SOURCE = new Object();

    private static final Comparator<SubscriptionImpl> PRIORITY_ORDER = new Comparator<SubscriptionImpl>() {
        @Override
        public int compare(SubscriptionImpl a, SubscriptionImpl b) {
            int cmp = Integer.compare(a.priority.getSlot(), b.priority.getSlot());
            if (cmp != 0) {
                return cmp;
            }
            return Long.compare(a.sequence, b.sequence);
        }
    };

    private final Plugin defaultPlugin;
    private final Supplier<UniversalScheduler> schedulerSupplier;
    @Nullable
    private final Logger logger;
    private final RespawnEventReflector reflector = new RespawnEventReflector();
    private final LongSupplier nanoClock;
    private final long duplicateWindowNanos;
    private final long fallbackTimeoutNanos;
    private final int maxFallbackPolls;

    private final Mode mode;
    @Nullable
    private final Class<? extends Event> canvasRespawnClass;
    @Nullable
    private final Class<? extends Event> canvasPostRespawnClass;
    @Nullable
    private final Class<? extends Event> paperPostRespawnClass;

    private final AtomicLong subscriptionSequence = new AtomicLong(0L);
    private final AtomicLong deathEpochGenerator = new AtomicLong(0L);
    private final CopyOnWriteArrayList<SubscriptionImpl> respawnSubscriptions =
            new CopyOnWriteArrayList<SubscriptionImpl>();
    private final CopyOnWriteArrayList<SubscriptionImpl> postRespawnSubscriptions =
            new CopyOnWriteArrayList<SubscriptionImpl>();

    private final ConcurrentHashMap<UUID, DeathCycle> deathCycles =
            new ConcurrentHashMap<UUID, DeathCycle>();

    private final Object trackerLock = new Object();
    @Nullable
    private Listener trackerListener;

    public RespawnServiceImpl(
            @NotNull Plugin defaultPlugin,
            @NotNull ServerType serverType,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        this(
                defaultPlugin,
                serverType,
                schedulerSupplier,
                logger,
                defaultClassLookup(),
                System::nanoTime,
                DEFAULT_DUPLICATE_WINDOW_NANOS,
                DEFAULT_FALLBACK_TIMEOUT_NANOS,
                DEFAULT_MAX_FALLBACK_POLLS
        );
    }

    RespawnServiceImpl(
            @NotNull Plugin defaultPlugin,
            @NotNull ServerType serverType,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger,
            @NotNull ClassLookup classLookup,
            @NotNull LongSupplier nanoClock,
            long duplicateWindowNanos,
            long fallbackTimeoutNanos,
            int maxFallbackPolls
    ) {
        this.defaultPlugin = Objects.requireNonNull(defaultPlugin, "defaultPlugin");
        Objects.requireNonNull(serverType, "serverType");
        this.schedulerSupplier = Objects.requireNonNull(schedulerSupplier, "schedulerSupplier");
        this.logger = logger;
        Objects.requireNonNull(classLookup, "classLookup");
        this.nanoClock = Objects.requireNonNull(nanoClock, "nanoClock");
        this.duplicateWindowNanos = Math.max(0L, duplicateWindowNanos);
        this.fallbackTimeoutNanos = Math.max(1L, fallbackTimeoutNanos);
        this.maxFallbackPolls = Math.max(1, maxFallbackPolls);

        this.canvasRespawnClass = classLookup.loadEventClass(RespawnEventReflector.CANVAS_RESPAWN_EVENT);
        this.canvasPostRespawnClass = classLookup.loadEventClass(RespawnEventReflector.CANVAS_POST_RESPAWN_EVENT);
        this.paperPostRespawnClass = classLookup.loadEventClass(RespawnEventReflector.PAPER_POST_RESPAWN_EVENT);

        if (this.canvasRespawnClass != null) {
            this.mode = Mode.CANVAS;
        } else if (serverType == ServerType.FOLIA || serverType == ServerType.CANVAS) {
            this.mode = Mode.FOLIA;
        } else {
            this.mode = Mode.STANDARD;
        }
    }

    Mode getMode() {
        return mode;
    }

    int getActiveDeathCycleCount() {
        return deathCycles.size();
    }

    boolean isTrackerAttached() {
        synchronized (trackerLock) {
            return trackerListener != null;
        }
    }

    @Override
    @NotNull
    public RespawnSubscription onRespawn(@NotNull Consumer<RespawnContext> handler) {
        return onRespawn(defaultPlugin, EventPriority.NORMAL, handler);
    }

    @Override
    @NotNull
    public RespawnSubscription onRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler) {
        return onRespawn(defaultPlugin, priority, handler);
    }

    @Override
    @NotNull
    public RespawnSubscription onRespawn(
            @NotNull Plugin plugin,
            @NotNull EventPriority priority,
            @NotNull Consumer<RespawnContext> handler
    ) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(handler, "handler");

        Listener marker = new Listener() {
        };
        final SubscriptionImpl subscription = new SubscriptionImpl(
                subscriptionSequence.incrementAndGet(),
                false,
                plugin,
                priority,
                handler,
                marker
        );

        PluginManager pluginManager = requirePluginManager(plugin);
        final Class<? extends Event> eventClass = resolveRespawnEventClass();
        final boolean standardBukkitEvent = (eventClass == PlayerRespawnEvent.class);

        EventExecutor executor = new EventExecutor() {
            @Override
            public void execute(@NotNull Listener listener, @NotNull Event event) {
                if (!subscription.isActive() || !eventClass.isInstance(event)) {
                    return;
                }
                if (standardBukkitEvent) {
                    handleStandardRespawnEvent(subscription, (PlayerRespawnEvent) event);
                } else {
                    handleReflectiveRespawnEvent(subscription, event);
                }
            }
        };

        respawnSubscriptions.add(subscription);
        try {
            ensureTrackerAttachedIfNeeded();
            pluginManager.registerEvent(eventClass, marker, priority, executor, plugin, false);
        } catch (Throwable ex) {
            respawnSubscriptions.remove(subscription);
            HandlerList.unregisterAll(marker);
            detachTrackerIfUnused();
            throw ex;
        }
        return subscription;
    }

    @Override
    @NotNull
    public RespawnSubscription onPostRespawn(@NotNull Consumer<RespawnContext> handler) {
        return onPostRespawn(defaultPlugin, EventPriority.NORMAL, handler);
    }

    @Override
    @NotNull
    public RespawnSubscription onPostRespawn(@NotNull EventPriority priority, @NotNull Consumer<RespawnContext> handler) {
        return onPostRespawn(defaultPlugin, priority, handler);
    }

    @Override
    @NotNull
    public RespawnSubscription onPostRespawn(
            @NotNull Plugin plugin,
            @NotNull EventPriority priority,
            @NotNull Consumer<RespawnContext> handler
    ) {
        Objects.requireNonNull(plugin, "plugin");
        Objects.requireNonNull(priority, "priority");
        Objects.requireNonNull(handler, "handler");

        Listener marker = new Listener() {
        };
        final SubscriptionImpl subscription = new SubscriptionImpl(
                subscriptionSequence.incrementAndGet(),
                true,
                plugin,
                priority,
                handler,
                marker
        );

        PluginManager pluginManager = requirePluginManager(plugin);
        final Class<? extends Event> postEventClass = resolvePostRespawnEventClass();

        EventExecutor executor;
        final Class<? extends Event> registeredClass;
        if (postEventClass != null) {
            registeredClass = postEventClass;
            executor = new EventExecutor() {
                @Override
                public void execute(@NotNull Listener listener, @NotNull Event event) {
                    if (!subscription.isActive() || !postEventClass.isInstance(event)) {
                        return;
                    }
                    handleNativePostRespawnEvent(subscription, event);
                }
            };
        } else {
            // Spigot 等不存在 PlayerPostRespawnEvent 的环境：监听重生事件并在下一 tick 实体线程派发
            registeredClass = resolveRespawnEventClass();
            executor = new EventExecutor() {
                @Override
                public void execute(@NotNull Listener listener, @NotNull Event event) {
                    if (!subscription.isActive() || !registeredClass.isInstance(event)) {
                        return;
                    }
                    handleDelayedPostRespawnFromRespawnEvent(subscription, event);
                }
            };
        }

        postRespawnSubscriptions.add(subscription);
        try {
            ensureTrackerAttachedIfNeeded();
            pluginManager.registerEvent(registeredClass, marker, priority, executor, plugin, false);
        } catch (Throwable ex) {
            postRespawnSubscriptions.remove(subscription);
            HandlerList.unregisterAll(marker);
            detachTrackerIfUnused();
            throw ex;
        }
        return subscription;
    }

    @Override
    public void unregisterAll() {
        List<SubscriptionImpl> all = new ArrayList<SubscriptionImpl>(respawnSubscriptions);
        all.addAll(postRespawnSubscriptions);
        for (SubscriptionImpl sub : all) {
            sub.unregister();
        }
        detachTrackerAndClearCycles();
    }

    // ==================== 重生前事件分发 ====================

    private void handleStandardRespawnEvent(@NotNull SubscriptionImpl sub, @NotNull PlayerRespawnEvent event) {
        Player player = event.getPlayer();
        if (player == null) {
            return;
        }
        PlayerRespawnEvent.RespawnReason reason = safeStandardRespawnReason(event);
        if (usesDeathCycleTracking() && !claimOrVerifyRespawn(player.getUniqueId(), event, reason)) {
            return;
        }
        RespawnEventReflector.EventMeta meta = reflector.metaFor(event.getClass());
        StandardRespawnContext ctx = new StandardRespawnContext(event, meta, reason);
        invokeSafely(sub, ctx);
    }

    private void handleReflectiveRespawnEvent(@NotNull SubscriptionImpl sub, @NotNull Event event) {
        RespawnEventReflector.EventMeta meta = reflector.metaFor(event.getClass());
        Player player = meta.getPlayer(event);
        if (player == null) {
            return;
        }
        PlayerRespawnEvent.RespawnReason reason = meta.getRespawnReason(event);
        if (usesDeathCycleTracking() && !claimOrVerifyRespawn(player.getUniqueId(), event, reason)) {
            return;
        }
        ReflectiveRespawnContext ctx = new ReflectiveRespawnContext(player, event, meta, reason);
        invokeSafely(sub, ctx);
        // 极端防御：若底层反射事件不支持原地改坐标，但回调调用了 setRespawnLocation，则自动补发 teleportAsync
        Location deferred = ctx.consumeRequestedTeleport();
        if (deferred != null && player.isOnline()) {
            schedulerSupplier.get().teleportAsync(player, deferred);
        }
    }

    // ==================== 重生后事件分发 ====================

    private void handleNativePostRespawnEvent(@NotNull final SubscriptionImpl sub, @NotNull Event event) {
        RespawnEventReflector.EventMeta meta = reflector.metaFor(event.getClass());
        final Player player = meta.getPlayer(event);
        if (player == null) {
            return;
        }
        PlayerRespawnEvent.RespawnReason reason = meta.getRespawnReason(event);
        if (usesDeathCycleTracking() && !claimOrVerifyPostRespawn(player.getUniqueId(), event, reason)) {
            return;
        }
        Location respawnLoc = meta.getRespawnLocation(event);
        if (respawnLoc == null) {
            respawnLoc = RespawnEventReflector.safePlayerLocation(player);
        }
        final DeferredTeleportRespawnContext ctx = new DeferredTeleportRespawnContext(
                player,
                respawnLoc,
                meta.isBedSpawn(event),
                meta.isAnchorSpawn(event),
                meta.isMissingRespawnBlock(event),
                reason,
                false
        );

        UniversalScheduler scheduler = schedulerSupplier.get();
        if (reflector.isOnEntityThread(scheduler, player)) {
            invokePostRespawnAndTeleport(sub, ctx, scheduler);
        } else {
            scheduler.runTask(sub.plugin, player, new Runnable() {
                @Override
                public void run() {
                    if (sub.isActive() && player.isOnline()) {
                        invokePostRespawnAndTeleport(sub, ctx, schedulerSupplier.get());
                    }
                }
            });
        }
    }

    private void handleDelayedPostRespawnFromRespawnEvent(@NotNull final SubscriptionImpl sub, @NotNull final Event event) {
        final RespawnEventReflector.EventMeta meta = reflector.metaFor(event.getClass());
        final Player player = meta.getPlayer(event);
        if (player == null) {
            return;
        }
        final PlayerRespawnEvent.RespawnReason reason = meta.getRespawnReason(event);
        if (usesDeathCycleTracking() && !claimOrVerifyPostRespawn(player.getUniqueId(), event, reason)) {
            return;
        }
        final boolean bedSpawn = meta.isBedSpawn(event);
        final boolean anchorSpawn = meta.isAnchorSpawn(event);
        final boolean missingBlock = meta.isMissingRespawnBlock(event);

        schedulerSupplier.get().runLater(sub.plugin, player, new Runnable() {
            @Override
            public void run() {
                if (!sub.isActive() || !player.isOnline()) {
                    return;
                }
                // 此时所有 PlayerRespawnEvent 优先级已执行完毕，可读取最终重生目标位置
                Location finalLoc = meta.getRespawnLocation(event);
                if (finalLoc == null) {
                    finalLoc = RespawnEventReflector.safePlayerLocation(player);
                }
                DeferredTeleportRespawnContext ctx = new DeferredTeleportRespawnContext(
                        player, finalLoc, bedSpawn, anchorSpawn, missingBlock, reason, false);
                invokePostRespawnAndTeleport(sub, ctx, schedulerSupplier.get());
            }
        }, 1L);
    }

    private void invokePostRespawnAndTeleport(
            @NotNull SubscriptionImpl sub,
            @NotNull DeferredTeleportRespawnContext ctx,
            @NotNull UniversalScheduler scheduler
    ) {
        invokeSafely(sub, ctx);
        Location target = ctx.consumeRequestedTeleport();
        if (target != null && ctx.getPlayer().isOnline()) {
            scheduler.teleportAsync(ctx.getPlayer(), target);
        }
    }

    // ==================== 死亡周期追踪与原版 Folia 兜底轮询 ====================

    private boolean usesDeathCycleTracking() {
        return mode == Mode.CANVAS || mode == Mode.FOLIA;
    }

    private void ensureTrackerAttachedIfNeeded() {
        if (!usesDeathCycleTracking()) {
            return;
        }
        synchronized (trackerLock) {
            if (trackerListener != null) {
                return;
            }
            PluginManager pm = requirePluginManager(defaultPlugin);
            Listener listener = new Listener() {
            };
            EventExecutor deathExecutor = new EventExecutor() {
                @Override
                public void execute(@NotNull Listener l, @NotNull Event event) {
                    if (event instanceof PlayerDeathEvent) {
                        onPlayerDeath((PlayerDeathEvent) event);
                    }
                }
            };
            EventExecutor quitExecutor = new EventExecutor() {
                @Override
                public void execute(@NotNull Listener l, @NotNull Event event) {
                    if (event instanceof PlayerQuitEvent) {
                        onPlayerQuit((PlayerQuitEvent) event);
                    }
                }
            };
            pm.registerEvent(PlayerDeathEvent.class, listener, EventPriority.MONITOR, deathExecutor, defaultPlugin, true);
            pm.registerEvent(PlayerQuitEvent.class, listener, EventPriority.MONITOR, quitExecutor, defaultPlugin, false);
            this.trackerListener = listener;
        }
    }

    private void detachTrackerIfUnused() {
        if (!respawnSubscriptions.isEmpty() || !postRespawnSubscriptions.isEmpty()) {
            return;
        }
        detachTrackerAndClearCycles();
    }

    private void detachTrackerAndClearCycles() {
        Listener toUnregister;
        synchronized (trackerLock) {
            toUnregister = trackerListener;
            trackerListener = null;
        }
        if (toUnregister != null) {
            try {
                HandlerList.unregisterAll(toUnregister);
            } catch (Throwable ignored) {
            }
        }
        for (DeathCycle cycle : new ArrayList<DeathCycle>(deathCycles.values())) {
            cancelPollTask(cycle);
        }
        deathCycles.clear();
    }

    private void onPlayerDeath(@NotNull PlayerDeathEvent event) {
        final Player player = event.getEntity();
        if (player == null) {
            return;
        }
        if (respawnSubscriptions.isEmpty() && postRespawnSubscriptions.isEmpty()) {
            return;
        }
        final UUID playerId = player.getUniqueId();
        boolean hadConfiguredRespawn = reflector.readConfiguredRespawnLocation(player) != null;
        final DeathCycle cycle = new DeathCycle(
                deathEpochGenerator.incrementAndGet(),
                nanoClock.getAsLong(),
                hadConfiguredRespawn
        );
        DeathCycle previous = deathCycles.put(playerId, cycle);
        if (previous != null) {
            cancelPollTask(previous);
        }

        if (mode == Mode.FOLIA) {
            startFoliaFallbackPolling(player, playerId, cycle);
        }
    }

    private void onPlayerQuit(@NotNull PlayerQuitEvent event) {
        Player player = event.getPlayer();
        if (player == null) {
            return;
        }
        DeathCycle cycle = deathCycles.remove(player.getUniqueId());
        if (cycle != null) {
            cancelPollTask(cycle);
        }
    }

    private void startFoliaFallbackPolling(
            @NotNull final Player player,
            @NotNull final UUID playerId,
            @NotNull final DeathCycle cycle
    ) {
        final AtomicLong pollCount = new AtomicLong(0L);
        Runnable pollTaskBody = new Runnable() {
            @Override
            public void run() {
                if (deathCycles.get(playerId) != cycle
                        || cycle.isAnyClaimed()
                        || (respawnSubscriptions.isEmpty() && postRespawnSubscriptions.isEmpty())) {
                    cancelPollTask(cycle);
                    return;
                }
                if (!player.isOnline()) {
                    deathCycles.remove(playerId, cycle);
                    cancelPollTask(cycle);
                    return;
                }
                long count = pollCount.incrementAndGet();
                long elapsed = nanoClock.getAsLong() - cycle.createdNanos;
                if (count > maxFallbackPolls || elapsed >= fallbackTimeoutNanos) {
                    deathCycles.remove(playerId, cycle);
                    cancelPollTask(cycle);
                    return;
                }
                if (!player.isDead() && player.getHealth() > 0.0D) {
                    long now = nanoClock.getAsLong();
                    if (!cycle.tryClaimFallbackBoth(now)) {
                        cancelPollTask(cycle);
                        return;
                    }
                    cancelPollTask(cycle);
                    dispatchFoliaFallbackRespawn(player, cycle);
                }
            }
        };

        Runnable retiredCallback = new Runnable() {
            @Override
            public void run() {
                deathCycles.remove(playerId, cycle);
                cancelPollTask(cycle);
            }
        };

        UniversalTask task = schedulerSupplier.get().runTimer(
                defaultPlugin,
                player,
                pollTaskBody,
                FALLBACK_POLL_DELAY_TICKS,
                retiredCallback,
                FALLBACK_POLL_PERIOD_TICKS
        );
        cycle.setPollTask(task);
        if (cycle.isAnyClaimed() || deathCycles.get(playerId) != cycle) {
            cancelPollTask(cycle);
        }
    }

    private void dispatchFoliaFallbackRespawn(@NotNull final Player player, @NotNull DeathCycle cycle) {
        final UniversalScheduler scheduler = schedulerSupplier.get();
        Location currentLoc = RespawnEventReflector.safePlayerLocation(player);
        final SpawnFlags flags = detectFallbackSpawnFlags(scheduler, player, currentLoc, cycle.hadConfiguredRespawn);

        final DeferredTeleportRespawnContext respawnCtx = new DeferredTeleportRespawnContext(
                player,
                currentLoc,
                flags.bedSpawn,
                flags.anchorSpawn,
                flags.missingRespawnBlock,
                PlayerRespawnEvent.RespawnReason.DEATH,
                true
        );

        List<SubscriptionImpl> respawnSubs = snapshotByPriority(respawnSubscriptions);
        for (SubscriptionImpl sub : respawnSubs) {
            if (sub.isActive()) {
                invokeSafely(sub, respawnCtx);
            }
        }

        final Location requestedTeleport = respawnCtx.consumeRequestedTeleport();
        if (requestedTeleport != null && player.isOnline()) {
            CompletableFuture<Boolean> teleportFuture = scheduler.teleportAsync(player, requestedTeleport);
            teleportFuture.whenComplete(new BiConsumer<Boolean, Throwable>() {
                @Override
                public void accept(Boolean ok, Throwable err) {
                    if (err != null) {
                        logWarn("Folia fallback respawn teleportAsync failed for {}: {}", player.getName(), err.getMessage());
                    }
                    if (!player.isOnline()) {
                        return;
                    }
                    final Location postLoc = Boolean.TRUE.equals(ok)
                            ? requestedTeleport.clone()
                            : RespawnEventReflector.safePlayerLocation(player);
                    UniversalScheduler currentScheduler = schedulerSupplier.get();
                    if (reflector.isOnEntityThread(currentScheduler, player)) {
                        dispatchFoliaFallbackPostRespawn(player, postLoc, flags);
                    } else {
                        currentScheduler.runTask(defaultPlugin, player, new Runnable() {
                            @Override
                            public void run() {
                                if (player.isOnline()) {
                                    dispatchFoliaFallbackPostRespawn(player, postLoc, flags);
                                }
                            }
                        });
                    }
                }
            });
            return;
        }

        if (player.isOnline()) {
            dispatchFoliaFallbackPostRespawn(player, currentLoc, flags);
        }
    }

    private void dispatchFoliaFallbackPostRespawn(
            @NotNull Player player,
            @Nullable Location postLocation,
            @NotNull SpawnFlags flags
    ) {
        List<SubscriptionImpl> postSubs = snapshotByPriority(postRespawnSubscriptions);
        if (postSubs.isEmpty()) {
            return;
        }
        DeferredTeleportRespawnContext postCtx = new DeferredTeleportRespawnContext(
                player,
                postLocation,
                flags.bedSpawn,
                flags.anchorSpawn,
                flags.missingRespawnBlock,
                PlayerRespawnEvent.RespawnReason.DEATH,
                true
        );
        for (SubscriptionImpl sub : postSubs) {
            if (sub.isActive()) {
                invokeSafely(sub, postCtx);
            }
        }
        Location postTeleport = postCtx.consumeRequestedTeleport();
        if (postTeleport != null && player.isOnline()) {
            schedulerSupplier.get().teleportAsync(player, postTeleport);
        }
    }

    @NotNull
    private SpawnFlags detectFallbackSpawnFlags(
            @NotNull UniversalScheduler scheduler,
            @NotNull Player player,
            @Nullable Location currentLoc,
            boolean hadConfiguredRespawn
    ) {
        Location configured = reflector.readConfiguredRespawnLocation(player);
        boolean missingBlock = hadConfiguredRespawn && configured == null;
        if (configured == null || configured.getWorld() == null
                || currentLoc == null || currentLoc.getWorld() == null) {
            return new SpawnFlags(false, false, missingBlock);
        }
        if (!configured.getWorld().equals(currentLoc.getWorld())) {
            return new SpawnFlags(false, false, false);
        }
        if (configured.distanceSquared(currentLoc) > RESPAWN_BLOCK_MATCH_DISTANCE_SQ) {
            return new SpawnFlags(false, false, false);
        }

        // 在当前区域拥有该方块时检查床或重生锚方块材质
        Boolean anchorOrBed = probeRespawnBlockKind(scheduler, configured);
        if (anchorOrBed != null) {
            return anchorOrBed.booleanValue()
                    ? new SpawnFlags(false, true, false)
                    : new SpawnFlags(true, false, false);
        }

        // 方块状态不可读（如单测 Mock 世界）时按世界维度兜底推断
        World.Environment env = null;
        try {
            env = configured.getWorld().getEnvironment();
        } catch (Throwable ignored) {
        }
        if (env == World.Environment.NETHER) {
            return new SpawnFlags(false, true, false);
        }
        return new SpawnFlags(true, false, false);
    }

    /**
     * 探测配置重生点及其紧邻方块是否为重生锚（返回 {@code TRUE}）或床（返回 {@code FALSE}），无法判定返回 {@code null}。
     */
    @Nullable
    private Boolean probeRespawnBlockKind(@NotNull UniversalScheduler scheduler, @NotNull Location center) {
        World world = center.getWorld();
        if (world == null) {
            return null;
        }
        try {
            if (!scheduler.isOwnedByCurrentRegion(center)) {
                return null;
            }
        } catch (Throwable ignored) {
            return null;
        }
        int bx = center.getBlockX();
        int by = center.getBlockY();
        int bz = center.getBlockZ();
        int[][] offsets = {
                {0, 0, 0},
                {0, -1, 0},
                {1, 0, 0},
                {-1, 0, 0},
                {0, 0, 1},
                {0, 0, -1}
        };
        for (int[] offset : offsets) {
            try {
                Block block = world.getBlockAt(bx + offset[0], by + offset[1], bz + offset[2]);
                if (block == null) {
                    continue;
                }
                Material type = block.getType();
                if (type == null) {
                    continue;
                }
                String name = type.name();
                if ("RESPAWN_ANCHOR".equals(name)) {
                    return Boolean.TRUE;
                }
                if (name.endsWith("_BED")) {
                    return Boolean.FALSE;
                }
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    // ==================== 死亡周期去重判定 ====================

    private boolean claimOrVerifyRespawn(
            @NotNull UUID playerId,
            @NotNull Event event,
            @Nullable PlayerRespawnEvent.RespawnReason reason
    ) {
        if (reason != null && reason != PlayerRespawnEvent.RespawnReason.DEATH) {
            return true;
        }
        DeathCycle cycle = deathCycles.get(playerId);
        if (cycle == null) {
            return true;
        }
        long now = nanoClock.getAsLong();
        boolean allowed = cycle.claimOrMatchRespawn(event, now, duplicateWindowNanos);
        if (allowed) {
            cancelPollTask(cycle);
        }
        return allowed;
    }

    private boolean claimOrVerifyPostRespawn(
            @NotNull UUID playerId,
            @NotNull Event event,
            @Nullable PlayerRespawnEvent.RespawnReason reason
    ) {
        if (reason != null && reason != PlayerRespawnEvent.RespawnReason.DEATH) {
            return true;
        }
        DeathCycle cycle = deathCycles.get(playerId);
        if (cycle == null) {
            return true;
        }
        long now = nanoClock.getAsLong();
        boolean allowed = cycle.claimOrMatchPostRespawn(event, now, duplicateWindowNanos);
        if (allowed) {
            cancelPollTask(cycle);
        }
        return allowed;
    }

    // ==================== 辅助工具 ====================

    @NotNull
    private Class<? extends Event> resolveRespawnEventClass() {
        if (mode == Mode.CANVAS && canvasRespawnClass != null) {
            return canvasRespawnClass;
        }
        return PlayerRespawnEvent.class;
    }

    @Nullable
    private Class<? extends Event> resolvePostRespawnEventClass() {
        if (mode == Mode.CANVAS) {
            return canvasPostRespawnClass != null ? canvasPostRespawnClass : paperPostRespawnClass;
        }
        return paperPostRespawnClass;
    }

    @NotNull
    private static PluginManager requirePluginManager(@NotNull Plugin plugin) {
        Server server = plugin.getServer();
        if (server == null || server.getPluginManager() == null) {
            throw new IllegalStateException("PluginManager is not available for plugin: " + plugin.getName());
        }
        return server.getPluginManager();
    }

    @NotNull
    private static List<SubscriptionImpl> snapshotByPriority(@NotNull CopyOnWriteArrayList<SubscriptionImpl> list) {
        List<SubscriptionImpl> snapshot = new ArrayList<SubscriptionImpl>(list);
        Collections.sort(snapshot, PRIORITY_ORDER);
        return snapshot;
    }

    private void invokeSafely(@NotNull SubscriptionImpl sub, @NotNull RespawnContext ctx) {
        try {
            sub.handler.accept(ctx);
        } catch (Throwable ex) {
            logError(ex, "Unhandled exception in {} handler (plugin={}): {}",
                    sub.postRespawn ? "onPostRespawn" : "onRespawn",
                    sub.plugin.getName(),
                    ex.getMessage());
        }
    }

    private static void cancelPollTask(@NotNull DeathCycle cycle) {
        UniversalTask task = cycle.clearPollTask();
        if (task != null) {
            try {
                task.cancel();
            } catch (Throwable ignored) {
            }
        }
    }

    @Nullable
    private static PlayerRespawnEvent.RespawnReason safeStandardRespawnReason(@NotNull PlayerRespawnEvent event) {
        try {
            return event.getRespawnReason();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @NotNull
    private static Location validateLocation(@Nullable Location location) {
        if (location == null) {
            throw new IllegalArgumentException("Respawn location cannot be null");
        }
        if (location.getWorld() == null) {
            throw new IllegalArgumentException("Respawn world cannot be null");
        }
        return location.clone();
    }

    private void logWarn(@NotNull String message, Object... args) {
        if (logger != null) {
            logger.warn(message, args);
        }
    }

    private void logError(@NotNull Throwable ex, @NotNull String message, Object... args) {
        if (logger != null) {
            logger.error(ex, message, args);
        }
    }

    @NotNull
    private static ClassLookup defaultClassLookup() {
        return new ClassLookup() {
            @Override
            @Nullable
            @SuppressWarnings("unchecked")
            public Class<? extends Event> loadEventClass(@NotNull String className) {
                try {
                    Class<?> raw = Class.forName(className, false, RespawnServiceImpl.class.getClassLoader());
                    if (Event.class.isAssignableFrom(raw)) {
                        return (Class<? extends Event>) raw;
                    }
                    return null;
                } catch (Throwable ignored) {
                    return null;
                }
            }
        };
    }

    // ==================== 内部数据结构与上下文实现 ====================

    private final class SubscriptionImpl implements RespawnSubscription {
        private final long sequence;
        private final boolean postRespawn;
        private final Plugin plugin;
        private final EventPriority priority;
        private final Consumer<RespawnContext> handler;
        private final Listener marker;
        private final AtomicBoolean active = new AtomicBoolean(true);

        private SubscriptionImpl(
                long sequence,
                boolean postRespawn,
                @NotNull Plugin plugin,
                @NotNull EventPriority priority,
                @NotNull Consumer<RespawnContext> handler,
                @NotNull Listener marker
        ) {
            this.sequence = sequence;
            this.postRespawn = postRespawn;
            this.plugin = plugin;
            this.priority = priority;
            this.handler = handler;
            this.marker = marker;
        }

        @Override
        public boolean isActive() {
            return active.get();
        }

        @Override
        public void unregister() {
            if (!active.compareAndSet(true, false)) {
                return;
            }
            if (postRespawn) {
                postRespawnSubscriptions.remove(this);
            } else {
                respawnSubscriptions.remove(this);
            }
            try {
                HandlerList.unregisterAll(marker);
            } catch (Throwable ignored) {
            }
            detachTrackerIfUnused();
        }
    }

    private static final class DeathCycle {
        final long epoch;
        final long createdNanos;
        final boolean hadConfiguredRespawn;

        @Nullable
        private Object claimedRespawnSource;
        private long respawnClaimedNanos;
        @Nullable
        private Object claimedPostRespawnSource;
        private long postRespawnClaimedNanos;
        @Nullable
        private UniversalTask pollTask;

        private DeathCycle(long epoch, long createdNanos, boolean hadConfiguredRespawn) {
            this.epoch = epoch;
            this.createdNanos = createdNanos;
            this.hadConfiguredRespawn = hadConfiguredRespawn;
        }

        synchronized boolean isAnyClaimed() {
            return claimedRespawnSource != null || claimedPostRespawnSource != null;
        }

        synchronized boolean tryClaimFallbackBoth(long nowNanos) {
            if (claimedRespawnSource != null || claimedPostRespawnSource != null) {
                return false;
            }
            claimedRespawnSource = FALLBACK_SOURCE;
            respawnClaimedNanos = nowNanos;
            claimedPostRespawnSource = FALLBACK_SOURCE;
            postRespawnClaimedNanos = nowNanos;
            return true;
        }

        synchronized boolean claimOrMatchRespawn(@NotNull Object eventSource, long nowNanos, long duplicateWindowNanos) {
            if (claimedRespawnSource == null) {
                claimedRespawnSource = eventSource;
                respawnClaimedNanos = nowNanos;
                return true;
            }
            if (claimedRespawnSource == eventSource) {
                return true;
            }
            if (claimedRespawnSource == FALLBACK_SOURCE) {
                return false;
            }
            if ((nowNanos - respawnClaimedNanos) <= duplicateWindowNanos) {
                return false;
            }
            // 超出短窗口的陈旧周期视为新重生
            claimedRespawnSource = eventSource;
            respawnClaimedNanos = nowNanos;
            return true;
        }

        synchronized boolean claimOrMatchPostRespawn(@NotNull Object eventSource, long nowNanos, long duplicateWindowNanos) {
            if (claimedPostRespawnSource == null) {
                claimedPostRespawnSource = eventSource;
                postRespawnClaimedNanos = nowNanos;
                return true;
            }
            if (claimedPostRespawnSource == eventSource) {
                return true;
            }
            if (claimedPostRespawnSource == FALLBACK_SOURCE) {
                return false;
            }
            if ((nowNanos - postRespawnClaimedNanos) <= duplicateWindowNanos) {
                return false;
            }
            claimedPostRespawnSource = eventSource;
            postRespawnClaimedNanos = nowNanos;
            return true;
        }

        synchronized void setPollTask(@Nullable UniversalTask task) {
            this.pollTask = task;
        }

        @Nullable
        synchronized UniversalTask clearPollTask() {
            UniversalTask task = this.pollTask;
            this.pollTask = null;
            return task;
        }
    }

    private static final class SpawnFlags {
        final boolean bedSpawn;
        final boolean anchorSpawn;
        final boolean missingRespawnBlock;

        private SpawnFlags(boolean bedSpawn, boolean anchorSpawn, boolean missingRespawnBlock) {
            this.bedSpawn = bedSpawn;
            this.anchorSpawn = anchorSpawn;
            this.missingRespawnBlock = missingRespawnBlock;
        }
    }

    private static final class StandardRespawnContext implements RespawnContext {
        private final PlayerRespawnEvent event;
        private final RespawnEventReflector.EventMeta meta;
        @Nullable
        private final PlayerRespawnEvent.RespawnReason reason;

        private StandardRespawnContext(
                @NotNull PlayerRespawnEvent event,
                @NotNull RespawnEventReflector.EventMeta meta,
                @Nullable PlayerRespawnEvent.RespawnReason reason
        ) {
            this.event = event;
            this.meta = meta;
            this.reason = reason;
        }

        @Override
        @NotNull
        public Player getPlayer() {
            return event.getPlayer();
        }

        @Override
        @Nullable
        public Location getRespawnLocation() {
            return RespawnEventReflector.cloneOrNull(event.getRespawnLocation());
        }

        @Override
        public void setRespawnLocation(@NotNull Location location) {
            event.setRespawnLocation(validateLocation(location));
        }

        @Override
        public boolean canModifyRespawnLocation() {
            return true;
        }

        @Override
        public boolean isBedSpawn() {
            return event.isBedSpawn();
        }

        @Override
        public boolean isAnchorSpawn() {
            return event.isAnchorSpawn();
        }

        @Override
        public boolean isMissingRespawnBlock() {
            return meta.isMissingRespawnBlock(event);
        }

        @Override
        @Nullable
        public PlayerRespawnEvent.RespawnReason getReason() {
            return reason;
        }

        @Override
        public boolean isFallback() {
            return false;
        }
    }

    private static final class ReflectiveRespawnContext implements RespawnContext {
        private final Player player;
        private final Event event;
        private final RespawnEventReflector.EventMeta meta;
        @Nullable
        private final PlayerRespawnEvent.RespawnReason reason;
        @Nullable
        private Location requestedTeleport;

        private ReflectiveRespawnContext(
                @NotNull Player player,
                @NotNull Event event,
                @NotNull RespawnEventReflector.EventMeta meta,
                @Nullable PlayerRespawnEvent.RespawnReason reason
        ) {
            this.player = player;
            this.event = event;
            this.meta = meta;
            this.reason = reason;
        }

        @Override
        @NotNull
        public Player getPlayer() {
            return player;
        }

        @Override
        @Nullable
        public Location getRespawnLocation() {
            if (requestedTeleport != null) {
                return requestedTeleport.clone();
            }
            return meta.getRespawnLocation(event);
        }

        @Override
        public void setRespawnLocation(@NotNull Location location) {
            Location validated = validateLocation(location);
            if (meta.canSetRespawnLocation()) {
                meta.setRespawnLocation(event, validated);
            } else {
                this.requestedTeleport = validated;
            }
        }

        @Override
        public boolean canModifyRespawnLocation() {
            return meta.canSetRespawnLocation();
        }

        @Override
        public boolean isBedSpawn() {
            return meta.isBedSpawn(event);
        }

        @Override
        public boolean isAnchorSpawn() {
            return meta.isAnchorSpawn(event);
        }

        @Override
        public boolean isMissingRespawnBlock() {
            return meta.isMissingRespawnBlock(event);
        }

        @Override
        @Nullable
        public PlayerRespawnEvent.RespawnReason getReason() {
            return reason;
        }

        @Override
        public boolean isFallback() {
            return false;
        }

        @Nullable
        Location consumeRequestedTeleport() {
            Location loc = this.requestedTeleport;
            this.requestedTeleport = null;
            return loc;
        }
    }

    private static final class DeferredTeleportRespawnContext implements RespawnContext {
        private final Player player;
        @Nullable
        private Location currentLocation;
        @Nullable
        private Location requestedTeleport;
        private final boolean bedSpawn;
        private final boolean anchorSpawn;
        private final boolean missingRespawnBlock;
        @Nullable
        private final PlayerRespawnEvent.RespawnReason reason;
        private final boolean fallback;

        private DeferredTeleportRespawnContext(
                @NotNull Player player,
                @Nullable Location currentLocation,
                boolean bedSpawn,
                boolean anchorSpawn,
                boolean missingRespawnBlock,
                @Nullable PlayerRespawnEvent.RespawnReason reason,
                boolean fallback
        ) {
            this.player = player;
            this.currentLocation = RespawnEventReflector.cloneOrNull(currentLocation);
            this.bedSpawn = bedSpawn;
            this.anchorSpawn = anchorSpawn;
            this.missingRespawnBlock = missingRespawnBlock;
            this.reason = reason;
            this.fallback = fallback;
        }

        @Override
        @NotNull
        public Player getPlayer() {
            return player;
        }

        @Override
        @Nullable
        public Location getRespawnLocation() {
            return RespawnEventReflector.cloneOrNull(currentLocation);
        }

        @Override
        public void setRespawnLocation(@NotNull Location location) {
            Location validated = validateLocation(location);
            this.currentLocation = validated;
            this.requestedTeleport = validated.clone();
        }

        @Override
        public boolean canModifyRespawnLocation() {
            return false;
        }

        @Override
        public boolean isBedSpawn() {
            return bedSpawn;
        }

        @Override
        public boolean isAnchorSpawn() {
            return anchorSpawn;
        }

        @Override
        public boolean isMissingRespawnBlock() {
            return missingRespawnBlock;
        }

        @Override
        @Nullable
        public PlayerRespawnEvent.RespawnReason getReason() {
            return reason;
        }

        @Override
        public boolean isFallback() {
            return fallback;
        }

        @Nullable
        Location consumeRequestedTeleport() {
            Location loc = this.requestedTeleport;
            this.requestedTeleport = null;
            return loc;
        }
    }
}
