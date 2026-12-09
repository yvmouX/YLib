package cn.yvmou.ylib.command;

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
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventHandler;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerCommandSendEvent;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.ConcurrentModificationException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.IdentityHashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.Supplier;

public class CommandManagerImpl implements CommandManager {
    private static final String PAPER_COMMANDS_CLASS = "io.papermc.paper.command.brigadier.PaperCommands";
    private static final String PAPER_SEND_COMMANDS_EVENT_CLASS =
            "com.destroystokyo.paper.event.brigadier.AsyncPlayerSendCommandsEvent";
    private static final String BRIGADIER_DISPATCHER_CLASS = "com.mojang.brigadier.CommandDispatcher";
    private static final String BRIGADIER_LITERAL_BUILDER_CLASS = "com.mojang.brigadier.builder.LiteralArgumentBuilder";
    private static final String BRIGADIER_COMMAND_NODE_CLASS = "com.mojang.brigadier.tree.CommandNode";
    private static final String BRIGADIER_COMMAND_CLASS = "com.mojang.brigadier.Command";
    private static final String[] BRIGADIER_NODE_MAP_FIELDS = {"children", "literals", "arguments"};

    interface BrigadierNodeFactory {
        boolean isAvailable();

        @Nullable
        Object createLiteral(@NotNull String name, @Nullable Object command);

        boolean addChild(@NotNull Object parent, @NotNull Object child);
    }

    private static final class ReflectiveBrigadierNodeFactory implements BrigadierNodeFactory {
        static final ReflectiveBrigadierNodeFactory INSTANCE = new ReflectiveBrigadierNodeFactory();

        private volatile boolean initialized;
        private boolean available;
        private Method literalMethod;
        private Method executesMethod;
        private Method buildMethod;
        private Method addChildMethod;
        private Class<?> commandNodeClass;
        private Class<?> commandClass;

        private void ensureInitialized() {
            if (initialized) {
                return;
            }
            synchronized (this) {
                if (initialized) {
                    return;
                }
                try {
                    Class<?> builderClass = Class.forName(BRIGADIER_LITERAL_BUILDER_CLASS);
                    Class<?> nodeClass = Class.forName(BRIGADIER_COMMAND_NODE_CLASS);
                    Class<?> cmdClass = Class.forName(BRIGADIER_COMMAND_CLASS);
                    this.literalMethod = builderClass.getMethod("literal", String.class);
                    this.executesMethod = builderClass.getMethod("executes", cmdClass);
                    this.buildMethod = builderClass.getMethod("build");
                    this.addChildMethod = nodeClass.getMethod("addChild", nodeClass);
                    this.commandNodeClass = nodeClass;
                    this.commandClass = cmdClass;
                    this.available = true;
                } catch (Throwable ignored) {
                    this.available = false;
                } finally {
                    this.initialized = true;
                }
            }
        }

        @Override
        public boolean isAvailable() {
            ensureInitialized();
            return available;
        }

        @Override
        @Nullable
        public Object createLiteral(@NotNull String name, @Nullable Object command) {
            ensureInitialized();
            if (!available) {
                return null;
            }
            try {
                Object builder = literalMethod.invoke(null, name);
                if (command != null && commandClass.isInstance(command)) {
                    executesMethod.invoke(builder, command);
                }
                return buildMethod.invoke(builder);
            } catch (Throwable ignored) {
                return null;
            }
        }

        @Override
        public boolean addChild(@NotNull Object parent, @NotNull Object child) {
            ensureInitialized();
            if (!available || !commandNodeClass.isInstance(parent) || !commandNodeClass.isInstance(child)) {
                return false;
            }
            try {
                addChildMethod.invoke(parent, child);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }
    }

    private final class VisibilityListener implements Listener {
        @EventHandler(priority = EventPriority.HIGH)
        public void onPlayerCommandSend(PlayerCommandSendEvent event) {
            filterPlayerCommandSend(event.getPlayer(), event.getCommands());
        }
    }

    private static final class RegisteredCommand {
        final WrappedCommand wrapped;
        final Set<String> candidateLabels;
        final Map<String, Command> overriddenCommands;

        RegisteredCommand(
                @NotNull WrappedCommand wrapped,
                @NotNull Set<String> candidateLabels,
                @NotNull Map<String, Command> overriddenCommands
        ) {
            this.wrapped = wrapped;
            this.candidateLabels = candidateLabels;
            this.overriddenCommands = overriddenCommands;
        }
    }

    private final Plugin plugin;
    private final Logger logger;
    @Nullable
    private final CommandMap commandMapOverride;
    @Nullable
    private final Server serverOverride;
    @Nullable
    private final Supplier<UniversalScheduler> schedulerSupplier;
    @NotNull
    private final BrigadierNodeFactory brigadierNodeFactory;

    // 核心组件
    private final CommandConfigFile configFile;
    private final CommandConfigLoader configLoader;
    private final CommandConfigApplicator configApplicator;

    private final CommandDispatcher dispatcher;

    // 存储已注册的命令节点（小写主名称 -> 根节点）与实际挂到 CommandMap 的注册记录
    private final Map<String, CommandNode> registeredCommands = new LinkedHashMap<String, CommandNode>();
    private final Map<String, RegisteredCommand> bukkitCommands = new LinkedHashMap<String, RegisteredCommand>();
    @Nullable
    private Listener visibilityListener;

    // Folia/Canvas 命令树刷新 1-tick 合并防抖状态，防止同 tick 批量增删命令与玩家区域线程 updateCommands 并发冲突
    private final AtomicBoolean pendingFoliaSync = new AtomicBoolean(false);
    private final AtomicBoolean pendingFoliaRecalc = new AtomicBoolean(false);
    private final AtomicBoolean pendingFoliaForwarding = new AtomicBoolean(false);

    public CommandManagerImpl(Plugin plugin, Logger logger) {
        this(plugin, logger, (Supplier<UniversalScheduler>) null);
    }

    public CommandManagerImpl(Plugin plugin, Logger logger, @Nullable Supplier<UniversalScheduler> schedulerSupplier) {
        this(plugin, logger, null, null, schedulerSupplier, null);
    }

    CommandManagerImpl(Plugin plugin, Logger logger, @Nullable CommandMap commandMapOverride) {
        this(plugin, logger, commandMapOverride, null, (Supplier<UniversalScheduler>) null, null);
    }

    CommandManagerImpl(
            Plugin plugin,
            Logger logger,
            @Nullable CommandMap commandMapOverride,
            @Nullable Server serverOverride,
            @Nullable UniversalScheduler schedulerOverride
    ) {
        this(plugin, logger, commandMapOverride, serverOverride,
                schedulerOverride == null ? null : () -> schedulerOverride, null);
    }

    CommandManagerImpl(
            Plugin plugin,
            Logger logger,
            @Nullable CommandMap commandMapOverride,
            @Nullable Server serverOverride,
            @Nullable UniversalScheduler schedulerOverride,
            @Nullable BrigadierNodeFactory brigadierNodeFactoryOverride
    ) {
        this(plugin, logger, commandMapOverride, serverOverride,
                schedulerOverride == null ? null : () -> schedulerOverride, brigadierNodeFactoryOverride);
    }

    private CommandManagerImpl(
            Plugin plugin,
            Logger logger,
            @Nullable CommandMap commandMapOverride,
            @Nullable Server serverOverride,
            @Nullable Supplier<UniversalScheduler> schedulerSupplier,
            @Nullable BrigadierNodeFactory brigadierNodeFactoryOverride
    ) {
        this.plugin = plugin;
        this.logger = logger;
        this.commandMapOverride = commandMapOverride;
        this.serverOverride = serverOverride;
        this.schedulerSupplier = schedulerSupplier;
        this.brigadierNodeFactory = brigadierNodeFactoryOverride != null
                ? brigadierNodeFactoryOverride
                : ReflectiveBrigadierNodeFactory.INSTANCE;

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
            syncCommandsSafely(false);
        }
        logger.debug("Unregistered command: " + key);
        return true;
    }

    @Override
    public synchronized void unregisterAll() {
        unregisterVisibilityListener();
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
            syncCommandsSafely(false);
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
        boolean permissionsAdded = false;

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
                        if (registerPermissionDefaults(root)) {
                            permissionsAdded = true;
                        }
                        unregisterFromBukkit(key);
                        if (registerToBukkit(key, root)) {
                            commandMapChanged = true;
                        }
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
            syncCommandsSafely(permissionsAdded);
        } else if (permissionsAdded) {
            recalculateOnlinePermissionsSafely();
        }
        logger.info("Command configurations reloaded.");
    }

    /*
       ┌─────────────────────────────────────────────────────────────────┐
       │  私有方法 | Private Method
       └─────────────────────────────────────────────────────────────────┘
     */

    private void registerClass(@NotNull Object commandInstance) {
        registerNode(AnnotationParser.parse(commandInstance, logger));
    }

    private synchronized void registerNode(@NotNull CommandNode root) {
        try {
            String commandName = root.getLiteral();
            if (commandName == null || commandName.trim().isEmpty()) {
                throw new IllegalArgumentException("Root command node must have a non-empty literal name");
            }
            String key = normalizeKey(commandName);

            // 若同名命令已存在，先干净注销旧映射避免残留旧别名
            boolean removedOld = bukkitCommands.containsKey(key) && unregisterFromBukkit(key);

            registeredCommands.put(key, root);

            // 1. 获取或创建配置段，并合并新命令（仅在新增段或补缺键时写盘，避免覆写外部刚修改的 commands.yml）
            ConfigurationSection section = configFile.getCommandSection(commandName);
            boolean configChanged = false;
            if (section == null) {
                section = configFile.createCommandSection(commandName);
                configChanged = true;
            }

            if (updateConfigWithDefaults(root, section)) {
                configChanged = true;
            }
            if (configChanged) {
                configFile.save();
            }

            // 2. 加载并应用配置
            CommandConfig config = configLoader.load(section);
            if (config != null) {
                if (!config.isEnabled()) {
                    if (removedOld) {
                        syncCommandsSafely(false);
                    }
                    logger.warn("Command " + commandName + " is disabled in commands.yml");
                    return;
                }
                configApplicator.apply(root, config);
            }

            // 3. 先注册权限默认值，确保随后向在线玩家推送命令树时权限判断已生效
            boolean permissionsAdded = registerPermissionDefaults(root);

            // 4. 注册到 Bukkit CommandMap 并同步在线玩家客户端命令树
            if (registerToBukkit(key, root)) {
                syncCommandsIfPlayersOnline(permissionsAdded);
            } else if (permissionsAdded) {
                recalculateOnlinePermissionsSafely();
            }

            logger.info("Registered command: " + commandName);
        } catch (Exception e) {
            logger.error(e, "Failed to register command: {}", e.getMessage());
        }
    }

    private boolean updateConfigWithDefaults(CommandNode node, ConfigurationSection section) {
        boolean changed = false;
        if (!section.contains("permission") && node.getPermission() != null) {
            section.set("permission", node.getPermission());
            changed = true;
        }
        if (!section.contains("description") && node.getDescription() != null) {
            section.set("description", node.getDescription());
            changed = true;
        }
        if (!section.contains("aliases") && node.getAliases() != null && !node.getAliases().isEmpty()) {
            section.set("aliases", node.getAliases());
            changed = true;
        }
        if (!section.contains("enabled")) {
            section.set("enabled", true);
            changed = true;
        }

        ConfigurationSection subcommandsSection = section.getConfigurationSection("subcommands");

        for (CommandNode child : node.getChildren()) {
            if (child.isLiteral()) {
                if (subcommandsSection == null) {
                    subcommandsSection = section.createSection("subcommands");
                    changed = true;
                }

                String childName = child.getLiteral();
                ConfigurationSection childSection = subcommandsSection.getConfigurationSection(childName);
                if (childSection == null) {
                    childSection = subcommandsSection.createSection(childName);
                    changed = true;
                }

                if (updateConfigWithDefaults(child, childSection)) {
                    changed = true;
                }
            }
        }
        return changed;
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

            Set<String> candidateLabels = collectCandidateLabels(plugin.getName(), root);
            Map<String, Command> overriddenCommands = new LinkedHashMap<String, Command>();

            synchronized (commandMap) {
                Map<String, Command> knownCommands = getKnownCommands(commandMap);
                Map<String, Command> previousSnapshot = new LinkedHashMap<String, Command>();
                if (knownCommands != null) {
                    for (String label : candidateLabels) {
                        Command existing = safeGet(knownCommands, label);
                        if (existing != null && !isOwnedByManager(existing)) {
                            previousSnapshot.put(label, existing);
                        }
                    }
                }

                commandMap.register(plugin.getName(), wrappedCommand);

                if (knownCommands != null && !previousSnapshot.isEmpty()) {
                    for (Map.Entry<String, Command> entry : previousSnapshot.entrySet()) {
                        String label = entry.getKey();
                        if (safeGet(knownCommands, label) == wrappedCommand) {
                            overriddenCommands.put(label, entry.getValue());
                        }
                    }
                }
            }

            bukkitCommands.put(key, new RegisteredCommand(wrappedCommand, candidateLabels, overriddenCommands));
            ensureVisibilityListenerRegistered();
            return true;
        } catch (Exception e) {
            logger.error(e, "Error registering command '{}': {}", key, e.getMessage());
            return false;
        }
    }

    private boolean unregisterFromBukkit(@NotNull String key) {
        RegisteredCommand record = bukkitCommands.remove(key);
        if (record == null) {
            return false;
        }
        WrappedCommand wrapped = record.wrapped;
        wrapped.markUnregistered();

        CommandMap commandMap = getCommandMap();
        if (commandMap == null) {
            return true;
        }

        synchronized (commandMap) {
            Map<String, Command> knownCommands = getKnownCommands(commandMap);
            Set<String> removedLabels = new LinkedHashSet<String>();
            Set<String> restoredLabels = new LinkedHashSet<String>();

            if (knownCommands != null) {
                // 1. 先快照收集全部指向本 WrappedCommand 的键：
                //    Paper 1.20.6+/1.21+/Canvas 的 BukkitBrigForwardingMap$EntrySet#iterator() 返回 Stream#iterator()，
                //    其 Iterator#remove() 恒抛 UnsupportedOperationException("remove")；严禁使用 it.remove()！
                Set<String> matchedKeys = new LinkedHashSet<String>();
                try {
                    for (Map.Entry<String, Command> entry : knownCommands.entrySet()) {
                        if (entry.getValue() == wrapped) {
                            matchedKeys.add(entry.getKey());
                        }
                    }
                } catch (Throwable ex) {
                    logger.warn("遍历 CommandMap#knownCommands 失败（command={}），将回退候选键清理: {}",
                            key, describeThrowable(ex));
                }
                for (String candidate : record.candidateLabels) {
                    if (safeGet(knownCommands, candidate) == wrapped) {
                        matchedKeys.add(candidate);
                    }
                }

                // 2. 按对象身份 == 逐键安全移除或还原被覆盖的外部/原版命令，绝不误删他插件命令
                for (String label : matchedKeys) {
                    try {
                        if (safeGet(knownCommands, label) != wrapped) {
                            continue;
                        }
                        Command previous = record.overriddenCommands.get(label);
                        if (previous != null && isRestorable(previous)) {
                            knownCommands.put(label, previous);
                            restoredLabels.add(label);
                        } else {
                            knownCommands.remove(label);
                            removedLabels.add(label);
                        }
                    } catch (Throwable ex) {
                        logger.warn("从 CommandMap 移除/还原命令键 '{}' 失败: {}", label, describeThrowable(ex));
                    }
                }
            } else {
                logger.warn("无法获取 CommandMap#knownCommands，将直接尝试清理 Brigadier 节点（command={}）", key);
                removedLabels.addAll(record.candidateLabels);
            }

            // 3. 纵深清理 Brigadier 命令树（兼容 Spigot/旧 Paper 独立 Dispatcher，并在 Paper/Canvas 上二次兜底校验）
            boolean forwardingMap = isBrigadierForwardingMap(knownCommands);
            Set<String> brigadierLabels = new LinkedHashSet<String>(removedLabels);
            for (String candidate : record.candidateLabels) {
                if (!restoredLabels.contains(candidate) || !forwardingMap) {
                    brigadierLabels.add(candidate);
                }
            }
            if (!brigadierLabels.isEmpty()) {
                removeFromBrigadierDispatchers(wrapped, brigadierLabels, removedLabels, knownCommands);
            }

            wrapped.unregister(commandMap);
        }
        return true;
    }

    private boolean isOwnedByManager(@NotNull Command command) {
        if (!(command instanceof WrappedCommand)) {
            return false;
        }
        for (RegisteredCommand existing : bukkitCommands.values()) {
            if (existing.wrapped == command) {
                return true;
            }
        }
        return false;
    }

    private static boolean isRestorable(@NotNull Command previous) {
        if (previous instanceof PluginIdentifiableCommand) {
            Plugin owner = ((PluginIdentifiableCommand) previous).getPlugin();
            if (owner != null && !owner.isEnabled()) {
                return false;
            }
        }
        return true;
    }

    @NotNull
    private static Set<String> collectCandidateLabels(@Nullable String pluginName, @NotNull CommandNode root) {
        Set<String> labels = new LinkedHashSet<String>();
        String prefix = normalizeKey(pluginName);
        addLabelWithNamespace(labels, prefix, root.getLiteral());
        List<String> aliases = root.getAliases();
        if (aliases != null) {
            for (String alias : aliases) {
                addLabelWithNamespace(labels, prefix, alias);
            }
        }
        return labels;
    }

    private static void addLabelWithNamespace(@NotNull Set<String> labels, @NotNull String prefix, @Nullable String raw) {
        String label = normalizeKey(raw);
        if (label.isEmpty()) {
            return;
        }
        labels.add(label);
        if (!prefix.isEmpty() && !label.contains(":")) {
            labels.add(prefix + ":" + label);
        }
    }

    @Nullable
    private Command safeGet(@NotNull Map<String, Command> knownCommands, @NotNull String label) {
        try {
            return knownCommands.get(label);
        } catch (Throwable ex) {
            logger.debug("读取 CommandMap 键 '{}' 失败: {}", label, describeThrowable(ex));
            return null;
        }
    }

    @Nullable
    private Server resolveServer() {
        return serverOverride != null ? serverOverride : Bukkit.getServer();
    }

    @Nullable
    private UniversalScheduler resolveScheduler() {
        if (schedulerSupplier != null) {
            try {
                return schedulerSupplier.get();
            } catch (Throwable ex) {
                logger.warn("获取 YLib 调度器失败: {}", describeThrowable(ex));
                return null;
            }
        }
        cn.yvmou.ylib.YLib ylib = cn.yvmou.ylib.YLib.find(plugin);
        if (ylib == null) {
            return null;
        }
        try {
            return ylib.getScheduler();
        } catch (Throwable ex) {
            logger.warn("获取 YLib 调度器失败: {}", describeThrowable(ex));
            return null;
        }
    }

    @Nullable
    private CommandMap getCommandMap() {
        if (commandMapOverride != null) {
            return commandMapOverride;
        }
        Server server = resolveServer();
        if (server == null) {
            return null;
        }
        // 1. 优先调用 Paper / Folia / Canvas / MockBukkit 提供的公共 Server#getCommandMap()
        try {
            Object map = server.getClass().getMethod("getCommandMap").invoke(server);
            if (map instanceof CommandMap) {
                return (CommandMap) map;
            }
        } catch (NoSuchMethodException ignored) {
            // Spigot 环境无此公开方法，回退字段反射
        } catch (Throwable ex) {
            logger.debug("调用 Server#getCommandMap() 失败，回退 PluginManager 字段反射: {}", describeThrowable(ex));
        }
        // 2. 回退：沿 PluginManager 继承链查找 commandMap 字段
        if (server.getPluginManager() == null) {
            return null;
        }
        Class<?> clazz = server.getPluginManager().getClass();
        while (clazz != null) {
            try {
                Field commandMapField = clazz.getDeclaredField("commandMap");
                commandMapField.setAccessible(true);
                Object map = commandMapField.get(server.getPluginManager());
                return map instanceof CommandMap ? (CommandMap) map : null;
            } catch (NoSuchFieldException ignored) {
                clazz = clazz.getSuperclass();
            } catch (Throwable ex) {
                logger.error(ex, "Error occurred while getting CommandMap: {}", ex.getMessage());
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
        } catch (NoSuchMethodException ignored) {
            // Spigot SimpleCommandMap 无此公开方法，回退字段反射
        } catch (Throwable ex) {
            logger.debug("调用 CommandMap#getKnownCommands() 失败，回退字段反射: {}", describeThrowable(ex));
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
            } catch (Throwable ex) {
                logger.warn("Failed to access CommandMap#knownCommands: {}", describeThrowable(ex));
                return null;
            }
        }
        return null;
    }

    private boolean isBrigadierForwardingMap(@Nullable Map<String, Command> knownCommands) {
        if (knownCommands == null) {
            return false;
        }
        String className = knownCommands.getClass().getName();
        if (className.endsWith("BukkitBrigForwardingMap")) {
            return true;
        }
        try {
            knownCommands.getClass().getMethod("getDispatcher");
            return true;
        } catch (NoSuchMethodException ignored) {
            return false;
        }
    }

    private void removeFromBrigadierDispatchers(
            @NotNull WrappedCommand wrapped,
            @NotNull Set<String> candidateLabels,
            @NotNull Set<String> removedFromKnownCommands,
            @Nullable Map<String, Command> knownCommands
    ) {
        Set<Object> roots = collectBrigadierRoots(knownCommands);
        if (roots.isEmpty()) {
            return;
        }
        for (Object rootNode : roots) {
            for (String label : candidateLabels) {
                removeLabelFromBrigadierRoot(
                        rootNode,
                        label,
                        wrapped,
                        removedFromKnownCommands.contains(label),
                        knownCommands
                );
            }
        }
    }

    @NotNull
    private Set<Object> collectBrigadierRoots(@Nullable Map<String, Command> knownCommands) {
        Set<Object> roots = Collections.newSetFromMap(new IdentityHashMap<Object, Boolean>());

        // 1. Paper / Canvas BukkitBrigForwardingMap#getDispatcher()
        if (knownCommands != null) {
            Object mapDispatcher = invokeZeroArgMethod(knownCommands, "getDispatcher");
            addBrigadierRootFromDispatcher(roots, mapDispatcher);
        }

        // 2. Paper 1.20.6+ / Canvas PaperCommands.INSTANCE#getDispatcherInternal()
        try {
            Class<?> paperCommandsClass = Class.forName(PAPER_COMMANDS_CLASS);
            Field instanceField = paperCommandsClass.getField("INSTANCE");
            Object paperCommands = instanceField.get(null);
            if (paperCommands != null) {
                Object paperDispatcher = invokeZeroArgMethod(paperCommands, "getDispatcherInternal");
                if (paperDispatcher == null) {
                    paperDispatcher = invokeZeroArgMethod(paperCommands, "getDispatcher");
                }
                addBrigadierRootFromDispatcher(roots, paperDispatcher);
            }
        } catch (ClassNotFoundException ignored) {
            // 非 Paper 1.20.6+/Canvas 环境（如 Spigot 或测试环境）
        } catch (Throwable ex) {
            logger.debug("探测 PaperCommands Brigadier dispatcher 失败: {}", describeThrowable(ex));
        }

        // 3. CraftServer#getServer() -> MinecraftServer#getCommands() -> Commands#getDispatcher()
        Server server = resolveServer();
        if (server != null) {
            Object mcServer = resolveMinecraftServer(server);
            if (mcServer != null) {
                Object commands = invokeZeroArgMethod(mcServer, "getCommands");
                if (commands != null) {
                    Object nmsDispatcher = invokeZeroArgMethod(commands, "getDispatcher");
                    if (nmsDispatcher == null) {
                        nmsDispatcher = findZeroArgReturnByClassName(commands, BRIGADIER_DISPATCHER_CLASS);
                    }
                    addBrigadierRootFromDispatcher(roots, nmsDispatcher);
                } else if (roots.isEmpty()) {
                    // Spigot 混淆映射兜底：查找返回 Commands/CommandDispatcher 的无参方法并提取其 Brigadier Dispatcher
                    Object fallbackDispatcher = discoverBrigadierDispatcherFromMinecraftServer(mcServer);
                    addBrigadierRootFromDispatcher(roots, fallbackDispatcher);
                }
            }
        }

        return roots;
    }

    @Nullable
    private Object resolveMinecraftServer(@NotNull Server server) {
        Object mcServer = invokeZeroArgMethod(server, "getServer");
        if (mcServer != null) {
            return mcServer;
        }
        Object handle = invokeZeroArgMethod(server, "getHandle");
        if (handle != null) {
            return invokeZeroArgMethod(handle, "getServer");
        }
        return null;
    }

    @Nullable
    private Object discoverBrigadierDispatcherFromMinecraftServer(@NotNull Object mcServer) {
        for (Method method : mcServer.getClass().getMethods()) {
            if (method.getParameterTypes().length != 0) {
                continue;
            }
            Class<?> returnType = method.getReturnType();
            String name = returnType.getName();
            if (name.endsWith(".Commands") || name.endsWith(".CommandDispatcher")) {
                if (BRIGADIER_DISPATCHER_CLASS.equals(name)) {
                    try {
                        return method.invoke(mcServer);
                    } catch (Throwable ignored) {
                    }
                    continue;
                }
                try {
                    Object commandsHolder = method.invoke(mcServer);
                    if (commandsHolder != null) {
                        Object brigDispatcher = invokeZeroArgMethod(commandsHolder, "getDispatcher");
                        if (brigDispatcher == null) {
                            brigDispatcher = findZeroArgReturnByClassName(commandsHolder, BRIGADIER_DISPATCHER_CLASS);
                        }
                        if (brigDispatcher != null) {
                            return brigDispatcher;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    private void addBrigadierRootFromDispatcher(@NotNull Set<Object> roots, @Nullable Object brigDispatcher) {
        if (brigDispatcher == null) {
            return;
        }
        Object root = invokeZeroArgMethod(brigDispatcher, "getRoot");
        if (root == null || !roots.add(root)) {
            return;
        }
        // Paper 的 ApiMirrorRootNode 持有 getDispatcher() 指向底层 NMS Brigadier CommandDispatcher
        Object mirrorDispatcher = invokeZeroArgMethod(root, "getDispatcher");
        if (mirrorDispatcher != null && mirrorDispatcher != brigDispatcher) {
            addBrigadierRootFromDispatcher(roots, mirrorDispatcher);
        }
    }

    private void removeLabelFromBrigadierRoot(
            @NotNull Object rootNode,
            @NotNull String label,
            @NotNull WrappedCommand wrapped,
            boolean removedFromKnownCommands,
            @Nullable Map<String, Command> knownCommands
    ) {
        Object child = invokeOneArgMethod(rootNode, "getChild", String.class, label);
        boolean presentInMaps = hasKeyInBrigadierMaps(rootNode, label);
        if (child == null && !presentInMaps) {
            return;
        }

        Command owner = child != null ? extractBukkitCommandFromBrigadierNode(child) : null;
        boolean shouldRemove;
        if (owner == wrapped) {
            shouldRemove = true;
        } else if (owner != null) {
            // 明确归属他插件命令，绝不移除
            shouldRemove = false;
        } else {
            // 未知包装形态：仅在已确认从 knownCommands 移除本命令且 knownCommands 中已不存在同名键时清理
            shouldRemove = removedFromKnownCommands
                    && (knownCommands == null || safeGet(knownCommands, label) == null);
        }

        if (!shouldRemove) {
            return;
        }

        removeBrigadierChildByLabel(rootNode, label);
    }

    private void removeBrigadierChildByLabel(@NotNull Object parentNode, @NotNull String label) {
        // 1. 优先调用 Paper/Canvas 的 CommandNode#removeCommand(String)
        try {
            Method removeMethod = parentNode.getClass().getMethod("removeCommand", String.class);
            removeMethod.invoke(parentNode, label);
        } catch (NoSuchMethodException ignored) {
            // 原生 Brigadier（Spigot/旧版）无 removeCommand，继续走字段清理
        } catch (Throwable ex) {
            logger.warn("调用 Brigadier CommandNode#removeCommand('{}') 失败: {}", label, describeThrowable(ex));
        }

        // 2. 兜底清理 children / literals / arguments 三个映射表，彻底消除残留节点
        for (String fieldName : BRIGADIER_NODE_MAP_FIELDS) {
            Map<?, ?> map = getFieldMap(parentNode, fieldName);
            if (map != null && map.containsKey(label)) {
                try {
                    map.remove(label);
                } catch (Throwable ex) {
                    logger.warn("从 Brigadier CommandNode.{} 移除 '{}' 失败: {}",
                            fieldName, label, describeThrowable(ex));
                }
            }
        }
    }

    private void ensureVisibilityListenerRegistered() {
        if (visibilityListener != null) {
            return;
        }
        Server server = resolveServer();
        if (server == null || plugin == null || !plugin.isEnabled()) {
            return;
        }
        PluginManager pluginManager = server.getPluginManager();
        if (pluginManager == null) {
            return;
        }
        VisibilityListener listener = new VisibilityListener();
        try {
            pluginManager.registerEvents(listener, plugin);
            registerPaperBrigadierListener(pluginManager, listener);
            this.visibilityListener = listener;
        } catch (Throwable ex) {
            logger.debug("注册按玩家过滤命令树监听器失败: {}", describeThrowable(ex));
        }
    }

    @SuppressWarnings("unchecked")
    private void registerPaperBrigadierListener(@NotNull PluginManager pluginManager, @NotNull Listener listener) {
        try {
            final Class<?> rawEventClass = Class.forName(PAPER_SEND_COMMANDS_EVENT_CLASS);
            if (!Event.class.isAssignableFrom(rawEventClass)) {
                return;
            }
            Class<? extends Event> eventClass = (Class<? extends Event>) rawEventClass;
            EventExecutor executor = new EventExecutor() {
                @Override
                public void execute(@NotNull Listener ignored, @NotNull Event event) {
                    if (rawEventClass.isInstance(event)) {
                        handlePaperSendCommandsEvent(event);
                    }
                }
            };
            pluginManager.registerEvent(eventClass, listener, EventPriority.HIGH, executor, plugin, false);
        } catch (ClassNotFoundException ignored) {
            // 纯 Spigot 环境无 AsyncPlayerSendCommandsEvent，退回 PlayerCommandSendEvent + tabComplete
        } catch (Throwable ex) {
            logger.debug("注册 Paper AsyncPlayerSendCommandsEvent 监听失败，将退回 PlayerCommandSendEvent: {}",
                    describeThrowable(ex));
        }
    }

    private void unregisterVisibilityListener() {
        Listener listener = this.visibilityListener;
        if (listener == null) {
            return;
        }
        this.visibilityListener = null;
        try {
            HandlerList.unregisterAll(listener);
        } catch (Throwable ex) {
            logger.debug("注销按玩家过滤命令树监听器失败: {}", describeThrowable(ex));
        }
    }

    /**
     * 过滤 Bukkit {@link PlayerCommandSendEvent} 的顶层命令列表：
     * 玩家无权访问的托管命令及其别名不会下发注册到该玩家客户端。
     */
    void filterPlayerCommandSend(@NotNull Player player, @NotNull Collection<String> commands) {
        if (commands.isEmpty()) {
            return;
        }
        List<RegisteredCommand> snapshot;
        synchronized (this) {
            if (bukkitCommands.isEmpty()) {
                return;
            }
            snapshot = new ArrayList<RegisteredCommand>(bukkitCommands.values());
        }
        CommandMap commandMap = getCommandMap();
        Map<String, Command> knownCommands = commandMap != null ? getKnownCommands(commandMap) : null;
        for (RegisteredCommand record : snapshot) {
            if (record.wrapped.testPermissionSilent(player)) {
                continue;
            }
            for (String label : record.candidateLabels) {
                if (!commands.contains(label)) {
                    continue;
                }
                if (isLabelOwnedBy(label, record.wrapped, knownCommands)) {
                    commands.remove(label);
                }
            }
        }
    }

    private void handlePaperSendCommandsEvent(@NotNull Event event) {
        // 遵循 Paper 官方建议：忽略异步阶段，仅在同步阶段执行，确保权限/Predicate 与 CommandMap 访问安全且只执行一次
        if (event.isAsynchronous()) {
            return;
        }
        try {
            Object playerObj = invokeZeroArgMethod(event, "getPlayer");
            Object rootNode = invokeZeroArgMethod(event, "getCommandNode");
            if (playerObj instanceof Player && rootNode != null) {
                filterBrigadierRoot((Player) playerObj, rootNode);
            }
        } catch (Throwable ex) {
            logger.debug("过滤 Paper Brigadier 玩家命令树失败: {}", describeThrowable(ex));
        }
    }

    /**
     * 过滤 Paper / Folia / Canvas 下发给单个玩家的 Brigadier {@code RootCommandNode}：
     * <ul>
     *   <li>玩家无权使用根命令时，直接从该玩家的 Brigadier 根节点移除主命令及所有别名；</li>
     *   <li>玩家有权使用根命令时，把该玩家的命令子节点投影/裁剪为仅含其有权限访问的子命令树。</li>
     * </ul>
     */
    void filterBrigadierRoot(@NotNull Player player, @NotNull Object brigadierRoot) {
        List<RegisteredCommand> snapshot;
        synchronized (this) {
            if (bukkitCommands.isEmpty()) {
                return;
            }
            snapshot = new ArrayList<RegisteredCommand>(bukkitCommands.values());
        }
        CommandMap commandMap = getCommandMap();
        Map<String, Command> knownCommands = commandMap != null ? getKnownCommands(commandMap) : null;
        for (RegisteredCommand record : snapshot) {
            boolean rootAccessible = record.wrapped.testPermissionSilent(player);
            for (String label : record.candidateLabels) {
                Object brigChild = invokeOneArgMethod(brigadierRoot, "getChild", String.class, label);
                if (brigChild == null) {
                    continue;
                }
                Command brigOwner = extractBukkitCommandFromBrigadierNode(brigChild);
                if (brigOwner != null && brigOwner != record.wrapped) {
                    continue;
                }
                if (knownCommands != null) {
                    if (safeGet(knownCommands, label) != record.wrapped) {
                        continue;
                    }
                } else if (brigOwner != record.wrapped) {
                    continue;
                }

                if (!rootAccessible) {
                    removeBrigadierChildByLabel(brigadierRoot, label);
                    continue;
                }
                if (invokeZeroArgMethod(brigChild, "getRedirect") != null) {
                    continue;
                }
                filterOrProjectBrigadierSubcommands(player, record.wrapped.getRootNode(), brigChild);
            }
        }
    }

    private void filterOrProjectBrigadierSubcommands(
            @NotNull Player player,
            @NotNull CommandNode ylibNode,
            @NotNull Object brigNode
    ) {
        Map<?, ?> literals = getFieldMap(brigNode, "literals");
        Map<?, ?> arguments = getFieldMap(brigNode, "arguments");

        // 形态 1：Bukkit 默认 Brigadier 包装节点（无字面量子节点，仅挂单一贪婪 args 参数节点）
        if ((literals == null || literals.isEmpty()) && arguments != null && arguments.size() == 1) {
            if (!hasAnyLiteralChild(ylibNode) || !brigadierNodeFactory.isAvailable()) {
                return;
            }
            Object fallbackArgsNode = arguments.values().iterator().next();
            Object dummyCommand = invokeZeroArgMethod(brigNode, "getCommand");
            if (dummyCommand == null) {
                dummyCommand = invokeZeroArgMethod(fallbackArgsNode, "getCommand");
            }
            try {
                clearBrigadierNodeChildren(brigNode);
                populateBrigadierSubcommands(player, ylibNode, brigNode, fallbackArgsNode, dummyCommand);
            } catch (Throwable ex) {
                logger.debug("投影玩家 '{}' 命令 '{}' Brigadier 子命令树失败，回退默认 args 节点: {}",
                        player.getName(), ylibNode.getLiteral(), describeThrowable(ex));
                clearBrigadierNodeChildren(brigNode);
                brigadierNodeFactory.addChild(brigNode, fallbackArgsNode);
            }
            return;
        }

        // 形态 2：已包含字面量子节点的 Brigadier 树（直接按权限与 requirement 递归裁剪）
        if (literals != null && !literals.isEmpty()) {
            Map<String, CommandNode> ylibLiterals = indexLiteralChildren(ylibNode);
            List<Object> literalKeys = new ArrayList<Object>(literals.keySet());
            for (Object rawKey : literalKeys) {
                if (!(rawKey instanceof String)) {
                    continue;
                }
                String childName = (String) rawKey;
                CommandNode ylibChild = ylibLiterals.get(normalizeKey(childName));
                if (ylibChild == null) {
                    continue;
                }
                if (!CommandDispatcher.isAccessible(player, ylibChild)) {
                    removeBrigadierChildByLabel(brigNode, childName);
                } else {
                    Object nestedBrigChild = literals.get(childName);
                    if (nestedBrigChild != null) {
                        filterOrProjectBrigadierSubcommands(player, ylibChild, nestedBrigChild);
                    }
                }
            }
        }
    }

    private void populateBrigadierSubcommands(
            @NotNull Player player,
            @NotNull CommandNode ylibNode,
            @NotNull Object targetBrigNode,
            @Nullable Object fallbackArgsNode,
            @Nullable Object dummyCommand
    ) {
        boolean hasAccessibleArgChild = false;
        Set<String> emittedLiterals = new HashSet<String>();
        for (CommandNode child : ylibNode.getChildren()) {
            if (!CommandDispatcher.isAccessible(player, child)) {
                continue;
            }
            if (child.isArgument()) {
                hasAccessibleArgChild = true;
                continue;
            }
            if (!child.isLiteral()) {
                continue;
            }
            Object childCommand = child.getExecutor() != null ? dummyCommand : null;
            for (String name : collectLiteralNames(child)) {
                String lower = normalizeKey(name);
                if (lower.isEmpty() || !emittedLiterals.add(lower)) {
                    continue;
                }
                Object childBrigNode = brigadierNodeFactory.createLiteral(name, childCommand);
                if (childBrigNode == null) {
                    continue;
                }
                populateBrigadierSubcommands(player, child, childBrigNode, fallbackArgsNode, dummyCommand);
                brigadierNodeFactory.addChild(targetBrigNode, childBrigNode);
            }
        }
        if (hasAccessibleArgChild && fallbackArgsNode != null) {
            Object argsNameObj = invokeZeroArgMethod(fallbackArgsNode, "getName");
            String argsName = argsNameObj instanceof String ? (String) argsNameObj : null;
            if (argsName == null || invokeOneArgMethod(targetBrigNode, "getChild", String.class, argsName) == null) {
                brigadierNodeFactory.addChild(targetBrigNode, fallbackArgsNode);
            }
        }
    }

    private void clearBrigadierNodeChildren(@NotNull Object node) {
        for (String fieldName : BRIGADIER_NODE_MAP_FIELDS) {
            Map<?, ?> map = getFieldMap(node, fieldName);
            if (map != null) {
                map.clear();
            }
        }
    }

    private boolean isLabelOwnedBy(
            @NotNull String label,
            @NotNull WrappedCommand wrapped,
            @Nullable Map<String, Command> knownCommands
    ) {
        if (knownCommands == null) {
            return true;
        }
        return safeGet(knownCommands, label) == wrapped;
    }

    private static boolean hasAnyLiteralChild(@NotNull CommandNode node) {
        for (CommandNode child : node.getChildren()) {
            if (child.isLiteral()) {
                return true;
            }
        }
        return false;
    }

    @NotNull
    private static List<String> collectLiteralNames(@NotNull CommandNode literalNode) {
        List<String> names = new ArrayList<String>();
        if (literalNode.getLiteral() != null && !literalNode.getLiteral().trim().isEmpty()) {
            names.add(literalNode.getLiteral().trim());
        }
        List<String> aliases = literalNode.getAliases();
        if (aliases != null) {
            for (String alias : aliases) {
                if (alias != null && !alias.trim().isEmpty()) {
                    names.add(alias.trim());
                }
            }
        }
        return names;
    }

    @NotNull
    private static Map<String, CommandNode> indexLiteralChildren(@NotNull CommandNode node) {
        Map<String, CommandNode> map = new HashMap<String, CommandNode>();
        for (CommandNode child : node.getChildren()) {
            if (!child.isLiteral()) {
                continue;
            }
            for (String name : collectLiteralNames(child)) {
                String lower = normalizeKey(name);
                if (!lower.isEmpty() && !map.containsKey(lower)) {
                    map.put(lower, child);
                }
            }
        }
        return map;
    }

    private boolean hasKeyInBrigadierMaps(@NotNull Object rootNode, @NotNull String label) {
        for (String fieldName : BRIGADIER_NODE_MAP_FIELDS) {
            Map<?, ?> map = getFieldMap(rootNode, fieldName);
            if (map != null && map.containsKey(label)) {
                return true;
            }
        }
        return false;
    }

    @Nullable
    private Command extractBukkitCommandFromBrigadierNode(@NotNull Object node) {
        // 1. Paper BukkitCommandNode#getBukkitCommand()
        Object bukkitCmd = invokeZeroArgMethod(node, "getBukkitCommand");
        if (bukkitCmd instanceof Command) {
            return (Command) bukkitCmd;
        }
        // 2. Paper 解包后的 NMS CommandNode.wrappedCached -> BukkitCommandNode
        Object wrappedCached = getFieldValue(node, "wrappedCached");
        if (wrappedCached != null && wrappedCached != node) {
            Object cachedCmd = invokeZeroArgMethod(wrappedCached, "getBukkitCommand");
            if (cachedCmd instanceof Command) {
                return (Command) cachedCmd;
            }
        }
        // 3. BukkitCommandNode$BukkitBrigCommand / Spigot BukkitCommandWrapper 的 command 字段
        Object brigCommand = invokeZeroArgMethod(node, "getCommand");
        if (brigCommand != null) {
            Object inner = getFieldValue(brigCommand, "command");
            if (inner instanceof Command) {
                return (Command) inner;
            }
        }
        return null;
    }

    private void syncCommandsIfPlayersOnline(boolean recalculatePermissions) {
        if (commandMapOverride != null && serverOverride == null) {
            return;
        }
        Server server = resolveServer();
        if (server == null) {
            return;
        }
        Collection<? extends Player> online = server.getOnlinePlayers();
        if (online != null && !online.isEmpty()) {
            syncCommandsSafely(recalculatePermissions);
        }
    }

    private void syncCommandsSafely(final boolean recalculatePermissions) {
        if (commandMapOverride != null && serverOverride == null) {
            return;
        }
        final Server server = resolveServer();
        if (server == null) {
            return;
        }
        final UniversalScheduler scheduler = resolveScheduler();
        CommandMap commandMap = getCommandMap();
        final boolean forwardingMap = commandMap != null && isBrigadierForwardingMap(getKnownCommands(commandMap));

        if (scheduler != null && scheduler.isFolia()) {
            if (!plugin.isEnabled()) {
                if (scheduler.isGlobalTickThread()) {
                    runFoliaCommandSync(server, scheduler, forwardingMap, recalculatePermissions);
                } else {
                    logger.debug("插件已停用且不在全局线程，跳过异步命令树同步");
                }
                return;
            }
            if (recalculatePermissions) {
                pendingFoliaRecalc.set(true);
            }
            if (forwardingMap) {
                pendingFoliaForwarding.set(true);
            }
            if (pendingFoliaSync.compareAndSet(false, true)) {
                final Runnable coalescedSync = new Runnable() {
                    @Override
                    public void run() {
                        pendingFoliaSync.set(false);
                        boolean recalc = pendingFoliaRecalc.getAndSet(false);
                        boolean fwd = pendingFoliaForwarding.getAndSet(false);
                        runFoliaCommandSync(server, scheduler, fwd, recalc);
                    }
                };
                try {
                    // 延迟 1 tick 在下一全局 tick 合并执行，确保当前 tick 内所有批量注销/注册全部完成后再向区域线程推送，
                    // 彻底避免玩家区域线程遍历 NMS Brigadier root.children 时与全局线程并发修改触发 ConcurrentModificationException。
                    scheduler.runLater(plugin, coalescedSync, 1L);
                } catch (Throwable ex) {
                    pendingFoliaSync.set(false);
                    logger.warn("提交 Folia/Canvas 全局命令同步任务失败: {}", describeThrowable(ex));
                }
            }
            return;
        }

        final Runnable mainSync = new Runnable() {
            @Override
            public void run() {
                runNonFoliaCommandSync(server, recalculatePermissions);
            }
        };
        if (!isPrimaryThreadSafe(server) && scheduler != null && plugin.isEnabled()) {
            try {
                scheduler.runTask(plugin, mainSync);
                return;
            } catch (Throwable ex) {
                logger.warn("切回主线程同步命令树失败，将直接尝试同步: {}", describeThrowable(ex));
            }
        }
        mainSync.run();
    }

    private void runFoliaCommandSync(
            @NotNull Server server,
            @NotNull UniversalScheduler foliaScheduler,
            boolean forwardingMap,
            final boolean recalculatePermissions
    ) {
        boolean serverSynced = false;
        if (!forwardingMap) {
            serverSynced = tryInvokeServerSyncCommands(server);
        }

        List<Player> online = copyOnlinePlayers(server);
        if (online.isEmpty()) {
            return;
        }

        if (!plugin.isEnabled()) {
            // 插件停用期间（如 /plugman unload）无法向 EntityScheduler 提交插件任务，
            // 在全局线程直接调用 CraftServer#syncCommands()（其内部使用 NMS 无插件实体调度器）刷新在线玩家
            if (forwardingMap) {
                tryInvokeServerSyncCommands(server);
            }
            return;
        }

        if (forwardingMap || recalculatePermissions || !serverSynced) {
            for (final Player player : online) {
                try {
                    foliaScheduler.runTask(plugin, player, new Runnable() {
                        @Override
                        public void run() {
                            if (!player.isOnline()) {
                                return;
                            }
                            if (recalculatePermissions) {
                                invokePlayerRecalculatePermissions(player);
                            }
                            invokePlayerUpdateCommands(player, foliaScheduler, 2);
                        }
                    });
                } catch (Throwable ex) {
                    logger.warn("为玩家 '{}' 调度命令树刷新任务失败: {}",
                            player.getName(), describeThrowable(ex));
                }
            }
        }
    }

    private void runNonFoliaCommandSync(@NotNull Server server, boolean recalculatePermissions) {
        if (recalculatePermissions) {
            for (Player player : copyOnlinePlayers(server)) {
                invokePlayerRecalculatePermissions(player);
            }
        }
        if (tryInvokeServerSyncCommands(server)) {
            return;
        }
        for (Player player : copyOnlinePlayers(server)) {
            invokePlayerUpdateCommands(player, null, 0);
        }
    }

    private boolean tryInvokeServerSyncCommands(@NotNull Server server) {
        try {
            Method syncMethod = server.getClass().getMethod("syncCommands");
            syncMethod.invoke(server);
            return true;
        } catch (NoSuchMethodException ignored) {
            // 纯测试/旧服务端无 syncCommands，回退 Player#updateCommands
            return false;
        } catch (Throwable ex) {
            logger.warn("Server#syncCommands() 执行失败，回退逐玩家 Player#updateCommands(): {}",
                    describeThrowable(ex));
            return false;
        }
    }

    private void invokePlayerUpdateCommands(
            @NotNull final Player player,
            @Nullable final UniversalScheduler foliaScheduler,
            final int remainingRetries
    ) {
        try {
            player.updateCommands();
        } catch (Throwable ex) {
            if (isConcurrentModification(ex) && remainingRetries > 0
                    && foliaScheduler != null && plugin.isEnabled() && player.isOnline()) {
                try {
                    foliaScheduler.runLater(plugin, player, new Runnable() {
                        @Override
                        public void run() {
                            if (player.isOnline()) {
                                invokePlayerUpdateCommands(player, foliaScheduler, remainingRetries - 1);
                            }
                        }
                    }, 2L);
                    return;
                } catch (Throwable retryEx) {
                    logger.warn("重试刷新玩家 '{}' 客户端命令树失败: {}",
                            player.getName(), describeThrowable(retryEx));
                    return;
                }
            }
            logger.warn("刷新玩家 '{}' 客户端命令树失败: {}", player.getName(), describeThrowable(ex));
        }
    }

    private static boolean isConcurrentModification(@Nullable Throwable throwable) {
        Throwable cursor = throwable;
        int depth = 0;
        while (cursor != null && depth++ < 8) {
            if (cursor instanceof ConcurrentModificationException) {
                return true;
            }
            cursor = cursor.getCause();
        }
        return false;
    }

    private void invokePlayerRecalculatePermissions(@NotNull Player player) {
        try {
            player.recalculatePermissions();
        } catch (Throwable ex) {
            logger.warn("重算玩家 '{}' 权限失败: {}", player.getName(), describeThrowable(ex));
        }
    }

    private void recalculateOnlinePermissionsSafely() {
        if (commandMapOverride != null && serverOverride == null) {
            return;
        }
        final Server server = resolveServer();
        if (server == null) {
            return;
        }
        final List<Player> online = copyOnlinePlayers(server);
        if (online.isEmpty()) {
            return;
        }
        final UniversalScheduler scheduler = resolveScheduler();
        if (scheduler != null && scheduler.isFolia()) {
            if (!plugin.isEnabled()) {
                return;
            }
            for (final Player player : online) {
                try {
                    scheduler.runTask(plugin, player, new Runnable() {
                        @Override
                        public void run() {
                            if (player.isOnline()) {
                                invokePlayerRecalculatePermissions(player);
                            }
                        }
                    });
                } catch (Throwable ex) {
                    logger.warn("为玩家 '{}' 调度权限重算任务失败: {}",
                            player.getName(), describeThrowable(ex));
                }
            }
            return;
        }
        for (Player player : online) {
            invokePlayerRecalculatePermissions(player);
        }
    }

    @NotNull
    private static List<Player> copyOnlinePlayers(@NotNull Server server) {
        Collection<? extends Player> online = server.getOnlinePlayers();
        if (online == null || online.isEmpty()) {
            return Collections.emptyList();
        }
        return new ArrayList<Player>(online);
    }

    private static boolean isPrimaryThreadSafe(@NotNull Server server) {
        try {
            return server.isPrimaryThread();
        } catch (Throwable ignored) {
            return true;
        }
    }

    private boolean registerPermissionDefaults(@NotNull CommandNode root) {
        Server server = resolveServer();
        if (server == null || server.getPluginManager() == null) {
            return false;
        }
        Set<String> registered = new HashSet<String>();
        collectPermissionDefaults(server, root, registered);
        return !registered.isEmpty();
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
        if (target != null && !target.isEmpty() && (hasDefault || hasChildren)) {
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
                    registered.add(target);
                }
            } catch (Exception e) {
                logger.debug("注册权限默认值失败 {}: {}", target, e.getMessage());
            }
        }
        for (CommandNode child : node.getChildren()) {
            collectPermissionDefaults(server, child, registered);
        }
    }

    @Nullable
    private static Object invokeZeroArgMethod(@NotNull Object target, @NotNull String methodName) {
        try {
            Method method = target.getClass().getMethod(methodName);
            return method.invoke(target);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    @Nullable
    private static Object invokeOneArgMethod(
            @NotNull Object target,
            @NotNull String methodName,
            @NotNull Class<?> paramType,
            @Nullable Object arg
    ) {
        try {
            Method method = target.getClass().getMethod(methodName, paramType);
            return method.invoke(target, arg);
        } catch (ReflectiveOperationException ignored) {
            return null;
        }
    }

    @Nullable
    private static Object findZeroArgReturnByClassName(@NotNull Object target, @NotNull String expectedClassName) {
        for (Method method : target.getClass().getMethods()) {
            if (method.getParameterTypes().length == 0
                    && expectedClassName.equals(method.getReturnType().getName())) {
                try {
                    return method.invoke(target);
                } catch (Throwable ignored) {
                }
            }
        }
        return null;
    }

    @Nullable
    private static Object getFieldValue(@NotNull Object target, @NotNull String fieldName) {
        Class<?> clazz = target.getClass();
        while (clazz != null) {
            try {
                Field field = clazz.getDeclaredField(fieldName);
                field.setAccessible(true);
                return field.get(target);
            } catch (NoSuchFieldException ignored) {
                clazz = clazz.getSuperclass();
            } catch (Throwable ignored) {
                return null;
            }
        }
        return null;
    }

    @Nullable
    private static Map<?, ?> getFieldMap(@NotNull Object target, @NotNull String fieldName) {
        Object value = getFieldValue(target, fieldName);
        return value instanceof Map ? (Map<?, ?>) value : null;
    }

    @NotNull
    private static String describeThrowable(@Nullable Throwable ex) {
        if (ex == null) {
            return "unknown";
        }
        Throwable cause = ex instanceof InvocationTargetException && ex.getCause() != null
                ? ex.getCause()
                : ex;
        String msg = cause.getMessage();
        return msg == null || msg.isEmpty()
                ? cause.getClass().getSimpleName()
                : cause.getClass().getSimpleName() + ": " + msg;
    }

    private static String normalizeKey(@Nullable String name) {
        if (name == null) {
            return "";
        }
        return name.trim().toLowerCase(Locale.ROOT);
    }
}
