package cn.yvmou.ylib;

import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

/**
 * 按插件隔离的身份与日志配置对象（由每个 {@link YLib} 上下文独立持有）。
 * <p>
 * 共享运行时架构下不再使用全局静态字段，避免多插件并发初始化相互覆盖名称、前缀与调试开关。
 * </p>
 */
public final class PluginInfo {

    private static final String DEFAULT_NAME = "YLib";

    private final String pluginName;
    private final String pluginPrefix;
    @Nullable
    private final String pluginVersion;
    private volatile String loggerPrefix;
    private volatile boolean loggerDebug = true;

    public PluginInfo(@NotNull String pluginName, @NotNull String pluginPrefix, @Nullable String pluginVersion) {
        this.pluginName = isBlank(pluginName) ? DEFAULT_NAME : pluginName;
        this.pluginPrefix = isBlank(pluginPrefix) ? ("[" + this.pluginName + "] ") : pluginPrefix;
        this.pluginVersion = pluginVersion;
        this.loggerPrefix = this.pluginName;
    }

    @NotNull
    public static PluginInfo fromPlugin(@NotNull Plugin plugin) {
        String name = null;
        String rawPrefix = null;
        String version = null;
        try {
            if (plugin.getDescription() != null) {
                name = plugin.getDescription().getName();
                rawPrefix = plugin.getDescription().getPrefix();
                version = plugin.getDescription().getVersion();
            }
        } catch (Throwable ignored) {
        }
        if (isBlank(name)) {
            name = plugin.getName();
        }
        if (isBlank(name)) {
            name = DEFAULT_NAME;
        }
        String displayPrefix = isBlank(rawPrefix) ? name : rawPrefix;
        return new PluginInfo(name, "§8[§b§l" + displayPrefix + "§8]§r ", version);
    }

    /** 构造独立的无插件身份对象（适用于单测或 YLib 内部基础设施日志）。 */
    @NotNull
    public static PluginInfo standalone(@NotNull String loggerPrefix) {
        String safe = isBlank(loggerPrefix) ? DEFAULT_NAME : loggerPrefix;
        return new PluginInfo(safe, "[" + safe + "] ", null);
    }

    @NotNull
    public String getPluginName() {
        return pluginName;
    }

    @NotNull
    public String getPluginPrefix() {
        return pluginPrefix;
    }

    @Nullable
    public String getPluginVersion() {
        return pluginVersion;
    }

    @NotNull
    public String getLoggerPrefix() {
        String current = loggerPrefix;
        return isBlank(current) ? pluginName : current;
    }

    public void setLoggerPrefix(@Nullable String prefix) {
        this.loggerPrefix = isBlank(prefix) ? pluginName : prefix;
    }

    public boolean isLoggerDebug() {
        return loggerDebug;
    }

    public void setLoggerDebug(boolean debug) {
        this.loggerDebug = debug;
    }

    private static boolean isBlank(@Nullable String value) {
        return value == null || value.trim().isEmpty();
    }
}
