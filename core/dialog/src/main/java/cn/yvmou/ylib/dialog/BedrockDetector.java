package cn.yvmou.ylib.dialog;

import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.UUID;

/**
 * 基岩版（Geyser / Floodgate）客户端探测器（零硬依赖，纯反射 + UUID 兜底）。
 * <p>
 * 基岩版客户端不支持 Java 版原生 Dialog 弹窗，检测命中后自动回退至调用方提供的备选界面。
 * </p>
 */
final class BedrockDetector {

    private BedrockDetector() {
    }

    static boolean isBedrock(@Nullable Player player) {
        if (player == null) {
            return false;
        }
        UUID uuid = player.getUniqueId();
        if (uuid == null) {
            return false;
        }
        if (isFloodgatePluginEnabled(player)) {
            try {
                Class<?> apiClass = Class.forName(
                        "org.geysermc.floodgate.api.FloodgateApi",
                        true,
                        BedrockDetector.class.getClassLoader()
                );
                Method getInstance = apiClass.getMethod("getInstance");
                Object api = getInstance.invoke(null);
                if (api != null) {
                    Method isFloodgate = apiClass.getMethod("isFloodgatePlayer", UUID.class);
                    Object result = isFloodgate.invoke(api, uuid);
                    if (result instanceof Boolean) {
                        return ((Boolean) result).booleanValue();
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        // Geyser / Floodgate 默认将基岩版玩家 UUID 高 64 位置 0
        return uuid.getMostSignificantBits() == 0L;
    }

    private static boolean isFloodgatePluginEnabled(Player player) {
        PluginManager pm = resolvePluginManager(player);
        if (pm == null) {
            return false;
        }
        try {
            return pm.isPluginEnabled("floodgate");
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Nullable
    private static PluginManager resolvePluginManager(Player player) {
        try {
            Server server = player.getServer();
            if (server != null) {
                return server.getPluginManager();
            }
        } catch (Throwable ignored) {
        }
        try {
            Server server = Bukkit.getServer();
            return server == null ? null : server.getPluginManager();
        } catch (Throwable ignored) {
            return null;
        }
    }
}
