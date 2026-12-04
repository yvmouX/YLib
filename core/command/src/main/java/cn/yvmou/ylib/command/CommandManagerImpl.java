package cn.yvmou.ylib.command;

import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.command.annotation.AnnotationParser;
import cn.yvmou.ylib.command.config.CommandConfig;
import cn.yvmou.ylib.command.config.CommandConfigApplicator;
import cn.yvmou.ylib.command.config.CommandConfigFile;
import cn.yvmou.ylib.command.config.CommandConfigLoader;
import cn.yvmou.ylib.command.tree.CommandNode;
import cn.yvmou.ylib.command.wrapped.WrappedCommand;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.command.Command;
import org.bukkit.command.CommandMap;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

public class CommandManagerImpl implements CommandManager {
    private final Plugin plugin;
    private final Logger logger;
    @Nullable
    private final CommandMap commandMapOverride;

    // 核心组件
    private final CommandConfigFile configFile;
    private final CommandConfigLoader configLoader;
    private final CommandConfigApplicator configApplicator;

    private final CommandDispatcher dispatcher;

    // 存储已注册的命令节点（小写主名称 -> 根节点）与实际挂到 CommandMap 的 WrappedCommand
    private final Map<String, CommandNode> registeredCommands = new LinkedHashMap<String, CommandNode>();
    private final Map<String, WrappedCommand> bukkitCommands = new LinkedHashMap<String, WrappedCommand>();

    public CommandManagerImpl(Plugin plugin, Logger logger) {
        this(plugin, logger, null);
    }

    CommandManagerImpl(Plugin plugin, Logger logger, @Nullable CommandMap commandMapOverride) {
        this.plugin = plugin;
        this.logger = logger;
        this.commandMapOverride = commandMapOverride;

        this.configFile = new CommandConfigFile(plugin, logger);
        this.configLoader = new CommandConfigLoader();
        this.configApplicator = new CommandConfigApplicator();

        this.dispatcher = new CommandDispatcher();
    }

    @Override
    public void register(@NotNull Object commandInstance) {
        if (commandInstance instanceof CommandNode) {
            registerNode((CommandNode) commandInstance);
        } else {
            registerClass(commandInstance);
        }
    }

    @Override
    public void register(@NotNull CommandNode root) {
        registerNode(root);
    }

    @Override
    public synchronized boolean unregisterCommand(@NotNull String name) {
        String key = normalizeKey(name);
        if (key.isEmpty()) {
            return false;
        }
        CommandNode removedNode = registeredCommands.remove(key);
        boolean removedBukkit = unregisterFromBukkit(key);
        if (removedNode == null && !removedBukkit) {
            return false;
        }
        if (removedBukkit) {
            syncCommandsSafely();
        }
        logger.debug("Unregistered command: " + key);
        return true;
    }

    @Override
    public synchronized void unregisterAll() {
        if (registeredCommands.isEmpty() && bukkitCommands.isEmpty()) {
            return;
        }
        List<String> keys = new ArrayList<String>(bukkitCommands.keySet());
        boolean anyUnregistered = false;
        for (String key : keys) {
            if (unregisterFromBukkit(key)) {
                anyUnregistered = true;
            }
        }
        registeredCommands.clear();
        bukkitCommands.clear();
        if (anyUnregistered) {
            syncCommandsSafely();
        }
        logger.debug("Unregistered all commands (" + keys.size() + ")");
    }

    @Override
    public synchronized boolean isRegistered(@NotNull String name) {
        String key = normalizeKey(name);
        return !key.isEmpty() && registeredCommands.containsKey(key);
    }

    @Override
    @NotNull
    public synchronized Set<String> getRegisteredCommands() {
        return Collections.unmodifiableSet(new LinkedHashSet<String>(registeredCommands.keySet()));
    }

    @Override
    public synchronized void reload() {
        logger.info("Reloading command configurations...");

        configFile.load();
        boolean commandMapChanged = false;

        for (Map.Entry<String, CommandNode> entry : registeredCommands.entrySet()) {
            String key = entry.getKey();
            CommandNode root = entry.getValue();

            ConfigurationSection section = configFile.getCommandSection(root.getLiteral());
            if (section == null) {
                section = configFile.getCommandSection(key);
            }
            if (section != null) {
                try {
                    CommandConfig config = configLoader.load(section);
                    if (config.isEnabled()) {
                        configApplicator.apply(root, config);
                        unregisterFromBukkit(key);
                        registerToBukkit(key, root);
                        commandMapChanged = true;
                        logger.debug("Reloaded configuration for command: " + root.getLiteral());
                    } else {
                        if (unregisterFromBukkit(key)) {
                            commandMapChanged = true;
                        }
                        logger.info("Command " + root.getLiteral() + " is disabled in commands.yml and unregistered.");
                    }
                } catch (Exception e) {
                    logger.error(e, "Failed to reload config for command {}", root.getLiteral());
                }
            }
        }

        if (commandMapChanged) {
            syncCommandsSafely();
        }
        logger.info("Command configurations reloaded.");
    }

    /*
       ┌─────────────────────────────────────────────────────────────────┐
       │  私有方法 | Private Method
       └─────────────────────────────────────────────────────────────────┘
     */

    private void registerClass(@NotNull Object commandInstance) {
        registerNode(AnnotationParser.parse(commandInstance));
    }

    private synchronized void registerNode(@NotNull CommandNode root) {
        try {
            String commandName = root.getLiteral();
            if (commandName == null || commandName.trim().isEmpty()) {
                throw new IllegalArgumentException("Root command node must have a non-empty literal name");
            }
            String key = normalizeKey(commandName);

            // 若同名命令已存在，先干净注销旧映射避免残留旧别名
            if (bukkitCommands.containsKey(key)) {
                unregisterFromBukkit(key);
            }

            registeredCommands.put(key, root);

            // 1. 获取或创建配置段，并合并新命令
            ConfigurationSection section = configFile.getCommandSection(commandName);
            if (section == null) {
                section = configFile.createCommandSection(commandName);
            }

            updateConfigWithDefaults(root, section);
            configFile.save();

            // 2. 加载并应用配置
            CommandConfig config = configLoader.load(section);
            if (config != null) {
                if (!config.isEnabled()) {
                    logger.warn("Command " + commandName + " is disabled in commands.yml");
                    return;
                }
                configApplicator.apply(root, config);
            }

            // 3. 注册到 Bukkit CommandMap
            if (registerToBukkit(key, root)) {
                syncCommandsIfPlayersOnline();
            }

            // 4. 注册权限默认值
            registerPermissionDefaults(root);

            logger.info("Registered command: " + commandName);
        } catch (Exception e) {
            logger.error("Failed to register command: " + e.getMessage(), e);
        }
    }

    private void updateConfigWithDefaults(CommandNode node, ConfigurationSection section) {
        if (!section.contains("permission") && node.getPermission() != null) {
            section.set("permission", node.getPermission());
        }
        if (!section.contains("description") && node.getDescription() != null) {
            section.set("description", node.getDescription());
        }
        if (!section.contains("aliases") && node.getAliases() != null && !node.getAliases().isEmpty()) {
            section.set("aliases", node.getAliases());
        }
        if (!section.contains("enabled")) {
            section.set("enabled", true);
        }

        ConfigurationSection subcommandsSection = section.getConfigurationSection("subcommands");

        for (CommandNode child : node.getChildren()) {
            if (child.isLiteral()) {
                if (subcommandsSection == null) {
                    subcommandsSection = section.createSection("subcommands");
                }

                String childName = child.getLiteral();
                ConfigurationSection childSection = subcommandsSection.getConfigurationSection(childName);
                if (childSection == null) {
                    childSection = subcommandsSection.createSection(childName);
                }

                updateConfigWithDefaults(child, childSection);
            }
        }
    }

    private boolean registerToBukkit(String key, CommandNode root) {
        try {
            CommandMap commandMap = getCommandMap();
            if (commandMap == null) {
                return false;
            }

            WrappedCommand wrappedCommand = new WrappedCommand(root.getLiteral(), root, dispatcher, logger);
            wrappedCommand.setDescription(root.getDescription() != null ? root.getDescription() : "");
            wrappedCommand.setPermission(root.getPermission());
            wrappedCommand.setAliases(root.getAliases() != null ? root.getAliases() : Collections.<String>emptyList());

            commandMap.register(plugin.getName(), wrappedCommand);
            bukkitCommands.put(key, wrappedCommand);
            return true;
        } catch (Exception e) {
            logger.error("Error registering command: " + e.getMessage(), e);
            return false;
        }
    }

    private boolean unregisterFromBukkit(@NotNull String key) {
        WrappedCommand wrapped = bukkitCommands.remove(key);
        if (wrapped == null) {
            return false;
        }
        CommandMap commandMap = getCommandMap();
        if (commandMap != null) {
            Map<String, Command> knownCommands = getKnownCommands(commandMap);
            if (knownCommands != null) {
                Iterator<Map.Entry<String, Command>> it = knownCommands.entrySet().iterator();
                while (it.hasNext()) {
                    Map.Entry<String, Command> entry = it.next();
                    // 按对象身份移除，覆盖主名、所有别名以及 fallbackPrefix:name/alias，绝不误删其他插件命令
                    if (entry.getValue() == wrapped) {
                        it.remove();
                    }
                }
            }
            wrapped.unregister(commandMap);
        }
        return true;
    }

    @Nullable
    private CommandMap getCommandMap() {
        if (commandMapOverride != null) {
            return commandMapOverride;
        }
        Server server = Bukkit.getServer();
        if (server == null) {
            return null;
        }
        // 1. 优先调用 Paper / Folia / Canvas / MockBukkit 提供的公共 Server#getCommandMap()
        try {
            Object map = server.getClass().getMethod("getCommandMap").invoke(server);
            if (map instanceof CommandMap) {
                return (CommandMap) map;
            }
        } catch (ReflectiveOperationException ignored) {
            // Spigot 环境无此公开方法，回退字段反射
        }
        // 2. 回退：沿 PluginManager 继承链查找 commandMap 字段
        Class<?> clazz = server.getPluginManager().getClass();
        while (clazz != null) {
            try {
                Field commandMapField = clazz.getDeclaredField("commandMap");
                commandMapField.setAccessible(true);
                return (CommandMap) commandMapField.get(server.getPluginManager());
            } catch (NoSuchFieldException ignored) {
                clazz = clazz.getSuperclass();
            } catch (IllegalAccessException ex) {
                logger.error("Error occurred while getting CommandMap: {}", ex.getMessage(), ex);
                return null;
            }
        }
        logger.error("Error occurred while getting CommandMap: commandMap not found on Server or PluginManager");
        return null;
    }

    @SuppressWarnings("unchecked")
    @Nullable
    private Map<String, Command> getKnownCommands(@NotNull CommandMap commandMap) {
        // 1. Paper / Folia / Canvas / MockBukkit 提供 public getKnownCommands()
        try {
            Method method = commandMap.getClass().getMethod("getKnownCommands");
            Object result = method.invoke(commandMap);
            if (result instanceof Map) {
                return (Map<String, Command>) result;
            }
        } catch (ReflectiveOperationException ignored) {
        }
        // 2. Spigot SimpleCommandMap 字段反射
        Class<?> clazz = commandMap.getClass();
        while (clazz != null) {
            try {
                Field field = clazz.getDeclaredField("knownCommands");
                field.setAccessible(true);
                Object result = field.get(commandMap);
                if (result instanceof Map) {
                    return (Map<String, Command>) result;
                }
                return null;
            } catch (NoSuchFieldException ignored) {
                clazz = clazz.getSuperclass();
            } catch (IllegalAccessException ex) {
                logger.debug("Failed to access knownCommands: " + ex.getMessage());
                return null;
            }
        }
        return null;
    }

    private void syncCommandsIfPlayersOnline() {
        if (commandMapOverride != null) {
            return;
        }
        Server server = Bukkit.getServer();
        if (server == null) {
            return;
        }
        Collection<? extends Player> online = server.getOnlinePlayers();
        if (online != null && !online.isEmpty()) {
            syncCommandsSafely();
        }
    }

    private void syncCommandsSafely() {
        if (commandMapOverride != null) {
            return;
        }
        final Server server = Bukkit.getServer();
        if (server == null) {
            return;
        }
        YLib ylib = YLib.instance();
        if (ylib != null) {
            try {
                UniversalScheduler scheduler = ylib.getScheduler();
                if (scheduler.isFolia()) {
                    if (scheduler.isGlobalTickThread()) {
                        invokeSyncCommands(server, scheduler);
                    } else {
                        scheduler.runTask(plugin, new Runnable() {
                            @Override
                            public void run() {
                                invokeSyncCommands(server, scheduler);
                            }
                        });
                    }
                    return;
                }
            } catch (Throwable ignored) {
            }
        }
        invokeSyncCommands(server, null);
    }

    private void invokeSyncCommands(@NotNull Server server, @Nullable UniversalScheduler foliaScheduler) {
        try {
            Method syncMethod = server.getClass().getMethod("syncCommands");
            syncMethod.invoke(server);
            return;
        } catch (NoSuchMethodException ignored) {
            // 纯测试/旧服务端无 syncCommands
        } catch (Throwable ex) {
            logger.debug("Server#syncCommands failed, falling back to Player#updateCommands: " + ex.getMessage());
        }
        Collection<? extends Player> online = server.getOnlinePlayers();
        if (online == null || online.isEmpty()) {
            return;
        }
        for (final Player player : online) {
            if (foliaScheduler != null) {
                foliaScheduler.runTask(plugin, player, new Runnable() {
                    @Override
                    public void run() {
                        invokePlayerUpdateCommands(player);
                    }
                });
            } else {
                invokePlayerUpdateCommands(player);
            }
        }
    }

    private static void invokePlayerUpdateCommands(@NotNull Player player) {
        try {
            player.updateCommands();
        } catch (Throwable ignored) {
        }
    }

    private void registerPermissionDefaults(@NotNull CommandNode root) {
        Server server = Bukkit.getServer();
        if (server == null || server.getPluginManager() == null) {
            return;
        }
        Set<String> registered = new HashSet<String>();
        collectPermissionDefaults(server, root, registered);
        if (registered.isEmpty()) {
            return;
        }
        Collection<? extends Player> online = server.getOnlinePlayers();
        if (online != null && !online.isEmpty()) {
            for (Player player : online) {
                player.recalculatePermissions();
            }
        }
    }

    private void collectPermissionDefaults(@NotNull Server server, @NotNull CommandNode node, @NotNull Set<String> registered) {
        String defaultValue = node.getPermissionDefault();
        String[] children = node.getPermissionChildren();
        boolean hasChildren = children != null && children.length > 0;
        String target = node.getPermissionParent();
        if (target == null || target.isEmpty()) {
            target = node.getPermission();
        }
        boolean hasDefault = defaultValue != null && !defaultValue.isEmpty();
        if (target != null && !target.isEmpty() && (hasDefault || hasChildren) && registered.add(target)) {
            try {
                PermissionDefault defaultEnum = hasDefault
                        ? PermissionDefault.getByName(defaultValue)
                        : PermissionDefault.FALSE;
                if (defaultEnum != null && server.getPluginManager().getPermission(target) == null) {
                    if (hasChildren) {
                        Map<String, Boolean> childrenMap = new HashMap<String, Boolean>();
                        for (String child : children) {
                            childrenMap.put(child, true);
                        }
                        server.getPluginManager().addPermission(new Permission(target, defaultEnum, childrenMap));
                    } else {
                        server.getPluginManager().addPermission(new Permission(target, defaultEnum));
                    }
                }
            } catch (Exception e) {
                logger.debug("注册权限默认值失败 {}: {}", target, e.getMessage());
            }
        }
        for (CommandNode child : node.getChildren()) {
            collectPermissionDefaults(server, child, registered);
        }
    }

    private static String normalizeKey(@Nullable String name) {
        if (name == null) {
            return "";
        }
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
