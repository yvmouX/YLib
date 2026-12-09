package cn.yvmou.ylib.plugin;

import org.bukkit.Bukkit;
import org.bukkit.command.Command;
import org.bukkit.command.CommandExecutor;
import org.bukkit.command.CommandSender;
import org.bukkit.command.TabCompleter;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * {@code /ylib status} 管理员诊断命令（Folia 安全，全程仅读取只读线程安全快照）。
 */
public final class YLibAdminCommand implements CommandExecutor, TabCompleter {

    public static final String PERMISSION_ADMIN = "ylib.admin";

    private final Supplier<Collection<? extends Player>> onlinePlayersSupplier;

    public YLibAdminCommand() {
        this(new Supplier<Collection<? extends Player>>() {
            @Override
            public Collection<? extends Player> get() {
                if (Bukkit.getServer() == null) {
                    return Collections.emptyList();
                }
                return Bukkit.getOnlinePlayers();
            }
        });
    }

    public YLibAdminCommand(@NotNull Supplier<Collection<? extends Player>> onlinePlayersSupplier) {
        this.onlinePlayersSupplier = Objects.requireNonNull(onlinePlayersSupplier, "onlinePlayersSupplier");
    }

    @Override
    public boolean onCommand(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String label,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            sender.sendMessage("§c[YLib] 权限不足（需要权限节点: " + PERMISSION_ADMIN + "）。");
            return true;
        }
        if (args.length == 0 || "status".equalsIgnoreCase(args[0])) {
            Collection<? extends Player> onlinePlayers = onlinePlayersSupplier.get();
            List<String> lines = YLibStatusFormatter.formatCurrent(onlinePlayers);
            for (String line : lines) {
                sender.sendMessage(line);
            }
            return true;
        }
        sender.sendMessage("§e[YLib] 用法: /" + label + " status");
        return true;
    }

    @Override
    @NotNull
    public List<String> onTabComplete(
            @NotNull CommandSender sender,
            @NotNull Command command,
            @NotNull String alias,
            @NotNull String[] args
    ) {
        if (!sender.hasPermission(PERMISSION_ADMIN)) {
            return Collections.emptyList();
        }
        if (args.length == 1) {
            String prefix = args[0] == null ? "" : args[0].toLowerCase(Locale.ROOT);
            if ("status".startsWith(prefix)) {
                return Collections.singletonList("status");
            }
        }
        return Collections.emptyList();
    }
}
