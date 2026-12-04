package cn.yvmou.ylib;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.function.Predicate;

/**
 * 服务器类型枚举，用于自动检测和创建对应的YLib实现
 * 
 * @author yvmou
 * @since 1.0.0
 */
@SuppressWarnings({"SpellCheckingInspection", "unused"})
public enum ServerType {

    // Canvas 必须先于 FOLIA 探测：Canvas（Paper fork）同样含 RegionizedServer，
    // 若 FOLIA 先命中会把 Canvas 误判为 Folia
    CANVAS(
        "Canvas",
        "io.canvasmc.canvas.region.RegionThreadingTickManager"
    ),

    FOLIA(
        "Folia",
        "io.papermc.paper.threadedregions.RegionizedServer"
    ),

    // Paper 1.19+ / 26.x 使用 io.papermc.paper.configuration.*，保留旧 PaperConfig 以兼容 1.16–1.18
    PAPER(
        "Paper",
        "io.papermc.paper.configuration.GlobalConfiguration",
        "io.papermc.paper.configuration.Configuration",
        "com.destroystokyo.paper.PaperConfig"
    ),

    SPIGOT(
        "Spigot",
        "org.spigotmc.SpigotConfig"
    ),

    UNKNOWN(
        "Unknown"
    );
    
    private final String displayName;
    private final String[] detectionClasses;
    
    ServerType(@NotNull String displayName, @NotNull String... detectionClasses) {
        this.displayName = displayName;
        this.detectionClasses = detectionClasses;
    }

    public String getDisplayName() {
        return displayName;
    }

    @Nullable
    public String getDetectionClass() {
        return detectionClasses.length == 0 ? null : detectionClasses[0];
    }

    @NotNull
    public String[] getDetectionClasses() {
        return detectionClasses.clone();
    }

    @NotNull
    public static ServerType detectServerType() {
        return detectServerType(ServerType::isClassPresent);
    }

    @NotNull
    static ServerType detectServerType(@NotNull Predicate<String> classExists) {
        for (ServerType type : values()) {
            for (String className : type.detectionClasses) {
                if (classExists.test(className)) {
                    return type;
                }
            }
        }
        return UNKNOWN;
    }

    private static boolean isClassPresent(@NotNull String className) {
        try {
            Class.forName(className, false, ServerType.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public String toString() {
        if (this == ServerType.UNKNOWN) {
            return "Unknown Server Type";
        }
        return displayName;
    }
}