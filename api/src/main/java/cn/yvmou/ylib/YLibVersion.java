package cn.yvmou.ylib;

import org.jetbrains.annotations.NotNull;

import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.nio.charset.StandardCharsets;
import java.util.Properties;

/**
 * 运行时 YLib 构建溯源信息（读取自 {@code META-INF/ylib-version.properties}）。
 */
public final class YLibVersion {

    public static final String RESOURCE_PATH = "META-INF/ylib-version.properties";

    private static volatile YLibVersion cached;

    private final String repository;
    private final String version;
    private final String branch;
    private final String commit;
    private final String commitShort;
    private final String buildTime;
    private final String patches;

    public YLibVersion(
            @NotNull String repository,
            @NotNull String version,
            @NotNull String branch,
            @NotNull String commit,
            @NotNull String commitShort,
            @NotNull String buildTime,
            @NotNull String patches
    ) {
        this.repository = repository;
        this.version = version;
        this.branch = branch;
        this.commit = commit;
        this.commitShort = commitShort;
        this.buildTime = buildTime;
        this.patches = patches;
    }

    /**
     * 读取当前已加载的 YLib 运行时版本与提交溯源信息（首次加载后缓存）。
     */
    @NotNull
    public static YLibVersion current() {
        YLibVersion local = cached;
        if (local == null) {
            local = load(YLibVersion.class.getClassLoader());
            cached = local;
        }
        return local;
    }

    /**
     * 从指定 {@link ClassLoader} 加载 {@code META-INF/ylib-version.properties}。
     */
    @NotNull
    public static YLibVersion load(@NotNull ClassLoader classLoader) {
        Properties props = new Properties();
        try (InputStream in = classLoader.getResourceAsStream(RESOURCE_PATH)) {
            if (in != null) {
                try (InputStreamReader reader = new InputStreamReader(in, StandardCharsets.UTF_8)) {
                    props.load(reader);
                }
            }
        } catch (IOException ignored) {
        }
        String commit = props.getProperty("ylib.commit", "unknown");
        String commitShort = props.getProperty("ylib.commit.short",
                (commit.length() >= 7 && !"unknown".equals(commit)) ? commit.substring(0, 7) : commit);
        return new YLibVersion(
                props.getProperty("ylib.repository", "https://github.com/yvmouX/YLib"),
                props.getProperty("ylib.version", "unknown"),
                props.getProperty("ylib.branch", "unknown"),
                commit,
                commitShort,
                props.getProperty("ylib.build.time", "unknown"),
                props.getProperty("ylib.patches", "none")
        );
    }

    @NotNull
    public String repository() {
        return repository;
    }

    @NotNull
    public String version() {
        return version;
    }

    @NotNull
    public String branch() {
        return branch;
    }

    @NotNull
    public String commit() {
        return commit;
    }

    @NotNull
    public String commitShort() {
        return commitShort;
    }

    @NotNull
    public String buildTime() {
        return buildTime;
    }

    @NotNull
    public String patches() {
        return patches;
    }

    @NotNull
    public String compactSummary() {
        return version + "@" + commitShort;
    }

    @Override
    public String toString() {
        return "YLibVersion{" + compactSummary() + ", branch=" + branch + ", buildTime=" + buildTime + "}";
    }
}
