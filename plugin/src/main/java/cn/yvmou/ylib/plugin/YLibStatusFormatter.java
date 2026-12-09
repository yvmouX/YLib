package cn.yvmou.ylib.plugin;

import cn.yvmou.ylib.ServerType;
import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.YLibVersion;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.database.DatabasePoolSnapshot;
import cn.yvmou.ylib.messaging.RedisBusSnapshot;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.File;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;

/**
 * {@code /ylib status} 诊断信息格式化器（纯只读、线程安全、Folia 安全）。
 */
public final class YLibStatusFormatter {

    private YLibStatusFormatter() {
    }

    @NotNull
    public static List<String> formatCurrent(@Nullable Collection<? extends Player> onlinePlayers) {
        return format(
                YLib.getVersionInfo(),
                ServerType.detectServerType(),
                YLib.contexts(),
                YLib.getDatabasePoolSnapshot(),
                YLib.getRedisBusSnapshot(),
                ClientProfileService.get().snapshot(onlinePlayers),
                SharedEventBridge.getQuitHookCount()
        );
    }

    @NotNull
    public static List<String> format(
            @NotNull YLibVersion version,
            @NotNull ServerType serverType,
            @NotNull Collection<YLib> attachedContexts,
            @NotNull DatabasePoolSnapshot dbSnapshot,
            @NotNull RedisBusSnapshot redisSnapshot,
            @NotNull ClientProfileService.ClientStats clientStats,
            int quitHookCount
    ) {
        List<String> lines = new ArrayList<String>();
        lines.add("§b========== §fYLib Shared Runtime §7(v" + version.version() + "@" + version.commitShort() + ") §b==========");
        lines.add("§7Version: §f" + version.version()
                + " §7| Branch: §f" + version.branch()
                + " §7| Commit: §f" + version.commitShort()
                + " §7| Server: §e" + serverType.name());
        if (!"unknown".equals(version.buildTime()) || !"none".equals(version.patches())) {
            lines.add("§7BuildTime: §f" + version.buildTime() + " §7| Patches: §f" + version.patches());
        }

        List<YLib> sortedContexts = new ArrayList<YLib>(attachedContexts);
        Collections.sort(sortedContexts, new Comparator<YLib>() {
            @Override
            public int compare(YLib a, YLib b) {
                return a.getPluginName().compareToIgnoreCase(b.getPluginName());
            }
        });
        List<String> pluginLabels = new ArrayList<String>(sortedContexts.size());
        for (YLib ctx : sortedContexts) {
            String ver = ctx.getPluginVersion();
            if (ver != null && !ver.trim().isEmpty()) {
                pluginLabels.add(ctx.getPluginName() + "(" + ver + ")");
            } else {
                pluginLabels.add(ctx.getPluginName());
            }
        }
        lines.add("§7Attached Plugins (§a" + pluginLabels.size() + "§7): §f"
                + (pluginLabels.isEmpty() ? "none" : join(pluginLabels, ", ")));

        lines.add("§7MySQL Pools: §e" + dbSnapshot.totalMysqlPools()
                + " §7| Conns: §a" + dbSnapshot.totalActiveMysqlConnections() + " active"
                + " §7/ §f" + dbSnapshot.totalIdleMysqlConnections() + " idle"
                + " §7/ §b" + dbSnapshot.totalMysqlConnections() + " total"
                + " §7(cap " + dbSnapshot.maxPoolSizePerPool() + "/pool)");
        for (DatabasePoolSnapshot.MysqlPoolStats pool : dbSnapshot.mysqlPools()) {
            lines.add("§8  - §f[" + pool.type().name() + "] " + pool.fingerprint()
                    + " §7| conn §a" + pool.activeConnections()
                    + "§7/§f" + pool.idleConnections()
                    + "§7/§b" + pool.totalConnections()
                    + "§8(max " + pool.maxPoolSize() + ")"
                    + " §7| leases=§f" + pool.leaseCount()
                    + " §7| plugins=§f[" + join(pool.attachedPlugins(), ", ") + "]");
        }

        lines.add("§7SQLite Databases: §f" + dbSnapshot.totalSqliteDatabases());
        for (DatabasePoolSnapshot.SqliteStats sqlite : dbSnapshot.sqliteDatabases()) {
            String shortName = shortFileName(sqlite.canonicalPath());
            lines.add("§8  - §f" + shortName
                    + " §7(" + (sqlite.open() ? "§aopen" : "§cclosed") + "§7)"
                    + " | leases=§f" + sqlite.leaseCount()
                    + " §7| plugins=§f[" + join(sqlite.attachedPlugins(), ", ") + "]");
        }

        lines.add("§7Redis Bus: §e" + redisSnapshot.endpointCount() + " endpoints"
                + " §7| Conns: §b" + redisSnapshot.totalActiveConnections()
                + " §7| Buses: §f" + redisSnapshot.totalBuses()
                + " §7| Patterns: §f" + redisSnapshot.totalSubscribedPatterns());
        for (RedisBusSnapshot.EndpointStats ep : redisSnapshot.endpoints()) {
            lines.add("§8  - §f" + ep.endpoint()
                    + " §7| sub=" + (ep.subscribeConnected() ? "§aUP" : "§cDOWN")
                    + " §7pub=" + (ep.publishConnected() ? "§aUP" : "§7IDLE")
                    + " §7| patterns=§f[" + join(ep.subscribedPatterns(), ", ") + "]"
                    + " §7| plugins=§f[" + join(ep.attachedPlugins(), ", ") + "]"
                    + " §7| tx=§f" + ep.publishedCount() + " §7rx=§f" + ep.receivedCount());
        }

        lines.add("§7Clients Online: §f" + clientStats.onlineTotalCount()
                + " §7(Java §a" + clientStats.onlineJavaCount()
                + "§7, Bedrock §d" + clientStats.onlineBedrockCount() + "§7)"
                + " | Profiles: §f" + clientStats.authoritativeProfileCount()
                + " §7| Unified: §f" + clientStats.unifiedMappingCount()
                + " §7| QuitHooks: §f" + quitHookCount);
        lines.add("§7Bedrock Detectors: §f"
                + (clientStats.registeredDetectors().isEmpty()
                ? "built-in (Floodgate/Geyser/Brand)"
                : join(clientStats.registeredDetectors(), ", ") + " + built-in"));
        lines.add("§b======================================================");
        return lines;
    }

    private static String shortFileName(@NotNull String canonicalPath) {
        if ("<memory>".equals(canonicalPath)) {
            return canonicalPath;
        }
        File file = new File(canonicalPath);
        File parent = file.getParentFile();
        return parent != null ? (parent.getName() + "/" + file.getName()) : file.getName();
    }

    private static String join(@NotNull List<String> items, @NotNull String delimiter) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < items.size(); i++) {
            if (i > 0) {
                sb.append(delimiter);
            }
            sb.append(items.get(i));
        }
        return sb.toString();
    }
}
