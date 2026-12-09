package cn.yvmou.ylib.dialog;

import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.dialog.spi.DialogBackend;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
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
    public boolean show(@NotNull final Player player, @NotNull DialogSpec spec) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(spec, "spec");
        if (!isSupportedFor(player) || isServerStopping(player)) {
            return false;
        }
        DialogBackend resolved = resolveBackend();
        if (resolved == null) {
            return false;
        }
        Executor callbackRunner = new Executor() {
            @Override
            public void execute(@NotNull final Runnable command) {
                if (command == null || closed.get() || isServerStopping(player)) {
                    return;
                }
                runOnPlayerThread(player, command);
            }
        };
        try {
            resolved.show(player, spec, DialogTextNormalizer.INSTANCE, callbackRunner);
            return true;
        } catch (Throwable ex) {
            logWarn("Failed to show native Dialog to " + safePlayerName(player) + ": " + ex.getMessage());
            return false;
        }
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
        List<DialogRegistryImpl> snapshot = new ArrayList<DialogRegistryImpl>(registries);
        registries.clear();
        for (DialogRegistryImpl registry : snapshot) {
            try {
                registry.close();
            } catch (Throwable ignored) {
            }
        }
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
}
