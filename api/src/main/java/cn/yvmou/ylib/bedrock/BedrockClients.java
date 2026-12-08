package cn.yvmou.ylib.bedrock;

import org.bukkit.Bukkit;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.UUID;
import java.util.function.Predicate;

/**
 * 统一的基岩版玩家识别入口（零编译期强依赖 Floodgate / Geyser，兼容 Shadow 重定位）：
 * <ol>
 *   <li>优先走外部注册的自定义判定器（如未来网易代理透传的 {@code ClientProfile} 或单元测试替身）；</li>
 *   <li>反射调用 {@code FloodgateApi.getInstance().isFloodgatePlayer(UUID)}；</li>
 *   <li>反射调用 {@code GeyserApi.api().isBedrockPlayer(UUID)}；</li>
 *   <li>兜底检查 Paper {@code Player#getClientBrandName()} 是否为 {@code "Geyser"}。</li>
 * </ol>
 */
public final class BedrockClients {

    private static volatile Predicate<Player> customDetector;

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
     * 注册或清除自定义基岩判定器（例如代理透传端类型或单元测试桩）。传 {@code null} 恢复默认探测链。
     */
    public static void registerDetector(@Nullable Predicate<Player> detector) {
        customDetector = detector;
    }

    /**
     * 判断在线玩家是否为基岩版客户端。
     */
    public static boolean isBedrock(@Nullable Player player) {
        if (player == null) {
            return false;
        }
        Predicate<Player> detector = customDetector;
        if (detector != null) {
            return detector.test(player);
        }
        if (isBedrock(player.getUniqueId())) {
            return true;
        }
        String brand = readClientBrand(player);
        return brand != null && "geyser".equalsIgnoreCase(brand.trim());
    }

    /**
     * 仅凭 UUID 判断是否为基岩版玩家（依次尝试 Floodgate API 与 Geyser API）。
     */
    public static boolean isBedrock(@Nullable UUID uuid) {
        if (uuid == null) {
            return false;
        }
        if (checkFloodgate(uuid)) {
            return true;
        }
        return checkGeyser(uuid);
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

    @Nullable
    private static String readClientBrand(Player player) {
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
