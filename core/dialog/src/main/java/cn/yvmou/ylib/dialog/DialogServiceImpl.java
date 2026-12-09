package cn.yvmou.ylib.dialog;

import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.dialog.spi.DialogBackend;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.lang.invoke.MethodHandle;
import java.lang.invoke.MethodHandles;
import java.lang.invoke.MethodType;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Consumer;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * {@link DialogService} 默认实现（严格 Java 8，零 Paper 硬依赖）。
 * <ul>
 *     <li>惰性且重定位安全地发现 {@link DialogBackend}（仅当 Paper Dialog API 存在且 JVM >= 21 时加载）；</li>
 *     <li>自动过滤基岩版（Geyser / Floodgate）及离线玩家，配合 {@link #showOrFallback} 平滑降级；</li>
 *     <li>所有点击回调均经 {@link UniversalScheduler} 派发至玩家实体线程（Folia / Canvas 安全）；</li>
 *     <li>{@link #shutdown()} 统一回收全部通过本服务创建的 {@link DialogRegistry}。</li>
 * </ul>
 */
public final class DialogServiceImpl implements DialogService {

    private static final Object MISSING_METHOD = new Object();
    private static final Map<Class<?>, Object> SERVER_STOPPING_CACHE = new ConcurrentHashMap<Class<?>, Object>();
    @Nullable
    private static final MethodHandle VIEW_GET_TOP_INVENTORY = resolveViewGetTopInventory();

    private final Plugin plugin;
    private final Supplier<UniversalScheduler> schedulerSupplier;
    @Nullable
    private final Logger logger;
    private final Predicate<Player> bedrockDetector;
    private final boolean backendPreset;
    private volatile DialogBackend backend;
    private volatile boolean backendResolved;

    private final AtomicBoolean closed = new AtomicBoolean(false);
    private final Set<DialogRegistryImpl> registries =
            Collections.newSetFromMap(new ConcurrentHashMap<DialogRegistryImpl, Boolean>());
    private final Set<UUID> activeDialogPlayers =
            Collections.newSetFromMap(new ConcurrentHashMap<UUID, Boolean>());
    private final ConcurrentHashMap<UUID, PendingShow> pendingShows =
            new ConcurrentHashMap<UUID, PendingShow>();
    @Nullable
    private final AutoCloseable sharedQuitHook;

    public DialogServiceImpl(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.schedulerSupplier = Objects.requireNonNull(schedulerSupplier, "schedulerSupplier");
        this.logger = logger;
        this.bedrockDetector = new Predicate<Player>() {
            @Override
            public boolean test(Player player) {
                return !ClientProfileService.get().resolve(player).supportsNativeDialog();
            }
        };
        this.backendPreset = false;
        this.sharedQuitHook = registerQuitHook();
    }

    /** 仅供单元测试注入后端与基岩版探测器。 */
    DialogServiceImpl(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger,
            @Nullable DialogBackend backendOverride,
            @Nullable Predicate<Player> bedrockDetector
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.schedulerSupplier = Objects.requireNonNull(schedulerSupplier, "schedulerSupplier");
        this.logger = logger;
        this.backend = backendOverride;
        this.backendResolved = true;
        this.backendPreset = true;
        this.bedrockDetector = bedrockDetector != null ? bedrockDetector : new Predicate<Player>() {
            @Override
            public boolean test(Player player) {
                return !ClientProfileService.get().resolve(player).supportsNativeDialog();
            }
        };
        this.sharedQuitHook = registerQuitHook();
    }

    @Override
    public boolean isSupported() {
        if (closed.get()) {
            return false;
        }
        DialogBackend resolved = resolveBackend();
        return resolved != null && resolved.isAvailable();
    }

    @Override
    public boolean isSupportedFor(@NotNull Player player) {
        Objects.requireNonNull(player, "player");
        if (!isSupported()) {
            return false;
        }
        if (!isPlayerOnlineSafe(player)) {
            return false;
        }
        return !isBedrockSafe(player);
    }

    @Override
    public boolean show(@NotNull final Player player, @NotNull final DialogSpec spec) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(spec, "spec");
        if (!isSupportedFor(player) || isServerStopping(player)) {
            return false;
        }
        final DialogBackend resolved = resolveBackend();
        if (resolved == null) {
            return false;
        }
        final Executor callbackRunner = new Executor() {
            @Override
            public void execute(@NotNull final Runnable command) {
                if (command == null || closed.get() || isServerStopping(player)) {
                    return;
                }
                runOnPlayerThread(player, command);
            }
        };
        final UUID uuid = safeUniqueId(player);
        boolean hadPending = cancelPendingShow(uuid);
        boolean closingContainer = hasOpenContainerInventory(player);
        if (closingContainer) {
            try {
                player.closeInventory();
            } catch (Throwable ex) {
                logWarn("Failed to close container inventory before showing Dialog to "
                        + safePlayerName(player) + ": " + ex.getMessage());
            }
        }
        if (closingContainer || hadPending) {
            UniversalScheduler scheduler = getSchedulerOrNull();
            if (scheduler != null) {
                return scheduleDelayedShow(scheduler, resolved, player, uuid, spec, callbackRunner);
            }
        }
        return dispatchShowNow(resolved, player, uuid, spec, callbackRunner);
    }

    @Override
    public boolean showOrFallback(@NotNull Player player, @NotNull DialogSpec spec, @Nullable Runnable fallback) {
        if (show(player, spec)) {
            return true;
        }
        if (fallback != null) {
            fallback.run();
        }
        return false;
    }

    @Override
    public void close(@NotNull Player player) {
        Objects.requireNonNull(player, "player");
        UUID uuid = safeUniqueId(player);
        cancelPendingShow(uuid);
        if (uuid != null) {
            activeDialogPlayers.remove(uuid);
        }
        sendCloseNow(player);
    }

    @Override
    public void closeIfOpen(@NotNull Player player) {
        Objects.requireNonNull(player, "player");
        UUID uuid = safeUniqueId(player);
        cancelPendingShow(uuid);
        if (uuid != null && !activeDialogPlayers.remove(uuid)) {
            return;
        }
        sendCloseNow(player);
    }

    @Override
    @NotNull
    public DialogRegistry loadYaml(@NotNull Plugin ownerPlugin, @NotNull String resourcePath) {
        Objects.requireNonNull(ownerPlugin, "plugin");
        if (resourcePath == null || resourcePath.trim().isEmpty()) {
            throw new IllegalArgumentException("resourcePath must not be blank");
        }
        String normalized = resourcePath.trim();
        File file = new File(ownerPlugin.getDataFolder(), normalized);
        return loadYaml(ownerPlugin, file, normalized);
    }

    @Override
    @NotNull
    public DialogRegistry loadYaml(@NotNull Plugin ownerPlugin, @NotNull File file, @Nullable String defaultResourcePath) {
        Objects.requireNonNull(ownerPlugin, "plugin");
        Objects.requireNonNull(file, "file");
        DialogRegistryImpl registry = new DialogRegistryImpl(this, ownerPlugin, file, defaultResourcePath);
        registry.reload();
        if (!closed.get()) {
            registries.add(registry);
        }
        return registry;
    }

    @Override
    public void shutdown() {
        closed.set(true);
        if (sharedQuitHook != null) {
            try {
                sharedQuitHook.close();
            } catch (Throwable ignored) {
            }
        }
        List<PendingShow> pendingSnapshot = new ArrayList<PendingShow>(pendingShows.values());
        pendingShows.clear();
        for (PendingShow pending : pendingSnapshot) {
            pending.cancel();
        }
        activeDialogPlayers.clear();
        List<DialogRegistryImpl> snapshot = new ArrayList<DialogRegistryImpl>(registries);
        registries.clear();
        for (DialogRegistryImpl registry : snapshot) {
            try {
                registry.close();
            } catch (Throwable ignored) {
            }
        }
    }

    boolean isDialogActive(@NotNull Player player) {
        UUID uuid = safeUniqueId(player);
        return uuid != null && activeDialogPlayers.contains(uuid);
    }

    void untrackRegistry(@NotNull DialogRegistryImpl registry) {
        registries.remove(registry);
    }

    void runOnPlayerThread(@NotNull final Player player, @NotNull final Runnable task) {
        if (closed.get() || isServerStopping(player)) {
            return;
        }
        UniversalScheduler scheduler = getSchedulerOrNull();
        if (scheduler == null) {
            runSafely(task, "player callback");
            return;
        }
        try {
            scheduler.runTask(plugin, player, new Runnable() {
                @Override
                public void run() {
                    if (!closed.get() && !isServerStopping(player)) {
                        runSafely(task, "player callback");
                    }
                }
            });
        } catch (Throwable ex) {
            logWarn("Failed to dispatch Dialog task to player thread: " + ex.getMessage());
        }
    }

    void runOnGlobalThread(@NotNull final Runnable task) {
        if (closed.get() || isServerStopping(null)) {
            return;
        }
        UniversalScheduler scheduler = getSchedulerOrNull();
        if (scheduler == null) {
            runSafely(task, "global task");
            return;
        }
        try {
            scheduler.runTask(plugin, new Runnable() {
                @Override
                public void run() {
                    if (!closed.get() && !isServerStopping(null)) {
                        runSafely(task, "global task");
                    }
                }
            });
        } catch (Throwable ex) {
            logWarn("Failed to dispatch Dialog global task: " + ex.getMessage());
        }
    }

    @Nullable
    Server resolveServer(@Nullable Player player) {
        if (player != null) {
            try {
                Server s = player.getServer();
                if (s != null) {
                    return s;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            Server s = plugin.getServer();
            if (s != null) {
                return s;
            }
        } catch (Throwable ignored) {
        }
        try {
            return Bukkit.getServer();
        } catch (Throwable ignored) {
            return null;
        }
    }

    void logWarn(@NotNull String message) {
        if (logger != null) {
            logger.warn(message);
        }
    }

    @Nullable
    private DialogBackend resolveBackend() {
        if (backendResolved || backendPreset) {
            return backend;
        }
        synchronized (this) {
            if (!backendResolved) {
                backend = DialogBackendLoader.discover(logger);
                backendResolved = true;
            }
            return backend;
        }
    }

    @Nullable
    private UniversalScheduler getSchedulerOrNull() {
        try {
            return schedulerSupplier.get();
        } catch (Throwable ignored) {
            return null;
        }
    }

    private boolean isBedrockSafe(@NotNull Player player) {
        try {
            return bedrockDetector.test(player);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isPlayerOnlineSafe(@NotNull Player player) {
        try {
            return player.isOnline();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isServerStopping(@Nullable Player player) {
        Server server = resolveServer(player);
        if (server == null) {
            return false;
        }
        Method method = resolveStoppingMethod(server.getClass());
        if (method == null) {
            return false;
        }
        try {
            return Boolean.TRUE.equals(method.invoke(server));
        } catch (Throwable ignored) {
            return false;
        }
    }

    private void runSafely(@NotNull Runnable task, @NotNull String label) {
        try {
            task.run();
        } catch (Throwable ex) {
            logWarn("Unhandled exception in Dialog " + label + ": " + ex.getMessage());
        }
    }

    @Nullable
    private static Method resolveStoppingMethod(@NotNull Class<?> serverClass) {
        Object cached = SERVER_STOPPING_CACHE.get(serverClass);
        if (cached != null) {
            return cached == MISSING_METHOD ? null : (Method) cached;
        }
        try {
            Method m = serverClass.getMethod("isStopping");
            SERVER_STOPPING_CACHE.put(serverClass, m);
            return m;
        } catch (NoSuchMethodException ignored) {
            SERVER_STOPPING_CACHE.put(serverClass, MISSING_METHOD);
            return null;
        }
    }

    private static String safePlayerName(@NotNull Player player) {
        try {
            String name = player.getName();
            return name != null ? name : String.valueOf(player.getUniqueId());
        } catch (Throwable ignored) {
            return "<unknown>";
        }
    }

    @Nullable
    private static UUID safeUniqueId(@NotNull Player player) {
        try {
            return player.getUniqueId();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private AutoCloseable registerQuitHook() {
        return SharedEventBridge.registerQuitHook(new Consumer<Player>() {
            @Override
            public void accept(Player player) {
                onPlayerQuit(player);
            }
        });
    }

    private void onPlayerQuit(@Nullable Player player) {
        if (player == null) {
            return;
        }
        UUID uuid = safeUniqueId(player);
        cancelPendingShow(uuid);
        if (uuid != null) {
            activeDialogPlayers.remove(uuid);
        }
    }

    private boolean dispatchShowNow(
            @NotNull DialogBackend resolved,
            @NotNull Player player,
            @Nullable UUID uuid,
            @NotNull DialogSpec spec,
            @NotNull Executor callbackRunner
    ) {
        try {
            resolved.show(player, spec, DialogTextNormalizer.INSTANCE, callbackRunner);
            if (uuid != null && !closed.get()) {
                activeDialogPlayers.add(uuid);
            }
            return true;
        } catch (Throwable ex) {
            logWarn("Failed to show native Dialog to " + safePlayerName(player) + ": " + ex.getMessage());
            return false;
        }
    }

    private boolean scheduleDelayedShow(
            @NotNull UniversalScheduler scheduler,
            @NotNull final DialogBackend resolved,
            @NotNull final Player player,
            @Nullable final UUID uuid,
            @NotNull final DialogSpec spec,
            @NotNull final Executor callbackRunner
    ) {
        final PendingShow pending = new PendingShow();
        if (uuid != null) {
            PendingShow previous = pendingShows.put(uuid, pending);
            if (previous != null) {
                previous.cancel();
            }
        }
        try {
            UniversalTask task = scheduler.runLater(plugin, player, new Runnable() {
                @Override
                public void run() {
                    if (uuid != null) {
                        pendingShows.remove(uuid, pending);
                    }
                    if (pending.cancelled.get() || closed.get()
                            || !isPlayerOnlineSafe(player) || isServerStopping(player)) {
                        return;
                    }
                    dispatchShowNow(resolved, player, uuid, spec, callbackRunner);
                }
            }, 1L);
            pending.task = task;
            if (pending.cancelled.get()) {
                pending.cancel();
            }
            return true;
        } catch (Throwable ex) {
            if (uuid != null) {
                pendingShows.remove(uuid, pending);
            }
            logWarn("Failed to schedule delayed Dialog show for " + safePlayerName(player) + ": " + ex.getMessage());
            return false;
        }
    }

    private boolean cancelPendingShow(@Nullable UUID uuid) {
        if (uuid == null) {
            return false;
        }
        PendingShow pending = pendingShows.remove(uuid);
        if (pending != null) {
            pending.cancel();
            return true;
        }
        return false;
    }

    private void sendCloseNow(@NotNull Player player) {
        if (!isSupported() || !isPlayerOnlineSafe(player) || isServerStopping(player)) {
            return;
        }
        DialogBackend resolved = resolveBackend();
        if (resolved == null) {
            return;
        }
        try {
            resolved.close(player);
        } catch (Throwable ex) {
            logWarn("Failed to close native Dialog for " + safePlayerName(player) + ": " + ex.getMessage());
        }
    }

    private boolean hasOpenContainerInventory(@NotNull Player player) {
        try {
            InventoryView view = player.getOpenInventory();
            if (view == null) {
                return false;
            }
            Inventory top = topInventoryOf(view);
            if (top == null) {
                return false;
            }
            InventoryType type = top.getType();
            return type != null
                    && type != InventoryType.CRAFTING
                    && type != InventoryType.CREATIVE;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Nullable
    private static Inventory topInventoryOf(@NotNull InventoryView view) {
        if (VIEW_GET_TOP_INVENTORY != null) {
            try {
                return (Inventory) VIEW_GET_TOP_INVENTORY.invokeExact((Object) view);
            } catch (Throwable ignored) {
                return null;
            }
        }
        try {
            return view.getTopInventory();
        } catch (Throwable ignored) {
            return null;
        }
    }

    @Nullable
    private static MethodHandle resolveViewGetTopInventory() {
        try {
            Method method = InventoryView.class.getMethod("getTopInventory");
            return MethodHandles.publicLookup()
                    .unreflect(method)
                    .asType(MethodType.methodType(Inventory.class, Object.class));
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static final class PendingShow {
        final AtomicBoolean cancelled = new AtomicBoolean(false);
        volatile UniversalTask task;

        void cancel() {
            cancelled.set(true);
            UniversalTask t = task;
            if (t != null) {
                try {
                    t.cancel();
                } catch (Throwable ignored) {
                }
            }
        }
    }
}
