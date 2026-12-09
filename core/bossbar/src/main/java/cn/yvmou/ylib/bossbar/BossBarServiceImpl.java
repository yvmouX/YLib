package cn.yvmou.ylib.bossbar;

import cn.yvmou.ylib.bedrock.BedrockHudCodec;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.text.TextRenderer;
import cn.yvmou.ylib.utils.LegacyCodes;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.boss.BossBar;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.ref.WeakReference;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;
import java.util.function.Supplier;

/**
 * {@link BossBarService} 默认实现：
 * <ul>
 *   <li>Paper / Folia / Canvas：通过反射调用原生 Adventure {@code showBossBar}/{@code hideBossBar}，原地平滑更新零闪烁；</li>
 *   <li>纯 Spigot / 无 Adventure 环境：自动降级为 Bukkit {@link BossBar}；</li>
 *   <li>Folia / Canvas 区域多线程安全：按玩家实体线程调度，并在关服（{@code Server#isStopping()}）时跳过实体调用防 {@code RegionShutdownThread} NPE；</li>
 *   <li>监听 {@link PlayerQuitEvent} 自动回收离线玩家句柄，{@link #shutdown()} 释放监听器与全部 BossBar。</li>
 * </ul>
 */
public final class BossBarServiceImpl implements BossBarService {

    private static final boolean ADVENTURE_AVAILABLE = detectAdventure();
    private static final Object MISSING_METHOD = new Object();
    private static final Map<Class<?>, Object> SERVER_STOPPING_CACHE = new ConcurrentHashMap<Class<?>, Object>();
    private static final Map<Class<?>, Object> OWNED_ENTITY_CACHE = new ConcurrentHashMap<Class<?>, Object>();

    private final Plugin plugin;
    private final Supplier<UniversalScheduler> schedulerSupplier;
    @Nullable
    private final Logger logger;
    @Nullable
    private final BooleanSupplier stoppingOverride;

    private final ConcurrentHashMap<UUID, ConcurrentHashMap<String, BarEntry>> playerBars =
            new ConcurrentHashMap<UUID, ConcurrentHashMap<String, BarEntry>>();
    private final AtomicBoolean closed = new AtomicBoolean(false);
    @Nullable
    private final AutoCloseable sharedQuitHook;
    @Nullable
    private final Listener quitListener;

    public BossBarServiceImpl(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger
    ) {
        this(plugin, schedulerSupplier, logger, null);
    }

    BossBarServiceImpl(
            @NotNull Plugin plugin,
            @NotNull Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable Logger logger,
            @Nullable BooleanSupplier stoppingOverride
    ) {
        this.plugin = Objects.requireNonNull(plugin, "plugin");
        this.schedulerSupplier = Objects.requireNonNull(schedulerSupplier, "schedulerSupplier");
        this.logger = logger;
        this.stoppingOverride = stoppingOverride;
        AutoCloseable hook = SharedEventBridge.registerQuitHook(this::onPlayerQuit);
        if (hook != null) {
            this.sharedQuitHook = hook;
            this.quitListener = null;
        } else {
            this.sharedQuitHook = null;
            this.quitListener = registerQuitListener(plugin);
        }
    }

    @Override
    public void show(
            @NotNull final Player player,
            @NotNull String key,
            @NotNull final String title,
            float progress,
            @NotNull final BossBarColor color,
            @NotNull final BossBarOverlay overlay
    ) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(color, "color");
        Objects.requireNonNull(overlay, "overlay");
        final String normKey = normalizeKey(key);
        if (closed.get() || isServerStopping()) {
            return;
        }
        final float clamped = clampProgress(progress);
        UUID uuid = player.getUniqueId();
        ConcurrentHashMap<String, BarEntry> bars = playerBars.computeIfAbsent(
                uuid, k -> new ConcurrentHashMap<String, BarEntry>());
        final BarEntry entry = bars.compute(normKey, (k, existing) -> {
            if (existing != null && existing.active) {
                existing.playerRef = new WeakReference<Player>(player);
                existing.color = color;
                existing.overlay = overlay;
                return existing;
            }
            return new BarEntry(player, color, overlay);
        });
        runOnPlayerThread(player, new Runnable() {
            @Override
            public void run() {
                applyShow(player, entry, title, clamped, color, overlay);
            }
        });
    }

    @Override
    public boolean update(
            @NotNull final Player player,
            @NotNull String key,
            @NotNull final String title,
            float progress,
            @NotNull final BossBarColor color,
            @NotNull final BossBarOverlay overlay
    ) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(title, "title");
        Objects.requireNonNull(color, "color");
        Objects.requireNonNull(overlay, "overlay");
        final String normKey = normalizeKey(key);
        if (closed.get() || isServerStopping()) {
            return false;
        }
        ConcurrentHashMap<String, BarEntry> bars = playerBars.get(player.getUniqueId());
        if (bars == null) {
            return false;
        }
        final BarEntry entry = bars.get(normKey);
        if (entry == null || !entry.active) {
            return false;
        }
        final float clamped = clampProgress(progress);
        synchronized (entry) {
            if (!entry.active) {
                return false;
            }
            entry.playerRef = new WeakReference<Player>(player);
            entry.color = color;
            entry.overlay = overlay;
        }
        runOnPlayerThread(player, new Runnable() {
            @Override
            public void run() {
                applyShow(player, entry, title, clamped, color, overlay);
            }
        });
        return true;
    }

    @Override
    public boolean update(
            @NotNull final Player player,
            @NotNull String key,
            @NotNull final String title,
            float progress
    ) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(title, "title");
        final String normKey = normalizeKey(key);
        if (closed.get() || isServerStopping()) {
            return false;
        }
        ConcurrentHashMap<String, BarEntry> bars = playerBars.get(player.getUniqueId());
        if (bars == null) {
            return false;
        }
        final BarEntry entry = bars.get(normKey);
        if (entry == null || !entry.active) {
            return false;
        }
        final float clamped = clampProgress(progress);
        final BossBarColor currentColor;
        final BossBarOverlay currentOverlay;
        synchronized (entry) {
            if (!entry.active) {
                return false;
            }
            entry.playerRef = new WeakReference<Player>(player);
            currentColor = entry.color;
            currentOverlay = entry.overlay;
        }
        runOnPlayerThread(player, new Runnable() {
            @Override
            public void run() {
                applyShow(player, entry, title, clamped, currentColor, currentOverlay);
            }
        });
        return true;
    }

    @Override
    public boolean isShowing(@NotNull Player player, @NotNull String key) {
        Objects.requireNonNull(player, "player");
        String normKey = normalizeKey(key);
        ConcurrentHashMap<String, BarEntry> bars = playerBars.get(player.getUniqueId());
        if (bars == null) {
            return false;
        }
        BarEntry entry = bars.get(normKey);
        return entry != null && entry.active;
    }

    @Override
    public void hide(@NotNull Player player, @NotNull String key) {
        Objects.requireNonNull(player, "player");
        String normKey = normalizeKey(key);
        UUID uuid = player.getUniqueId();
        ConcurrentHashMap<String, BarEntry> bars = playerBars.get(uuid);
        if (bars == null) {
            return;
        }
        BarEntry removed = bars.remove(normKey);
        if (bars.isEmpty()) {
            playerBars.remove(uuid, bars);
        }
        if (removed != null) {
            removed.active = false;
            scheduleHide(player, removed);
        }
    }

    @Override
    public void hideAll(@NotNull Player player) {
        Objects.requireNonNull(player, "player");
        ConcurrentHashMap<String, BarEntry> removedMap = playerBars.remove(player.getUniqueId());
        if (removedMap == null || removedMap.isEmpty()) {
            return;
        }
        for (BarEntry entry : removedMap.values()) {
            entry.active = false;
            scheduleHide(player, entry);
        }
    }

    @Override
    public void hideKeyAll(@NotNull String key) {
        String normKey = normalizeKey(key);
        List<UUID> uuids = new ArrayList<UUID>(playerBars.keySet());
        for (UUID uuid : uuids) {
            ConcurrentHashMap<String, BarEntry> bars = playerBars.get(uuid);
            if (bars == null) {
                continue;
            }
            BarEntry removed = bars.remove(normKey);
            if (bars.isEmpty()) {
                playerBars.remove(uuid, bars);
            }
            if (removed != null) {
                removed.active = false;
                if (!isServerStopping()) {
                    Player player = resolvePlayer(uuid, removed);
                    if (player != null) {
                        scheduleHide(player, removed);
                    }
                }
            }
        }
    }

    @Override
    public void clearAll() {
        List<Map.Entry<UUID, ConcurrentHashMap<String, BarEntry>>> snapshot =
                new ArrayList<Map.Entry<UUID, ConcurrentHashMap<String, BarEntry>>>(playerBars.entrySet());
        playerBars.clear();
        boolean stopping = isServerStopping();
        for (Map.Entry<UUID, ConcurrentHashMap<String, BarEntry>> pair : snapshot) {
            UUID uuid = pair.getKey();
            for (BarEntry entry : pair.getValue().values()) {
                entry.active = false;
                if (stopping) {
                    continue;
                }
                Player player = resolvePlayer(uuid, entry);
                if (player != null) {
                    scheduleHide(player, entry);
                }
            }
        }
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
        if (quitListener != null) {
            try {
                HandlerList.unregisterAll(quitListener);
            } catch (Throwable ignored) {
            }
        }
        clearAll();
    }

    /** 供单元测试查询内部缓存玩家数。 */
    int trackedPlayerCount() {
        return playerBars.size();
    }

    /** 供 Quit 监听器与单测调用。 */
    void onPlayerQuit(@NotNull Player player) {
        ConcurrentHashMap<String, BarEntry> removedMap = playerBars.remove(player.getUniqueId());
        if (removedMap == null || removedMap.isEmpty()) {
            return;
        }
        boolean stopping = isServerStopping();
        for (BarEntry entry : removedMap.values()) {
            entry.active = false;
            if (!stopping) {
                applyHideQuietly(player, entry);
            }
        }
    }

    private void applyShow(
            @NotNull Player player,
            @NotNull BarEntry entry,
            @NotNull String title,
            float progress,
            @NotNull BossBarColor color,
            @NotNull BossBarOverlay overlay
    ) {
        if (closed.get() || isServerStopping()) {
            return;
        }
        synchronized (entry) {
            if (!entry.active) {
                return;
            }
            if (!isPlayerOnlineSafe(player)) {
                return;
            }
            if (ADVENTURE_AVAILABLE && AdventureSupport.supports(player)) {
                if (entry.adventureBar == null) {
                    Object created = AdventureSupport.createAndShow(player, title, progress, color, overlay);
                    if (created != null) {
                        entry.adventureBar = created;
                        return;
                    }
                } else {
                    AdventureSupport.update(entry.adventureBar, title, progress, color, overlay);
                    return;
                }
            }
            // 纯 Spigot / 无 Adventure 扩展方法时降级为 Bukkit BossBar
            String legacyTitle = renderLegacyTitle(title);
            BarColor bukkitColor = toBukkitColor(color);
            BarStyle bukkitStyle = toBukkitStyle(overlay);
            if (entry.bukkitBar == null) {
                Server server = resolveServer();
                if (server == null) {
                    return;
                }
                BossBar bar = server.createBossBar(legacyTitle, bukkitColor, bukkitStyle);
                if (bar == null) {
                    return;
                }
                bar.setProgress(progress);
                bar.addPlayer(player);
                bar.setVisible(true);
                entry.bukkitBar = bar;
            } else {
                entry.bukkitBar.setTitle(legacyTitle);
                entry.bukkitBar.setProgress(progress);
                entry.bukkitBar.setColor(bukkitColor);
                entry.bukkitBar.setStyle(bukkitStyle);
            }
        }
    }

    private void scheduleHide(@NotNull final Player player, @NotNull final BarEntry entry) {
        if (isServerStopping()) {
            return;
        }
        if (!isPluginEnabledSafe()) {
            UniversalScheduler scheduler = getSchedulerOrNull();
            if (scheduler == null || !scheduler.isFolia() || isOwnedByCurrentRegionSafe(player)) {
                applyHideQuietly(player, entry);
            }
            return;
        }
        runOnPlayerThread(player, new Runnable() {
            @Override
            public void run() {
                applyHideQuietly(player, entry);
            }
        });
    }

    private void applyHideQuietly(@NotNull Player player, @NotNull BarEntry entry) {
        if (isServerStopping()) {
            return;
        }
        synchronized (entry) {
            Object advBar = entry.adventureBar;
            entry.adventureBar = null;
            if (advBar != null && ADVENTURE_AVAILABLE) {
                try {
                    AdventureSupport.hide(player, advBar);
                } catch (Throwable ex) {
                    logWarn("Failed to hide Adventure BossBar: " + ex.getMessage());
                }
            }
            BossBar bukkitBar = entry.bukkitBar;
            entry.bukkitBar = null;
            if (bukkitBar != null) {
                try {
                    bukkitBar.removePlayer(player);
                    bukkitBar.removeAll();
                } catch (Throwable ex) {
                    logWarn("Failed to hide Bukkit BossBar: " + ex.getMessage());
                }
            }
        }
    }

    private void runOnPlayerThread(@NotNull Player player, @NotNull Runnable action) {
        if (isServerStopping()) {
            return;
        }
        UniversalScheduler scheduler = getSchedulerOrNull();
        if (scheduler == null) {
            action.run();
            return;
        }
        if (scheduler.isFolia()) {
            if (isOwnedByCurrentRegionSafe(player)) {
                action.run();
                return;
            }
        } else {
            Server server = resolveServer();
            if (server != null && server.isPrimaryThread()) {
                action.run();
                return;
            }
        }
        if (!isPluginEnabledSafe()) {
            return;
        }
        scheduler.runTask(plugin, player, action);
    }

    private boolean isServerStopping() {
        if (stoppingOverride != null) {
            return stoppingOverride.getAsBoolean();
        }
        Server server = resolveServer();
        if (server == null) {
            return false;
        }
        Method method = resolveMethod(SERVER_STOPPING_CACHE, server.getClass(), "isStopping");
        if (method == null) {
            return false;
        }
        try {
            Object res = method.invoke(server);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /**
     * 在确认非停服状态后，反射探测 Paper/Folia/Canvas 的 {@code Server#isOwnedByCurrentRegion(Entity)}。
     * 注意：调用前必须先经过 {@link #isServerStopping()} 守卫，规避 Folia/Canvas {@code RegionShutdownThread} 误判。
     */
    private boolean isOwnedByCurrentRegionSafe(@NotNull Entity entity) {
        if (isServerStopping()) {
            return false;
        }
        Server server = resolveServer();
        if (server == null) {
            return false;
        }
        Method method = resolveMethod(OWNED_ENTITY_CACHE, server.getClass(), "isOwnedByCurrentRegion", Entity.class);
        if (method == null) {
            return false;
        }
        try {
            Object res = method.invoke(server, entity);
            return Boolean.TRUE.equals(res);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private boolean isPluginEnabledSafe() {
        try {
            return plugin.isEnabled();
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

    @Nullable
    private Player resolvePlayer(@NotNull UUID uuid, @NotNull BarEntry entry) {
        Server server = resolveServer();
        if (server != null) {
            try {
                Player online = server.getPlayer(uuid);
                if (online != null) {
                    return online;
                }
            } catch (Throwable ignored) {
            }
        }
        return entry.playerRef.get();
    }

    @Nullable
    private Server resolveServer() {
        try {
            Server server = plugin.getServer();
            if (server != null) {
                return server;
            }
        } catch (Throwable ignored) {
        }
        try {
            return Bukkit.getServer();
        } catch (Throwable ignored) {
            return null;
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

    @Nullable
    private Listener registerQuitListener(@NotNull Plugin owner) {
        Server server = resolveServer();
        if (server == null) {
            return null;
        }
        PluginManager pm = server.getPluginManager();
        if (pm == null) {
            return null;
        }
        Listener listener = new Listener() {
            @EventHandler(priority = EventPriority.MONITOR)
            public void handleQuit(PlayerQuitEvent event) {
                if (event != null && event.getPlayer() != null) {
                    onPlayerQuit(event.getPlayer());
                }
            }
        };
        try {
            pm.registerEvents(listener, owner);
            return listener;
        } catch (Throwable ex) {
            logWarn("Failed to register BossBar PlayerQuitEvent listener: " + ex.getMessage());
            return null;
        }
    }

    private void logWarn(@NotNull String message) {
        if (logger != null) {
            logger.warn(message);
        }
    }

    @NotNull
    private static String normalizeKey(@NotNull String key) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("BossBar key must not be blank");
        }
        return key.trim();
    }

    static float clampProgress(float progress) {
        if (Float.isNaN(progress) || progress <= 0.0f) {
            return 0.0f;
        }
        if (progress >= 1.0f) {
            return 1.0f;
        }
        return progress;
    }

    @NotNull
    private static String renderLegacyTitle(@NotNull String raw) {
        if (raw.isEmpty()) {
            return "";
        }
        if (ADVENTURE_AVAILABLE) {
            try {
                return TextRenderer.render(raw);
            } catch (NoClassDefFoundError ignored) {
            }
        }
        String rendered = LegacyCodes.toSection(raw);
        return rendered == null ? "" : rendered;
    }

    @NotNull
    private static BarColor toBukkitColor(@NotNull BossBarColor color) {
        switch (color) {
            case PINK:
                return BarColor.PINK;
            case BLUE:
                return BarColor.BLUE;
            case RED:
                return BarColor.RED;
            case GREEN:
                return BarColor.GREEN;
            case YELLOW:
                return BarColor.YELLOW;
            case PURPLE:
                return BarColor.PURPLE;
            case WHITE:
            default:
                return BarColor.WHITE;
        }
    }

    @NotNull
    private static BarStyle toBukkitStyle(@NotNull BossBarOverlay overlay) {
        switch (overlay) {
            case NOTCHED_6:
                return BarStyle.SEGMENTED_6;
            case NOTCHED_10:
                return BarStyle.SEGMENTED_10;
            case NOTCHED_12:
                return BarStyle.SEGMENTED_12;
            case NOTCHED_20:
                return BarStyle.SEGMENTED_20;
            case PROGRESS:
            default:
                return BarStyle.SOLID;
        }
    }

    @Nullable
    private static Method resolveMethod(
            @NotNull Map<Class<?>, Object> cache,
            @NotNull Class<?> targetClass,
            @NotNull String name,
            @NotNull Class<?>... paramTypes
    ) {
        Object cached = cache.get(targetClass);
        if (cached != null) {
            return cached == MISSING_METHOD ? null : (Method) cached;
        }
        try {
            Method method = targetClass.getMethod(name, paramTypes);
            cache.put(targetClass, method);
            return method;
        } catch (NoSuchMethodException ignored) {
            cache.put(targetClass, MISSING_METHOD);
            return null;
        }
    }

    private static boolean detectAdventure() {
        try {
            Class.forName("net.kyori.adventure.bossbar.BossBar");
            Class.forName("net.kyori.adventure.text.Component");
            Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class BarEntry {
        volatile WeakReference<Player> playerRef;
        volatile boolean active = true;
        BossBarColor color;
        BossBarOverlay overlay;
        @Nullable
        Object adventureBar;
        @Nullable
        BossBar bukkitBar;

        BarEntry(@NotNull Player player, @NotNull BossBarColor color, @NotNull BossBarOverlay overlay) {
            this.playerRef = new WeakReference<Player>(player);
            this.color = color;
            this.overlay = overlay;
        }
    }

    /**
     * 隔离所有 {@code net.kyori.adventure.*} 类引用，确保纯 Spigot 运行环境零 {@link NoClassDefFoundError}。
     */
    private static final class AdventureSupport {
        private static final Map<Class<?>, Object> SHOW_CACHE = new ConcurrentHashMap<Class<?>, Object>();
        private static final Map<Class<?>, Object> HIDE_CACHE = new ConcurrentHashMap<Class<?>, Object>();

        static boolean supports(@NotNull Player player) {
            return resolveMethod(SHOW_CACHE, player.getClass(), "showBossBar", net.kyori.adventure.bossbar.BossBar.class) != null
                    && resolveMethod(HIDE_CACHE, player.getClass(), "hideBossBar", net.kyori.adventure.bossbar.BossBar.class) != null;
        }

        @Nullable
        static Object createAndShow(
                @NotNull Player player,
                @NotNull String title,
                float progress,
                @NotNull BossBarColor color,
                @NotNull BossBarOverlay overlay
        ) {
            Method showMethod = resolveMethod(SHOW_CACHE, player.getClass(), "showBossBar", net.kyori.adventure.bossbar.BossBar.class);
            if (showMethod == null) {
                return null;
            }
            net.kyori.adventure.text.Component comp = parseTitle(title);
            net.kyori.adventure.bossbar.BossBar bar = net.kyori.adventure.bossbar.BossBar.bossBar(
                    comp, progress, toAdventureColor(color), toAdventureOverlay(overlay));
            try {
                showMethod.invoke(player, bar);
                return bar;
            } catch (Throwable ignored) {
                return null;
            }
        }

        static void update(
                @NotNull Object rawBar,
                @NotNull String title,
                float progress,
                @NotNull BossBarColor color,
                @NotNull BossBarOverlay overlay
        ) {
            net.kyori.adventure.bossbar.BossBar bar = (net.kyori.adventure.bossbar.BossBar) rawBar;
            bar.name(parseTitle(title));
            bar.progress(progress);
            bar.color(toAdventureColor(color));
            bar.overlay(toAdventureOverlay(overlay));
        }

        @NotNull
        private static net.kyori.adventure.text.Component parseTitle(@NotNull String title) {
            if (title.startsWith(BedrockHudCodec.PREFIX)) {
                // 基岩 JSON UI 隐藏数据帧：独立字体 pthud:raw 防 CraftEngine GeyserGlyphSerializer 改写字符，
                // 附加空 KeybindComponent 使 GeyserBossBars 放弃 ce:c/ 定位编码，确保原样 §rPTHUD:... 透传。
                return net.kyori.adventure.text.Component.text(title)
                        .font(net.kyori.adventure.key.Key.key("pthud", "raw"))
                        .append(net.kyori.adventure.text.Component.keybind(""));
            }
            return TextRenderer.parse(title);
        }

        static void hide(@NotNull Player player, @NotNull Object rawBar) throws Exception {
            Method hideMethod = resolveMethod(HIDE_CACHE, player.getClass(), "hideBossBar", net.kyori.adventure.bossbar.BossBar.class);
            if (hideMethod != null) {
                hideMethod.invoke(player, rawBar);
            }
        }

        @NotNull
        private static net.kyori.adventure.bossbar.BossBar.Color toAdventureColor(@NotNull BossBarColor color) {
            switch (color) {
                case PINK:
                    return net.kyori.adventure.bossbar.BossBar.Color.PINK;
                case BLUE:
                    return net.kyori.adventure.bossbar.BossBar.Color.BLUE;
                case RED:
                    return net.kyori.adventure.bossbar.BossBar.Color.RED;
                case GREEN:
                    return net.kyori.adventure.bossbar.BossBar.Color.GREEN;
                case YELLOW:
                    return net.kyori.adventure.bossbar.BossBar.Color.YELLOW;
                case PURPLE:
                    return net.kyori.adventure.bossbar.BossBar.Color.PURPLE;
                case WHITE:
                default:
                    return net.kyori.adventure.bossbar.BossBar.Color.WHITE;
            }
        }

        @NotNull
        private static net.kyori.adventure.bossbar.BossBar.Overlay toAdventureOverlay(@NotNull BossBarOverlay overlay) {
            switch (overlay) {
                case NOTCHED_6:
                    return net.kyori.adventure.bossbar.BossBar.Overlay.NOTCHED_6;
                case NOTCHED_10:
                    return net.kyori.adventure.bossbar.BossBar.Overlay.NOTCHED_10;
                case NOTCHED_12:
                    return net.kyori.adventure.bossbar.BossBar.Overlay.NOTCHED_12;
                case NOTCHED_20:
                    return net.kyori.adventure.bossbar.BossBar.Overlay.NOTCHED_20;
                case PROGRESS:
                default:
                    return net.kyori.adventure.bossbar.BossBar.Overlay.PROGRESS;
            }
        }
    }
}
