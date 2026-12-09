package cn.yvmou.ylib.bedrock;

import cn.yvmou.ylib.client.ClientPlatform;
import cn.yvmou.ylib.client.ClientProfile;
import cn.yvmou.ylib.client.ClientProfileService;
import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 全服共享的基岩版玩家识别入口（由共享运行时 {@code YLib.jar} 统一持有，零编译期强依赖 Floodgate / Geyser）。
 * <p>
 * 任意前置/认证插件调用一次 {@link #registerDetector} 或向 {@link ClientProfileService} 写入权威画像，
 * 全服所有 YLib 业务插件立即读取到同一判定结果。
 * </p>
 * <ol>
 *   <li>优先读取 {@link ClientProfileService} 中的权威端类型画像（代理透传 / 认证插件注入）；</li>
 *   <li>依次执行已注册的命名自定义判定器（{@link #registerDetector(String, Predicate)}）与默认覆写判定器；</li>
 *   <li>反射调用 {@code FloodgateApi.getInstance().isFloodgatePlayer(UUID)}；</li>
 *   <li>反射调用 {@code GeyserApi.api().isBedrockPlayer(UUID)}；</li>
 *   <li>兜底检查 Paper {@code Player#getClientBrandName()} 是否为 {@code "Geyser"}。</li>
 * </ol>
 */
public final class BedrockClients {

    public static final String DEFAULT_DETECTOR_ID = "default";

    private static final Object DETECTOR_LOCK = new Object();
    private static volatile Predicate<Player> defaultOverrideDetector;
    private static final Map<String, Predicate<Player>> NAMED_DETECTORS =
            new LinkedHashMap<String, Predicate<Player>>();

    private static volatile Method floodgateGetInstance;
    private static volatile Method floodgateIsPlayer;
    private static volatile boolean floodgateResolved;

    private static volatile Method geyserApiMethod;
    private static volatile Method geyserIsBedrockPlayer;
    private static volatile boolean geyserResolved;

    private static volatile Method clientBrandMethod;
    private static volatile boolean clientBrandChecked;

    private BedrockClients() {
    }

    /**
     * 注册或清除默认覆写基岩判定器（传 {@code null} 恢复默认探测链）。
     */
    public static void registerDetector(@Nullable Predicate<Player> detector) {
        synchronized (DETECTOR_LOCK) {
            defaultOverrideDetector = detector;
        }
    }

    /**
     * 注册命名共享基岩判定器（例如 {@code "netease-proxy"}），对全服所有 YLib 插件立即生效。
     */
    public static void registerDetector(@NotNull String id, @NotNull Predicate<Player> detector) {
        Objects.requireNonNull(id, "id");
        Objects.requireNonNull(detector, "detector");
        String norm = id.trim();
        if (norm.isEmpty()) {
            throw new IllegalArgumentException("Detector id must not be blank");
        }
        synchronized (DETECTOR_LOCK) {
            if (DEFAULT_DETECTOR_ID.equals(norm)) {
                defaultOverrideDetector = detector;
            } else {
                NAMED_DETECTORS.put(norm, detector);
            }
        }
    }

    /**
     * 注销指定名称的自定义基岩判定器。
     */
    public static boolean unregisterDetector(@NotNull String id) {
        if (id == null || id.trim().isEmpty()) {
            return false;
        }
        String norm = id.trim();
        synchronized (DETECTOR_LOCK) {
            if (DEFAULT_DETECTOR_ID.equals(norm)) {
                boolean existed = defaultOverrideDetector != null;
                defaultOverrideDetector = null;
                return existed;
            }
            return NAMED_DETECTORS.remove(norm) != null;
        }
    }

    /**
     * 清空全部自定义基岩判定器（停服或测试收尾用）。
     */
    public static void clearDetectors() {
        synchronized (DETECTOR_LOCK) {
            defaultOverrideDetector = null;
            NAMED_DETECTORS.clear();
        }
    }

    /**
     * 获取当前已注册的自定义基岩判定器 ID 列表只读快照（供 {@code /ylib status} 展示）。
     */
    @NotNull
    public static List<String> getRegisteredDetectorIds() {
        List<String> ids = new ArrayList<String>();
        synchronized (DETECTOR_LOCK) {
            if (defaultOverrideDetector != null) {
                ids.add(DEFAULT_DETECTOR_ID);
            }
            ids.addAll(NAMED_DETECTORS.keySet());
        }
        return Collections.unmodifiableList(ids);
    }

    /**
     * 判断在线玩家是否为基岩版客户端。
     */
    public static boolean isBedrock(@Nullable Player player) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        if (uuid != null) {
            ClientProfile auth = ClientProfileService.get().getAuthoritativeProfile(uuid);
            if (auth != null && auth.platform() != ClientPlatform.UNKNOWN) {
                return auth.isBedrock();
            }
        }
        String matchedNamed = matchNamedDetector(player);
        if (matchedNamed != null) {
            return true;
        }
        Predicate<Player> override = defaultOverrideDetector;
        if (override != null) {
            return safeTest(override, player);
        }
        if (isBedrockByUuidApi(uuid)) {
            return true;
        }
        String brand = readClientBrand(player);
        return brand != null && "geyser".equalsIgnoreCase(brand.trim());
    }

    /**
     * 仅凭 UUID 判断是否为基岩版玩家（优先读 {@link ClientProfileService} 权威画像，再尝试 Floodgate / Geyser API）。
     */
    public static boolean isBedrock(@Nullable UUID uuid) {
        if (uuid == null) {
            return false;
        }
        ClientProfile auth = ClientProfileService.get().getAuthoritativeProfile(uuid);
        if (auth != null && auth.platform() != ClientPlatform.UNKNOWN) {
            return auth.isBedrock();
        }
        return isBedrockByUuidApi(uuid);
    }

    /**
     * 供 {@link ClientProfileService} 复用统一探测链并获取命中来源标签。
     */
    @Nullable
    public static String detectBedrockSource(@NotNull Player player) {
        String matchedNamed = matchNamedDetector(player);
        if (matchedNamed != null) {
            return "detector:" + matchedNamed;
        }
        Predicate<Player> override = defaultOverrideDetector;
        if (override != null) {
            return safeTest(override, player) ? "detector:" + DEFAULT_DETECTOR_ID : null;
        }
        UUID uuid = player.getUniqueId();
        if (uuid != null) {
            if (checkFloodgate(uuid)) {
                return "floodgate";
            }
            if (checkGeyser(uuid)) {
                return "geyser";
            }
        }
        String brand = readClientBrand(player);
        if (brand != null && "geyser".equalsIgnoreCase(brand.trim())) {
            return "brand";
        }
        return null;
    }

    @Nullable
    public static String detectBedrockSourceByUuid(@NotNull UUID uuid) {
        if (checkFloodgate(uuid)) {
            return "floodgate";
        }
        if (checkGeyser(uuid)) {
            return "geyser";
        }
        return null;
    }

    @Nullable
    public static String readClientBrand(@NotNull Player player) {
        if (!clientBrandChecked) {
            try {
                clientBrandMethod = Player.class.getMethod("getClientBrandName");
            } catch (Throwable ignored) {
                clientBrandMethod = null;
            }
            clientBrandChecked = true;
        }
        Method method = clientBrandMethod;
        if (method == null) {
            return null;
        }
        try {
            Object value = method.invoke(player);
            return value instanceof String ? (String) value : null;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static boolean isBedrockByUuidApi(@Nullable UUID uuid) {
        if (uuid == null) {
            return false;
        }
        return checkFloodgate(uuid) || checkGeyser(uuid);
    }

    @Nullable
    private static String matchNamedDetector(@NotNull Player player) {
        List<Map.Entry<String, Predicate<Player>>> snapshot;
        synchronized (DETECTOR_LOCK) {
            if (NAMED_DETECTORS.isEmpty()) {
                return null;
            }
            snapshot = new ArrayList<Map.Entry<String, Predicate<Player>>>(NAMED_DETECTORS.entrySet());
        }
        for (Map.Entry<String, Predicate<Player>> entry : snapshot) {
            if (safeTest(entry.getValue(), player)) {
                return entry.getKey();
            }
        }
        return null;
    }

    private static boolean safeTest(@NotNull Predicate<Player> predicate, @NotNull Player player) {
        try {
            return predicate.test(player);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean checkFloodgate(UUID uuid) {
        if (!floodgateResolved) {
            if (!isPluginEnabledSafe("floodgate") && !isClassPresent("org.geysermc.floodgate.api.FloodgateApi")) {
                return false;
            }
            try {
                Class<?> apiClass = Class.forName("org.geysermc.floodgate.api.FloodgateApi");
                floodgateGetInstance = apiClass.getMethod("getInstance");
                floodgateIsPlayer = apiClass.getMethod("isFloodgatePlayer", UUID.class);
                floodgateResolved = true;
            } catch (Throwable ignored) {
                return false;
            }
        }
        try {
            Object instance = floodgateGetInstance.invoke(null);
            if (instance == null) {
                return false;
            }
            Object result = floodgateIsPlayer.invoke(instance, uuid);
            return Boolean.TRUE.equals(result);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean checkGeyser(UUID uuid) {
        if (!geyserResolved) {
            if (!isPluginEnabledSafe("Geyser-Spigot")
                    && !isPluginEnabledSafe("Geyser-Paper")
                    && !isClassPresent("org.geysermc.geyser.api.GeyserApi")) {
                return false;
            }
            try {
                Class<?> apiClass = Class.forName("org.geysermc.geyser.api.GeyserApi");
                geyserApiMethod = apiClass.getMethod("api");
                geyserIsBedrockPlayer = apiClass.getMethod("isBedrockPlayer", UUID.class);
                geyserResolved = true;
            } catch (Throwable ignored) {
                return false;
            }
        }
        try {
            Object instance = geyserApiMethod.invoke(null);
            if (instance == null) {
                return false;
            }
            Object result = geyserIsBedrockPlayer.invoke(instance, uuid);
            return Boolean.TRUE.equals(result);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isPluginEnabledSafe(String name) {
        try {
            return Bukkit.getServer() != null && Bukkit.getPluginManager().isPluginEnabled(name);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean isClassPresent(String className) {
        try {
            Class.forName(className, false, BedrockClients.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }
}
