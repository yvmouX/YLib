package cn.yvmou.ylib.utils;

import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;

import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 版本工具类 - 提供跨版本服务器版本检测与比较功能（支持 MC 1.16–1.21.x 及 26.x+）。
 *
 * @author yvmoux
 * @since 1.0.0
 */
public final class VersionUtils {

    private static final Pattern VERSION_NUMBER_PATTERN = Pattern.compile("(\\d+(?:\\.\\d+)*)");

    private VersionUtils() {
        // 工具类不允许实例化
    }

    /**
     * 获取服务器版本（等价于 {@link #getMinecraftVersion()}）。
     *
     * @return 服务器版本，如 "1.19.4" 或 "26.3"
     */
    @NotNull
    public static String getServerVersion() {
        return getMinecraftVersion();
    }

    /**
     * 检查当前服务端版本是否在 [minVersion, maxVersion] 闭区间内。
     *
     * @param minVersion 最小版本
     * @param maxVersion 最大版本
     * @return 如果版本兼容返回 true
     */
    public static boolean isVersionCompatible(@NotNull String minVersion, @NotNull String maxVersion) {
        String current = getServerVersion();
        return compareVersions(current, minVersion) >= 0 &&
               compareVersions(current, maxVersion) <= 0;
    }

    /**
     * 检查当前服务端版本是否大于等于指定版本。
     *
     * @param minVersion 最低版本，如 "1.19.4"、"1.21"、"26.1"
     * @return 当前版本 >= minVersion 时返回 true
     */
    public static boolean isAtLeast(@NotNull String minVersion) {
        return compareVersions(getServerVersion(), minVersion) >= 0;
    }

    /**
     * 检查当前服务端版本是否大于等于 {@code major.minor}。
     */
    public static boolean isAtLeast(int major, int minor) {
        return isAtLeast(major, minor, 0);
    }

    /**
     * 检查当前服务端版本是否大于等于 {@code major.minor.patch}。
     */
    public static boolean isAtLeast(int major, int minor, int patch) {
        return compareParts(toVersionParts(getServerVersion()), new int[]{major, minor, patch}) >= 0;
    }

    /**
     * 比较两个版本号（提取主版本数字段，自动忽略 {@code -R0.1-SNAPSHOT}、{@code .build.263} 等后缀与前缀文本）。
     *
     * @param version1 版本 1
     * @param version2 版本 2
     * @return 负数表示 version1 &lt; version2，0 表示相等，正数表示 version1 &gt; version2
     */
    public static int compareVersions(@NotNull String version1, @NotNull String version2) {
        return compareParts(toVersionParts(version1), toVersionParts(version2));
    }

    private static int compareParts(int[] v1Parts, int[] v2Parts) {
        int maxLength = Math.max(v1Parts.length, v2Parts.length);

        for (int i = 0; i < maxLength; i++) {
            int v1Part = i < v1Parts.length ? v1Parts[i] : 0;
            int v2Part = i < v2Parts.length ? v2Parts[i] : 0;

            if (v1Part != v2Part) {
                return Integer.compare(v1Part, v2Part);
            }
        }

        return 0;
    }

    /**
     * 从任意版本串中提取主版本数字段：
     * <ul>
     *   <li>{@code "1.19.4-R0.1-SNAPSHOT"} -&gt; {@code [1, 19, 4]}</li>
     *   <li>{@code "26.3.build.263-stable"} -&gt; {@code [26, 3]}</li>
     *   <li>{@code "git-Paper-318 (MC: 1.19.4)"} -&gt; {@code [1, 19, 4]}</li>
     * </ul>
     */
    private static int[] toVersionParts(@NotNull String version) {
        String extracted = extractVersionToken(version);
        if (extracted.isEmpty()) {
            return new int[0];
        }
        String[] segments = extracted.split("\\.");
        int[] result = new int[segments.length];
        for (int i = 0; i < segments.length; i++) {
            result[i] = Integer.parseInt(segments[i]);
        }
        return result;
    }

    @NotNull
    private static String extractVersionToken(@NotNull String raw) {
        String candidate = raw;
        int mcIndex = candidate.indexOf("MC:");
        if (mcIndex >= 0) {
            candidate = candidate.substring(mcIndex + 3);
        }
        Matcher matcher = VERSION_NUMBER_PATTERN.matcher(candidate);
        return matcher.find() ? matcher.group(1) : "";
    }

    /**
     * 获取 Minecraft 主版本号（如 "1.16.5"、"1.21.4"、"26.3"）。
     */
    @NotNull
    public static String getMinecraftVersion() {
        String raw = Bukkit.getBukkitVersion();
        String extracted = extractVersionToken(raw);
        return extracted.isEmpty() ? raw.split("-")[0] : extracted;
    }

    /**
     * 检查是否为 1.19+ 版本。
     */
    public static boolean is1_19Plus() {
        return isAtLeast(1, 19);
    }

    /**
     * 检查是否为 1.20+ 版本。
     */
    public static boolean is1_20Plus() {
        return isAtLeast(1, 20);
    }
}
