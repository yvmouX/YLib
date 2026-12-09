package cn.yvmou.ylib.logger;

import cn.yvmou.ylib.PluginInfo;
import cn.yvmou.ylib.utils.LegacyCodes;
import org.bukkit.Bukkit;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.logging.Level;

/**
 * 按插件隔离的控制台日志实现（每个插件上下文持有独立 {@link PluginInfo}，前缀与 debug 开关互不干扰）。
 */
public class LoggerImpl implements Logger {

    private final PluginInfo pluginInfo;

    public LoggerImpl(@NotNull PluginInfo pluginInfo) {
        this.pluginInfo = Objects.requireNonNull(pluginInfo, "pluginInfo must not be null");
    }

    public LoggerImpl(@NotNull String loggerPrefix) {
        this(PluginInfo.standalone(loggerPrefix));
    }

    @Override
    public boolean isDebug() {
        return pluginInfo.isLoggerDebug();
    }

    @Override
    public void setDebug(boolean debug) {
        pluginInfo.setLoggerDebug(debug);
    }

    @Override
    public void debug(@NotNull String format, @NotNull Object... args) {
        if (!pluginInfo.isLoggerDebug()) {
            return;
        }
        write(Level.INFO, "DEBUG", format, args);
    }

    @Override
    public void info(@NotNull String format, @NotNull Object... args) {
        write(Level.INFO, "INFO", format, args);
    }

    @Override
    public void warn(@NotNull String format, @NotNull Object... args) {
        write(Level.WARNING, "WARN", format, args);
    }

    @Override
    public void error(@NotNull String format, @NotNull Object... args) {
        write(Level.SEVERE, "ERROR", format, args);
    }

    @Override
    public void error(@Nullable Throwable cause, @NotNull String format, @NotNull Object... args) {
        write(Level.SEVERE, "ERROR", format, args);
        if (cause != null) {
            julLogger().log(Level.SEVERE, pluginInfo.getLoggerPrefix() + "  ↑ 异常堆栈", cause);
        }
    }

    private void write(@NotNull Level level, @NotNull String levelName,
                       @NotNull String format, @NotNull Object... args) {
        String body = LegacyCodes.strip(LoggerUtil.formatMessage(format, args));
        julLogger().log(level, pluginInfo.getLoggerPrefix() + "[" + levelName + "] " + body);
    }

    @NotNull
    private java.util.logging.Logger julLogger() {
        if (Bukkit.getServer() != null) {
            return Bukkit.getLogger();
        }
        return java.util.logging.Logger.getLogger(pluginInfo.getPluginName());
    }
}
