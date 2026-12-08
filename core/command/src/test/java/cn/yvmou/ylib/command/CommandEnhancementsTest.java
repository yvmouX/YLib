package cn.yvmou.ylib.command;

import cn.yvmou.ylib.command.annotation.AnnotationParser;
import cn.yvmou.ylib.command.annotation.Arg;
import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.annotation.Optional;
import cn.yvmou.ylib.command.annotation.SubCommand;
import cn.yvmou.ylib.command.args.Argument;
import cn.yvmou.ylib.command.tree.CommandNode;
import cn.yvmou.ylib.command.wrapped.WrappedCommand;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.command.CommandSender;
import org.bukkit.command.PluginIdentifiableCommand;
import org.bukkit.command.SimpleCommandMap;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.InOrder;

import java.io.File;
import java.lang.reflect.Field;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.AbstractMap;
import java.util.AbstractSet;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collection;
import java.util.Collections;
import java.util.HashMap;
import java.util.Iterator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class CommandEnhancementsTest {

    @TempDir
    Path tempDir;

    /** 暴露 SimpleCommandMap 内部 knownCommands 以便精确校验动态注销不留任何残留。 */
    private static final class TestCommandMap extends SimpleCommandMap {
        TestCommandMap(Server server) {
            super(server);
        }

        Map<String, org.bukkit.command.Command> known() {
            return this.knownCommands;
        }
    }

    @Command(name = "kick", aliases = {"k"}, description = "Kick a player")
    static final class KickCommand {
        String lastTarget;
        String lastReason;

        @SubCommand("")
        public void execute(
                CommandSender sender,
                @Arg("target") String target,
                @Arg(value = "reason", greedy = true) @Optional String reason
        ) {
            this.lastTarget = target;
            this.lastReason = reason;
        }
    }

    @Command(name = "badgreedy")
    static final class BadNonStringGreedyCommand {
        @SubCommand("")
        public void execute(CommandSender sender, @Arg(value = "count", greedy = true) int count) {
        }
    }

    @Command(name = "badorder")
    static final class BadNonTerminalGreedyCommand {
        @SubCommand("")
        public void execute(
                CommandSender sender,
                @Arg(value = "msg", greedy = true) String msg,
                @Arg("extra") String extra
        ) {
        }
    }

    @Test
    void greedyStringArgumentCapturesRemainingTokensAndRespectsLiterals() throws Exception {
        CommandDispatcher dispatcher = new CommandDispatcher();
        CommandSender sender = mock(CommandSender.class);
        AtomicReference<String> captured = new AtomicReference<String>();
        AtomicReference<Boolean> helpCalled = new AtomicReference<Boolean>(false);

        CommandNode root = CommandNode.literal("broadcast")
                .then(CommandNode.argument(Argument.greedyString("message")
                                .suggests((s, ctx, cur) -> Arrays.asList("hello", "world")))
                        .executes((s, ctx) -> captured.set(ctx.getRequired("message"))))
                .then(CommandNode.literal("help")
                        .executes((s, ctx) -> helpCalled.set(true)));

        // 精确字面量应优先于贪婪参数
        dispatcher.execute(root, sender, new String[]{"help"}, "broadcast");
        assertTrue(helpCalled.get());
        assertNull(captured.get());

        // 贪婪参数捕获剩余全部 token 并以空格拼接
        dispatcher.execute(root, sender, new String[]{"Server", "restarting", "in", "5", "minutes!"}, "broadcast");
        assertEquals("Server restarting in 5 minutes!", captured.get());

        // Tab 补全：首词包含字面量与贪婪参数建议，后续词由贪婪参数自定义补全接管
        List<String> firstCompletions = dispatcher.tabComplete(root, sender, new String[]{""});
        assertTrue(firstCompletions.contains("help"));
        assertTrue(firstCompletions.contains("hello"));

        List<String> secondCompletions = dispatcher.tabComplete(root, sender, new String[]{"hello", "w"});
        assertEquals(Arrays.asList("hello", "world"), secondCompletions);
    }

    @Test
    void annotationGreedyArgWithOptionalAndValidation() throws Exception {
        KickCommand cmd = new KickCommand();
        CommandNode root = AnnotationParser.parse(cmd);
        CommandDispatcher dispatcher = new CommandDispatcher();
        CommandSender sender = mock(CommandSender.class);

        // 带多词原因
        dispatcher.execute(root, sender, new String[]{"Steve", "griefing", "spawn", "area"}, "kick");
        assertEquals("Steve", cmd.lastTarget);
        assertEquals("griefing spawn area", cmd.lastReason);

        // 省略可选贪婪原因
        dispatcher.execute(root, sender, new String[]{"Alex"}, "kick");
        assertEquals("Alex", cmd.lastTarget);
        assertNull(cmd.lastReason);

        // 非 String 或非末尾的 greedy 参数应直接报错
        assertThrows(IllegalArgumentException.class, () -> AnnotationParser.parse(new BadNonStringGreedyCommand()));
        assertThrows(IllegalArgumentException.class, () -> AnnotationParser.parse(new BadNonTerminalGreedyCommand()));
    }

    @Test
    void dynamicUnregisterRemovesCommandAndAliasesWithoutTouchingOtherPlugins() {
        Server server = mock(Server.class);
        TestCommandMap commandMap = new TestCommandMap(server);
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("YEss");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        Logger logger = mock(Logger.class);

        // 预先在 CommandMap 注册一个来自其他插件且使用同名别名 "h" 的命令
        org.bukkit.command.Command foreignCommand = new org.bukkit.command.Command("foreignhome") {
            @Override
            public boolean execute(CommandSender sender, String commandLabel, String[] args) {
                return true;
            }
        };
        foreignCommand.setAliases(Collections.singletonList("h"));
        commandMap.register("OtherPlugin", foreignCommand);

        CommandManagerImpl manager = new CommandManagerImpl(plugin, logger, commandMap);

        CommandNode homeNode = CommandNode.literal("home")
                .aliases("h", "myhome")
                .description("Teleport home")
                .executes((s, ctx) -> {});
        CommandNode warpNode = CommandNode.literal("warp")
                .aliases("w")
                .executes((s, ctx) -> {});

        manager.register(homeNode);
        manager.register(warpNode);

        assertTrue(manager.isRegistered("home"));
        assertTrue(manager.isRegistered("warp"));
        assertTrue(commandMap.known().containsKey("home"));
        assertTrue(commandMap.known().containsKey("yess:home"));
        assertTrue(commandMap.known().containsKey("myhome"));
        assertTrue(commandMap.known().containsKey("yess:myhome"));
        assertTrue(commandMap.known().containsKey("yess:h"));
        // 原始 "h" 仍属于 OtherPlugin
        assertSame(foreignCommand, commandMap.known().get("h"));

        // 注销 home：必须清理 home / yess:home / myhome / yess:myhome / yess:h，绝不误删 OtherPlugin 的 "h"
        assertTrue(manager.unregisterCommand("HOME"));
        assertFalse(manager.isRegistered("home"));
        assertFalse(commandMap.known().containsKey("home"));
        assertFalse(commandMap.known().containsKey("yess:home"));
        assertFalse(commandMap.known().containsKey("myhome"));
        assertFalse(commandMap.known().containsKey("yess:myhome"));
        assertFalse(commandMap.known().containsKey("yess:h"));
        assertSame(foreignCommand, commandMap.known().get("h"));
        assertTrue(commandMap.known().containsKey("warp"));

        // 再次注销返回 false
        assertFalse(manager.unregisterCommand("home"));

        // unregisterAll 清理剩余 warp
        manager.unregisterAll();
        assertTrue(manager.getRegisteredCommands().isEmpty());
        assertFalse(commandMap.known().containsKey("warp"));
        assertFalse(commandMap.known().containsKey("yess:warp"));
        assertFalse(commandMap.known().containsKey("w"));
        assertSame(foreignCommand, commandMap.known().get("h"));
    }

    @Test
    void subcommandLiteralAliasesWorkInExecuteAndTabComplete() throws Exception {
        CommandDispatcher dispatcher = new CommandDispatcher();
        CommandSender sender = mock(CommandSender.class);
        AtomicReference<String> executed = new AtomicReference<String>();

        CommandNode root = CommandNode.literal("yess")
                .then(CommandNode.literal("version")
                        .aliases("ver", "v")
                        .executes((s, ctx) -> executed.set("version")))
                .then(CommandNode.literal("module")
                        .aliases("mod", "m")
                        .then(CommandNode.literal("list")
                                .aliases("ls")
                                .executes((s, ctx) -> executed.set("module:list")))
                        .then(CommandNode.literal("enable")
                                .executes((s, ctx) -> executed.set("module:enable"))));

        // 执行：主字面量与各级别名均可匹配
        dispatcher.execute(root, sender, new String[]{"ver"}, "yess");
        assertEquals("version", executed.get());

        dispatcher.execute(root, sender, new String[]{"mod", "ls"}, "yess");
        assertEquals("module:list", executed.get());

        dispatcher.execute(root, sender, new String[]{"m", "enable"}, "yess");
        assertEquals("module:enable", executed.get());

        // 补全：空输入仅列主子命令保持清爽；前缀输入匹配主名及对应别名；通过别名可进入下级子命令补全
        List<String> rootEmpty = dispatcher.tabComplete(root, sender, new String[]{""});
        assertEquals(Arrays.asList("version", "module"), rootEmpty);

        List<String> prefixM = dispatcher.tabComplete(root, sender, new String[]{"m"});
        assertTrue(prefixM.contains("module"));
        assertTrue(prefixM.contains("mod"));
        assertTrue(prefixM.contains("m"));

        List<String> viaModAlias = dispatcher.tabComplete(root, sender, new String[]{"mod", ""});
        assertEquals(Arrays.asList("list", "enable"), viaModAlias);

        List<String> viaShortAlias = dispatcher.tabComplete(root, sender, new String[]{"m", "l"});
        assertTrue(viaShortAlias.contains("list"));
        assertTrue(viaShortAlias.contains("ls"));
    }

    // ==================== Paper/Canvas BukkitBrigForwardingMap + Folia + Spigot Brigadier 回归测试 ====================

    /** 模拟 Paper 1.20.6+/Canvas 的 BukkitCommandNode。 */
    static final class FakeBukkitCommandNode {
        private final String name;
        private final org.bukkit.command.Command bukkitCommand;
        private final FakeBrigCommand brigCommand;

        FakeBukkitCommandNode(String name, org.bukkit.command.Command bukkitCommand) {
            this.name = name;
            this.bukkitCommand = bukkitCommand;
            this.brigCommand = new FakeBrigCommand(bukkitCommand);
        }

        public String getName() {
            return name;
        }

        public org.bukkit.command.Command getBukkitCommand() {
            return bukkitCommand;
        }

        public FakeBrigCommand getCommand() {
            return brigCommand;
        }
    }

    /** 模拟 BukkitBrigCommand / Spigot BukkitCommandWrapper（内部持有 command 字段）。 */
    static final class FakeBrigCommand {
        @SuppressWarnings("unused")
        private final org.bukkit.command.Command command;

        FakeBrigCommand(org.bukkit.command.Command command) {
            this.command = command;
        }
    }

    /** 模拟原生 Brigadier RootCommandNode（仅含 children/literals/arguments，无 removeCommand 方法）。 */
    static class FakeVanillaBrigadierRootNode {
        final Map<String, Object> children = new LinkedHashMap<String, Object>();
        final Map<String, Object> literals = new LinkedHashMap<String, Object>();
        final Map<String, Object> arguments = new LinkedHashMap<String, Object>();

        public Object getChild(String name) {
            return children.get(name);
        }

        void addLiteral(String name, Object node) {
            children.put(name, node);
            literals.put(name, node);
        }
    }

    /** 模拟 Paper/Canvas 修补后的 RootCommandNode（提供 removeCommand(String)）。 */
    static final class FakePaperBrigadierRootNode extends FakeVanillaBrigadierRootNode {
        public void removeCommand(String name) {
            children.remove(name);
            literals.remove(name);
            arguments.remove(name);
        }
    }

    static final class FakeBrigadierDispatcher {
        private final Object root;

        FakeBrigadierDispatcher(Object root) {
            this.root = root;
        }

        public Object getRoot() {
            return root;
        }
    }

    /** 模拟 Paper ApiMirrorRootNode（转发 getChild / removeCommand 到底层 NMS dispatcher）。 */
    static final class FakeApiMirrorRootNode {
        private final FakeBrigadierDispatcher nmsDispatcher;

        FakeApiMirrorRootNode(FakeBrigadierDispatcher nmsDispatcher) {
            this.nmsDispatcher = nmsDispatcher;
        }

        public FakeBrigadierDispatcher getDispatcher() {
            return nmsDispatcher;
        }

        public Object getChild(String name) {
            return ((FakePaperBrigadierRootNode) nmsDispatcher.getRoot()).getChild(name);
        }

        public void removeCommand(String name) {
            ((FakePaperBrigadierRootNode) nmsDispatcher.getRoot()).removeCommand(name);
        }
    }

    /**
     * 高度还原 Paper 1.20.6+/1.21+/Canvas 26.x 的 {@code BukkitBrigForwardingMap}：
     * <ul>
     *   <li>{@code entrySet().iterator()} 返回 {@code Stream#iterator()}，调用 {@code it.remove()} 恒抛 {@link UnsupportedOperationException}；</li>
     *   <li>{@code put}/{@code remove}/{@code get} 直接转发至 {@code ApiMirrorRootNode -> NMS RootCommandNode}。</li>
     * </ul>
     */
    static final class FakeBukkitBrigForwardingMap extends HashMap<String, org.bukkit.command.Command> {
        private final FakePaperBrigadierRootNode nmsRoot = new FakePaperBrigadierRootNode();
        private final FakeBrigadierDispatcher nmsDispatcher = new FakeBrigadierDispatcher(nmsRoot);
        private final FakeApiMirrorRootNode mirrorRoot = new FakeApiMirrorRootNode(nmsDispatcher);
        private final FakeBrigadierDispatcher apiDispatcher = new FakeBrigadierDispatcher(mirrorRoot);

        public FakeBrigadierDispatcher getDispatcher() {
            return apiDispatcher;
        }

        FakePaperBrigadierRootNode nmsRoot() {
            return nmsRoot;
        }

        @Override
        public org.bukkit.command.Command get(Object key) {
            if (!(key instanceof String)) {
                return null;
            }
            Object node = mirrorRoot.getChild((String) key);
            return node instanceof FakeBukkitCommandNode ? ((FakeBukkitCommandNode) node).getBukkitCommand() : null;
        }

        @Override
        public boolean containsKey(Object key) {
            return get(key) != null;
        }

        @Override
        public org.bukkit.command.Command put(String key, org.bukkit.command.Command value) {
            org.bukkit.command.Command old = get(key);
            mirrorRoot.removeCommand(key);
            nmsRoot.addLiteral(key, new FakeBukkitCommandNode(key, value));
            return old;
        }

        @Override
        public org.bukkit.command.Command remove(Object key) {
            if (!(key instanceof String)) {
                return null;
            }
            org.bukkit.command.Command old = get(key);
            if (old != null) {
                mirrorRoot.removeCommand((String) key);
            }
            return old;
        }

        @Override
        public int size() {
            return nmsRoot.children.size();
        }

        @Override
        public Set<Map.Entry<String, org.bukkit.command.Command>> entrySet() {
            return new AbstractSet<Map.Entry<String, org.bukkit.command.Command>>() {
                @Override
                public Iterator<Map.Entry<String, org.bukkit.command.Command>> iterator() {
                    // 精确复刻 BukkitBrigForwardingMap$EntrySet#iterator(): entryStream().iterator()，
                    // 该迭代器不支持 remove()，调用即抛 UnsupportedOperationException("remove")
                    return nmsRoot.children.entrySet().stream()
                            .map(e -> (Map.Entry<String, org.bukkit.command.Command>) new AbstractMap.SimpleEntry<String, org.bukkit.command.Command>(
                                    e.getKey(),
                                    ((FakeBukkitCommandNode) e.getValue()).getBukkitCommand()
                            ))
                            .iterator();
                }

                @Override
                public int size() {
                    return nmsRoot.children.size();
                }
            };
        }
    }

    /** 模拟 Paper/Canvas CraftCommandMap（backing knownCommands 为 BukkitBrigForwardingMap）。 */
    static final class FakePaperCommandMap extends SimpleCommandMap {
        private final FakeBukkitBrigForwardingMap forwardingMap;

        FakePaperCommandMap(Server server, FakeBukkitBrigForwardingMap forwardingMap) {
            super(server);
            this.forwardingMap = forwardingMap;
            try {
                Field field = SimpleCommandMap.class.getDeclaredField("knownCommands");
                field.setAccessible(true);
                field.set(this, forwardingMap);
            } catch (Exception e) {
                throw new RuntimeException(e);
            }
        }

        public Map<String, org.bukkit.command.Command> getKnownCommands() {
            return forwardingMap;
        }
    }

    /** 模拟 Spigot CraftServer（暴露 getServer().getCommands().getDispatcher() 与 syncCommands()）。 */
    interface FakeCraftServer extends Server {
        FakeMinecraftServer getServer();

        void syncCommands();
    }

    static final class FakeMinecraftServer {
        private final FakeNmsCommands commands;

        FakeMinecraftServer(FakeNmsCommands commands) {
            this.commands = commands;
        }

        public FakeNmsCommands getCommands() {
            return commands;
        }
    }

    static final class FakeNmsCommands {
        private final FakeBrigadierDispatcher dispatcher;

        FakeNmsCommands(FakeBrigadierDispatcher dispatcher) {
            this.dispatcher = dispatcher;
        }

        public FakeBrigadierDispatcher getDispatcher() {
            return dispatcher;
        }
    }

    /** 捕获 Folia/Canvas 全局调度与逐实体调度的测试调度器。 */
    static final class RecordingFoliaScheduler implements UniversalScheduler {
        boolean globalTickThread = false;
        final List<Runnable> globalTasks = new ArrayList<Runnable>();
        final Map<Entity, List<Runnable>> entityTasks = new LinkedHashMap<Entity, List<Runnable>>();

        void drainAll() {
            globalTickThread = true;
            try {
                while (!globalTasks.isEmpty()) {
                    List<Runnable> batch = new ArrayList<Runnable>(globalTasks);
                    globalTasks.clear();
                    for (Runnable task : batch) {
                        task.run();
                    }
                }
            } finally {
                globalTickThread = false;
            }
            while (true) {
                boolean ranAny = false;
                for (List<Runnable> tasks : new ArrayList<List<Runnable>>(entityTasks.values())) {
                    if (tasks.isEmpty()) {
                        continue;
                    }
                    ranAny = true;
                    List<Runnable> copy = new ArrayList<Runnable>(tasks);
                    tasks.clear();
                    for (Runnable task : copy) {
                        task.run();
                    }
                }
                if (!ranAny) {
                    break;
                }
            }
        }

        @Override
        public boolean isFolia() {
            return true;
        }

        @Override
        public boolean isGlobalTickThread() {
            return globalTickThread;
        }

        @Override
        public boolean isOwnedByCurrentRegion(Location location) {
            return false;
        }

        @Override
        public boolean isOwnedByCurrentRegion(World world, int chunkX, int chunkZ) {
            return false;
        }

        @Override
        public UniversalTask runTask(Runnable runnable) {
            globalTasks.add(runnable);
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTask(Plugin plugin, Runnable runnable) {
            globalTasks.add(runnable);
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTask(Location location, Runnable runnable) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTask(Plugin plugin, Location location, Runnable runnable) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTask(Entity entity, Runnable runnable) {
            return runTask(null, entity, runnable);
        }

        @Override
        public UniversalTask runTask(Plugin plugin, Entity entity, Runnable runnable) {
            List<Runnable> list = entityTasks.get(entity);
            if (list == null) {
                list = new ArrayList<Runnable>();
                entityTasks.put(entity, list);
            }
            list.add(runnable);
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runLater(Runnable runnable, long delay) {
            return runTask(runnable);
        }

        @Override
        public UniversalTask runLater(Plugin plugin, Runnable runnable, long delay) {
            return runTask(plugin, runnable);
        }

        @Override
        public UniversalTask runLater(Location location, Runnable runnable, long delay) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runLater(Plugin plugin, Location location, Runnable runnable, long delay) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runLater(Entity entity, Runnable runnable, long delay) {
            return runTask(entity, runnable);
        }

        @Override
        public UniversalTask runLater(Plugin plugin, Entity entity, Runnable runnable, long delay) {
            return runTask(plugin, entity, runnable);
        }

        @Override
        public UniversalTask runTimer(Runnable runnable, long delay, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTimer(Plugin plugin, Runnable runnable, long delay, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTimer(Location location, Runnable runnable, long delay, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTimer(Plugin plugin, Location location, Runnable runnable, long delay, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTimer(Entity entity, Runnable runnable, long delay, Runnable retired, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTimer(Plugin plugin, Entity entity, Runnable runnable, long delay, Runnable retired, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runAsync(Runnable runnable) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runAsync(Plugin plugin, Runnable runnable) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runLaterAsync(Runnable runnable, long delay) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runLaterAsync(Plugin plugin, Runnable runnable, long delay) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTimerAsync(Runnable runnable, long delay, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public UniversalTask runTimerAsync(Plugin plugin, Runnable runnable, long delay, long period) {
            return mock(UniversalTask.class);
        }

        @Override
        public void cancelAllTasks(Plugin plugin) {
        }

        @Override
        public void cancelTask(UniversalTask task) {
        }

        @Override
        public CompletableFuture<Boolean> teleportAsync(Entity entity, Location location) {
            return CompletableFuture.completedFuture(Boolean.TRUE);
        }
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void paperCanvasForwardingMapUnregisterCleansBrigadierAndSyncsPlayersOnFolia() {
        Server server = mock(Server.class);
        PluginManager pluginManager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(pluginManager);

        Player alice = mock(Player.class);
        Player bob = mock(Player.class);
        when(alice.isOnline()).thenReturn(true);
        when(bob.isOnline()).thenReturn(true);
        when(alice.getName()).thenReturn("Alice");
        when(bob.getName()).thenReturn("Bob");
        when(server.getOnlinePlayers()).thenReturn((Collection) Arrays.asList(alice, bob));

        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("YEss");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        Logger logger = mock(Logger.class);

        FakeBukkitBrigForwardingMap forwardingMap = new FakeBukkitBrigForwardingMap();
        FakePaperCommandMap commandMap = new FakePaperCommandMap(server, forwardingMap);
        RecordingFoliaScheduler scheduler = new RecordingFoliaScheduler();

        // 证明 entrySet().iterator().remove() 在模拟的 BukkitBrigForwardingMap 上确实会抛 UnsupportedOperationException
        CommandManagerImpl manager = new CommandManagerImpl(plugin, logger, commandMap, server, scheduler);

        CommandNode spawnNode = CommandNode.literal("spawn")
                .aliases("sp", "lobby")
                .permission("yess.spawn.use")
                .permissionDefault("true")
                .description("Teleport to spawn")
                .executes((s, ctx) -> {});

        manager.register(spawnNode);

        // 注册后：全部裸名与命名空间名均在 forwardingMap 与 NMS Brigadier root 中
        List<String> expectedKeys = Arrays.asList("spawn", "yess:spawn", "sp", "yess:sp", "lobby", "yess:lobby");
        for (String key : expectedKeys) {
            assertTrue(forwardingMap.containsKey(key), "Expected key in forwardingMap: " + key);
            assertNotNull(forwardingMap.nmsRoot().children.get(key), "Expected key in Brigadier children: " + key);
            assertNotNull(forwardingMap.nmsRoot().literals.get(key), "Expected key in Brigadier literals: " + key);
        }
        WrappedCommand registeredWrapped = (WrappedCommand) forwardingMap.get("spawn");
        assertNotNull(registeredWrapped);
        assertTrue(registeredWrapped.isActive());

        // 注册后应在全局线程调度，再分派到每个在线玩家的实体线程先重算权限再刷新客户端命令树
        assertEquals(1, scheduler.globalTasks.size());
        verify(alice, never()).recalculatePermissions();
        verify(alice, never()).updateCommands();
        scheduler.drainAll();

        InOrder aliceOrder = inOrder(alice);
        aliceOrder.verify(alice).recalculatePermissions();
        aliceOrder.verify(alice).updateCommands();
        InOrder bobOrder = inOrder(bob);
        bobOrder.verify(bob).recalculatePermissions();
        bobOrder.verify(bob).updateCommands();
        verify(pluginManager).addPermission(any(Permission.class));

        // 关键验证：注销命令绝不能触发 UnsupportedOperationException，且必须从 forwardingMap 与 Brigadier 彻底删除
        assertTrue(manager.unregisterCommand("spawn"));
        assertFalse(manager.isRegistered("spawn"));
        assertFalse(registeredWrapped.isActive());
        assertFalse(registeredWrapped.testPermissionSilent(alice));
        assertFalse(registeredWrapped.execute(alice, "spawn", new String[0]));
        assertTrue(registeredWrapped.tabComplete(alice, "spawn", new String[]{""}).isEmpty());

        for (String key : expectedKeys) {
            assertFalse(forwardingMap.containsKey(key), "Key leaked in forwardingMap: " + key);
            assertNull(forwardingMap.nmsRoot().children.get(key), "Key leaked in Brigadier children: " + key);
            assertNull(forwardingMap.nmsRoot().literals.get(key), "Key leaked in Brigadier literals: " + key);
            assertNull(forwardingMap.nmsRoot().arguments.get(key), "Key leaked in Brigadier arguments: " + key);
        }

        // 注销后同样通过 Folia 全局线程 -> 逐玩家实体线程触发 Player#updateCommands()
        assertEquals(1, scheduler.globalTasks.size());
        scheduler.drainAll();
        verify(alice, times(2)).updateCommands();
        verify(bob, times(2)).updateCommands();
        verify(logger, never()).warn(anyString(), any());
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void nonForwardingSpigotBrigadierCleanupAndSyncFallback() {
        FakeVanillaBrigadierRootNode nmsRoot = new FakeVanillaBrigadierRootNode();
        FakeBrigadierDispatcher brigDispatcher = new FakeBrigadierDispatcher(nmsRoot);
        FakeMinecraftServer mcServer = new FakeMinecraftServer(new FakeNmsCommands(brigDispatcher));

        FakeCraftServer server = mock(FakeCraftServer.class);
        when(server.getServer()).thenReturn(mcServer);
        when(server.isPrimaryThread()).thenReturn(true);

        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getName()).thenReturn("Steve");
        when(server.getOnlinePlayers()).thenReturn((Collection) Collections.singletonList(player));

        TestCommandMap commandMap = new TestCommandMap(server);
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("YEss");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        Logger logger = mock(Logger.class);

        // 预置他插件命令（spawn）与原版命令（tp）到 Brigadier root
        org.bukkit.command.Command foreignSpawn = new org.bukkit.command.Command("spawn") {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                return true;
            }
        };
        commandMap.register("HuskHomes", foreignSpawn);
        nmsRoot.addLiteral("spawn", new FakeBukkitCommandNode("spawn", foreignSpawn));
        nmsRoot.addLiteral("tp", new Object()); // 原版 Brigadier 节点（无 BukkitCommand）

        CommandManagerImpl manager = new CommandManagerImpl(plugin, logger, commandMap, server, null);
        CommandNode homeNode = CommandNode.literal("home")
                .aliases("h")
                .executes((s, ctx) -> {});
        manager.register(homeNode);

        org.bukkit.command.Command wrappedHome = commandMap.known().get("home");
        assertNotNull(wrappedHome);
        // 模拟旧版 Spigot/Paper：syncCommands() 把命令复制进了独立的 Brigadier 树（含 children/literals/arguments）
        for (String key : Arrays.asList("home", "yess:home", "h", "yess:h")) {
            FakeBukkitCommandNode node = new FakeBukkitCommandNode(key, wrappedHome);
            nmsRoot.children.put(key, node);
            nmsRoot.literals.put(key, node);
            nmsRoot.arguments.put(key, node);
        }

        // 注册时在非 Folia 服务端应调用 Server#syncCommands()
        verify(server, times(1)).syncCommands();

        // 模拟 syncCommands() 抛出异常时，验证记录告警并降级到 Player#updateCommands()
        doThrow(new RuntimeException("sync boom")).when(server).syncCommands();

        assertTrue(manager.unregisterCommand("home"));

        for (String key : Arrays.asList("home", "yess:home", "h", "yess:h")) {
            assertFalse(commandMap.known().containsKey(key), "Leaked in knownCommands: " + key);
            assertFalse(nmsRoot.children.containsKey(key), "Leaked in Brigadier children: " + key);
            assertFalse(nmsRoot.literals.containsKey(key), "Leaked in Brigadier literals: " + key);
            assertFalse(nmsRoot.arguments.containsKey(key), "Leaked in Brigadier arguments: " + key);
        }

        // 他插件与原版命令在 CommandMap 和 Brigadier 中均完好无损
        assertSame(foreignSpawn, commandMap.known().get("spawn"));
        assertTrue(nmsRoot.children.containsKey("spawn"));
        assertTrue(nmsRoot.children.containsKey("tp"));

        // syncCommands 抛错后应降级调用 player.updateCommands() 并记录告警
        verify(player, times(1)).updateCommands();
        verify(logger, atLeastOnce()).warn(contains("Server#syncCommands()"), any());
    }

    /** 实现 PluginIdentifiableCommand 的外部命令，用于测试原命令还原与停用插件防复活。 */
    static final class ForeignPluginCommand extends org.bukkit.command.Command implements PluginIdentifiableCommand {
        private final Plugin owner;

        ForeignPluginCommand(String name, Plugin owner) {
            super(name);
            this.owner = owner;
        }

        @Override
        public boolean execute(CommandSender sender, String commandLabel, String[] args) {
            return true;
        }

        @Override
        public Plugin getPlugin() {
            return owner;
        }
    }

    @Test
    void foreignCommandPreservedAndOverwrittenForeignCommandRestoredOnUnregister() {
        Server server = mock(Server.class);
        FakeBukkitBrigForwardingMap forwardingMap = new FakeBukkitBrigForwardingMap();
        FakePaperCommandMap commandMap = new FakePaperCommandMap(server, forwardingMap);

        Plugin yessPlugin = mock(Plugin.class);
        when(yessPlugin.getName()).thenReturn("YEss");
        when(yessPlugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(yessPlugin.isEnabled()).thenReturn(true);

        Plugin huskHomesPlugin = mock(Plugin.class);
        when(huskHomesPlugin.isEnabled()).thenReturn(true);

        Plugin disabledOtherPlugin = mock(Plugin.class);
        AtomicBoolean otherEnabled = new AtomicBoolean(true);
        when(disabledOtherPlugin.isEnabled()).thenAnswer(inv -> otherEnabled.get());

        Logger logger = mock(Logger.class);

        // 1. 他插件主命令 spawn（不可覆盖）：YEss 注册 spawn 仅占 yess:spawn，注销后绝不破坏原 spawn
        ForeignPluginCommand huskSpawn = new ForeignPluginCommand("spawn", huskHomesPlugin);
        commandMap.register("huskhomes", huskSpawn);

        // 2. 他插件别名 tp（SimpleCommandMap 允许其他插件主命令覆盖别名，与 Vanilla/Paper Brigadier 覆盖效果一致）
        ForeignPluginCommand otherWarp = new ForeignPluginCommand("otherwarp", huskHomesPlugin);
        otherWarp.setAliases(Collections.singletonList("tp"));
        commandMap.register("huskhomes", otherWarp);
        assertSame(otherWarp, forwardingMap.get("tp"));

        // 3. 另一插件别名 fly，但稍后该插件被停用：YEss 注销 fly 时不应复活已停用插件的命令
        ForeignPluginCommand dyingPluginCmd = new ForeignPluginCommand("dyingcmd", disabledOtherPlugin);
        dyingPluginCmd.setAliases(Collections.singletonList("fly"));
        commandMap.register("dyingplugin", dyingPluginCmd);
        assertSame(dyingPluginCmd, forwardingMap.get("fly"));

        CommandManagerImpl manager = new CommandManagerImpl(yessPlugin, logger, commandMap);

        manager.register(CommandNode.literal("spawn").executes((s, ctx) -> {}));
        manager.register(CommandNode.literal("tp").executes((s, ctx) -> {}));
        manager.register(CommandNode.literal("fly").executes((s, ctx) -> {}));

        // 校验注册态：spawn 保持 HuskHomes；yess:spawn 为 YEss；tp 与 fly 已被 YEss 覆盖
        assertSame(huskSpawn, forwardingMap.get("spawn"));
        assertTrue(forwardingMap.get("yess:spawn") instanceof WrappedCommand);
        assertTrue(forwardingMap.get("tp") instanceof WrappedCommand);
        assertTrue(forwardingMap.get("fly") instanceof WrappedCommand);

        // 模拟 dyingplugin 随后被停用
        otherEnabled.set(false);

        // 注销 spawn：yess:spawn 移除，HuskHomes 的 spawn 完好
        assertTrue(manager.unregisterCommand("spawn"));
        assertFalse(forwardingMap.containsKey("yess:spawn"));
        assertSame(huskSpawn, forwardingMap.get("spawn"));

        // 注销 tp：yess:tp 移除，原本被覆盖的 otherWarp("tp") 安全还原
        assertTrue(manager.unregisterCommand("tp"));
        assertFalse(forwardingMap.containsKey("yess:tp"));
        assertSame(otherWarp, forwardingMap.get("tp"));

        // 注销 fly：原插件已停用，fly 与 yess:fly 彻底移除（不复活停用插件）
        assertTrue(manager.unregisterCommand("fly"));
        assertFalse(forwardingMap.containsKey("yess:fly"));
        assertFalse(forwardingMap.containsKey("fly"));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void reloadDisabledCommandInCommandsYmlUnregistersCleanlyOnForwardingMap() throws Exception {
        Server server = mock(Server.class);
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getName()).thenReturn("Alex");
        when(server.getOnlinePlayers()).thenReturn((Collection) Collections.singletonList(player));

        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("YEss");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        Logger logger = mock(Logger.class);

        FakeBukkitBrigForwardingMap forwardingMap = new FakeBukkitBrigForwardingMap();
        FakePaperCommandMap commandMap = new FakePaperCommandMap(server, forwardingMap);
        RecordingFoliaScheduler scheduler = new RecordingFoliaScheduler();

        CommandManagerImpl manager = new CommandManagerImpl(plugin, logger, commandMap, server, scheduler);
        manager.register(CommandNode.literal("hat").aliases("head").executes((s, ctx) -> {}));
        scheduler.drainAll();

        assertTrue(forwardingMap.containsKey("hat"));
        assertTrue(forwardingMap.containsKey("yess:hat"));
        assertTrue(forwardingMap.containsKey("head"));
        assertTrue(forwardingMap.containsKey("yess:head"));

        // 在 commands.yml 中禁用 hat，再调用 reload()
        File commandsYml = new File(tempDir.toFile(), "commands.yml");
        String content = new String(Files.readAllBytes(commandsYml.toPath()), StandardCharsets.UTF_8);
        String disabledContent = content.replace("enabled: true", "enabled: false");
        Files.write(commandsYml.toPath(), disabledContent.getBytes(StandardCharsets.UTF_8));

        manager.reload();
        scheduler.drainAll();

        assertFalse(forwardingMap.containsKey("hat"));
        assertFalse(forwardingMap.containsKey("yess:hat"));
        assertFalse(forwardingMap.containsKey("head"));
        assertFalse(forwardingMap.containsKey("yess:head"));
        verify(player, times(2)).updateCommands();
    }

    @Command(name = "advancements", aliases = {"adv"})
    static final class AliasedSubcommandExample {
        String lastAction;

        @SubCommand(value = "list", aliases = {"ls", "l"}, description = "List entries")
        public void list(CommandSender sender) {
            lastAction = "list";
        }

        @SubCommand(value = "internal", hidden = true, description = "Internal callback")
        public void internal(CommandSender sender) {
            lastAction = "internal";
        }
    }

    @Test
    void annotationSubcommandAliasesExecuteAndTabComplete() throws Exception {
        AliasedSubcommandExample cmd = new AliasedSubcommandExample();
        CommandNode root = AnnotationParser.parse(cmd);
        CommandDispatcher dispatcher = new CommandDispatcher();
        CommandSender sender = mock(CommandSender.class);

        dispatcher.execute(root, sender, new String[]{"ls"}, "adv");
        assertEquals("list", cmd.lastAction);

        dispatcher.execute(root, sender, new String[]{"l"}, "adv");
        assertEquals("list", cmd.lastAction);

        List<String> completions = dispatcher.tabComplete(root, sender, new String[]{"l"});
        assertTrue(completions.contains("list"));
        assertTrue(completions.contains("ls"));
        assertTrue(completions.contains("l"));
    }

    /** 模拟 Brigadier 节点，用于单元测试 Shape 1（贪婪 args 投影）与 Shape 2（字面量裁剪）。 */
    static final class FakeBrigNode {
        final String name;
        final Object command;
        final boolean argument;
        final Map<String, FakeBrigNode> children = new LinkedHashMap<String, FakeBrigNode>();
        final Map<String, FakeBrigNode> literals = new LinkedHashMap<String, FakeBrigNode>();
        final Map<String, FakeBrigNode> arguments = new LinkedHashMap<String, FakeBrigNode>();

        FakeBrigNode(String name, Object command, boolean argument) {
            this.name = name;
            this.command = command;
            this.argument = argument;
        }

        public String getName() {
            return name;
        }

        public Object getCommand() {
            return command;
        }

        public Object getRedirect() {
            return null;
        }

        public FakeBrigNode getChild(String key) {
            return children.get(key);
        }

        public void addChild(FakeBrigNode child) {
            children.put(child.name, child);
            if (child.argument) {
                arguments.put(child.name, child);
            } else {
                literals.put(child.name, child);
            }
        }

        public void removeCommand(String key) {
            children.remove(key);
            literals.remove(key);
            arguments.remove(key);
        }
    }

    static final class FakeBrigNodeFactory implements CommandManagerImpl.BrigadierNodeFactory {
        @Override
        public boolean isAvailable() {
            return true;
        }

        @Override
        public Object createLiteral(String name, Object command) {
            return new FakeBrigNode(name, command, false);
        }

        @Override
        public boolean addChild(Object parent, Object child) {
            if (parent instanceof FakeBrigNode && child instanceof FakeBrigNode) {
                ((FakeBrigNode) parent).addChild((FakeBrigNode) child);
                return true;
            }
            return false;
        }
    }

    @Test
    void wrappedCommandTestPermissionSilentChecksPermissionRequirementEnabledAndChildren() {
        CommandDispatcher dispatcher = new CommandDispatcher();
        Logger logger = mock(Logger.class);

        // 1. 仅 requirement（无字符串 permission）
        CommandNode reqRoot = CommandNode.literal("guideadmin")
                .requires(s -> s.hasPermission("kite.manage"))
                .executes((s, ctx) -> {});
        WrappedCommand reqWrapped = new WrappedCommand("guideadmin", reqRoot, dispatcher, logger);

        Player normalPlayer = mock(Player.class);
        Player kiteAdmin = mock(Player.class);
        when(kiteAdmin.hasPermission("kite.manage")).thenReturn(true);

        assertFalse(reqWrapped.testPermissionSilent(normalPlayer));
        assertTrue(reqWrapped.tabComplete(normalPlayer, "guideadmin", new String[]{""}).isEmpty());
        assertTrue(reqWrapped.testPermissionSilent(kiteAdmin));

        // 2. 无根权限且无根执行器，仅含需要权限的子命令：无任何可达子命令时根命令也不可见
        CommandNode groupOnlyRoot = CommandNode.literal("pqadmin")
                .then(CommandNode.literal("editor")
                        .permission("playerquest.admin.editor")
                        .executes((s, ctx) -> {}))
                .then(CommandNode.literal("reload")
                        .permission("playerquest.admin.reload")
                        .executes((s, ctx) -> {}));
        WrappedCommand groupWrapped = new WrappedCommand("pqadmin", groupOnlyRoot, dispatcher, logger);

        Player editorAdmin = mock(Player.class);
        when(editorAdmin.hasPermission("playerquest.admin.editor")).thenReturn(true);

        assertFalse(groupWrapped.testPermissionSilent(normalPlayer));
        assertTrue(groupWrapped.testPermissionSilent(editorAdmin));
        assertEquals(Collections.singletonList("editor"),
                groupWrapped.tabComplete(editorAdmin, "pqadmin", new String[]{""}));

        // 3. 节点被禁用时不可见且不可执行
        reqRoot.enabled(false);
        assertFalse(reqWrapped.testPermissionSilent(kiteAdmin));
        assertFalse(reqWrapped.execute(kiteAdmin, "guideadmin", new String[0]));
        assertTrue(reqWrapped.tabComplete(kiteAdmin, "guideadmin", new String[]{""}).isEmpty());
    }

    @Test
    void playerCommandSendEventFiltersUnauthorizedCommandsAndPreservesForeignCommands() {
        Server server = mock(Server.class);
        PluginManager pluginManager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(pluginManager);

        TestCommandMap commandMap = new TestCommandMap(server);
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("PlayerQuest");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        Logger logger = mock(Logger.class);

        org.bukkit.command.Command foreignSpawn = new org.bukkit.command.Command("spawn") {
            @Override
            public boolean execute(CommandSender sender, String label, String[] args) {
                return true;
            }
        };
        commandMap.register("HuskHomes", foreignSpawn);

        CommandManagerImpl manager = new CommandManagerImpl(plugin, logger, commandMap, server, null);
        manager.register(CommandNode.literal("playerquest")
                .aliases("pq")
                .permission("playerquest.use")
                .executes((s, ctx) -> {}));
        manager.register(CommandNode.literal("pqadmin")
                .then(CommandNode.literal("editor")
                        .permission("playerquest.admin.editor")
                        .executes((s, ctx) -> {})));

        verify(pluginManager, times(1)).registerEvents(any(), eq(plugin));

        // 拥有 playerquest.use 但无管理权限的玩家：保留 pq，隐藏 pqadmin，不动 spawn
        Player normalPlayer = mock(Player.class);
        when(normalPlayer.hasPermission("playerquest.use")).thenReturn(true);
        Set<String> normalCommands = new LinkedHashSet<String>(Arrays.asList(
                "spawn", "playerquest", "pq", "playerquest:playerquest", "playerquest:pq",
                "pqadmin", "playerquest:pqadmin"
        ));
        manager.filterPlayerCommandSend(normalPlayer, normalCommands);
        assertTrue(normalCommands.contains("spawn"));
        assertTrue(normalCommands.contains("playerquest"));
        assertTrue(normalCommands.contains("pq"));
        assertFalse(normalCommands.contains("pqadmin"));
        assertFalse(normalCommands.contains("playerquest:pqadmin"));

        // 连 playerquest.use 也被剥夺的玩家：pq 与 pqadmin 全部隐藏，foreign spawn 保持不变
        Player revokedPlayer = mock(Player.class);
        Set<String> revokedCommands = new LinkedHashSet<String>(Arrays.asList(
                "spawn", "playerquest", "pq", "playerquest:playerquest", "playerquest:pq",
                "pqadmin", "playerquest:pqadmin"
        ));
        manager.filterPlayerCommandSend(revokedPlayer, revokedCommands);
        assertEquals(Collections.singleton("spawn"), revokedCommands);
    }

    @Test
    void brigadierFilteringProjectsPermittedSubcommandsAndPrunesUnauthorizedNodes() {
        Server server = mock(Server.class);
        TestCommandMap commandMap = new TestCommandMap(server);
        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("PlayerQuest");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        Logger logger = mock(Logger.class);

        CommandManagerImpl manager = new CommandManagerImpl(
                plugin, logger, commandMap, server, null, new FakeBrigNodeFactory()
        );
        manager.register(CommandNode.literal("playerquest")
                .aliases("pq")
                .permission("playerquest.use")
                .executes((s, ctx) -> {})
                .then(CommandNode.literal("list")
                        .executes((s, ctx) -> {})
                        .then(CommandNode.argument(Argument.string("category").optional())
                                .executes((s, ctx) -> {})))
                .then(CommandNode.literal("daily")
                        .executes((s, ctx) -> {}))
                .then(CommandNode.literal("stop")
                        .aliases("skip")
                        .executes((s, ctx) -> {}))
                .then(CommandNode.literal("editor")
                        .permission("playerquest.admin.editor")
                        .executes((s, ctx) -> {}))
                .then(CommandNode.literal("area")
                        .permission("playerquest.admin.area")
                        .then(CommandNode.literal("list").executes((s, ctx) -> {}))
                        .then(CommandNode.literal("delete")
                                .then(CommandNode.argument(Argument.string("id")).executes((s, ctx) -> {})))));

        Object dummyCmd = new Object();

        // 1. Shape 1（Bukkit 默认单 args 节点）：普通玩家仅注册其有权访问的子命令，不含 editor / area
        FakeBrigNode rootNormal = new FakeBrigNode("", null, false);
        FakeBrigNode pqNormal = new FakeBrigNode("pq", dummyCmd, false);
        pqNormal.addChild(new FakeBrigNode("args", dummyCmd, true));
        rootNormal.addChild(pqNormal);
        rootNormal.addChild(new FakeBrigNode("spawn", dummyCmd, false));

        Player normalPlayer = mock(Player.class);
        when(normalPlayer.hasPermission("playerquest.use")).thenReturn(true);
        manager.filterBrigadierRoot(normalPlayer, rootNormal);

        assertNotNull(rootNormal.getChild("pq"));
        assertNotNull(rootNormal.getChild("spawn"));
        assertTrue(pqNormal.literals.containsKey("list"));
        assertTrue(pqNormal.literals.get("list").arguments.containsKey("args"));
        assertTrue(pqNormal.literals.containsKey("daily"));
        assertTrue(pqNormal.literals.get("daily").arguments.isEmpty());
        assertTrue(pqNormal.literals.containsKey("stop"));
        assertTrue(pqNormal.literals.containsKey("skip"));
        assertFalse(pqNormal.literals.containsKey("editor"), "Unauthorized subcommand 'editor' must not be registered");
        assertFalse(pqNormal.literals.containsKey("area"), "Unauthorized subcommand 'area' must not be registered");
        assertFalse(pqNormal.arguments.containsKey("args"), "Root greedy args must be replaced by literal subcommands");

        // 2. Shape 1：仅持有 playerquest.admin.editor 的管理员额外注册 editor，仍不注册 area
        FakeBrigNode rootEditor = new FakeBrigNode("", null, false);
        FakeBrigNode pqEditor = new FakeBrigNode("pq", dummyCmd, false);
        pqEditor.addChild(new FakeBrigNode("args", dummyCmd, true));
        rootEditor.addChild(pqEditor);

        Player editorAdmin = mock(Player.class);
        when(editorAdmin.hasPermission("playerquest.use")).thenReturn(true);
        when(editorAdmin.hasPermission("playerquest.admin.editor")).thenReturn(true);
        manager.filterBrigadierRoot(editorAdmin, rootEditor);

        assertTrue(pqEditor.literals.containsKey("editor"));
        assertNotNull(pqEditor.literals.get("editor").getCommand());
        assertFalse(pqEditor.literals.containsKey("area"));

        // 3. Shape 1：无 playerquest.use 权限的玩家：整个 /pq 根节点直接移除，外部 spawn 保留
        FakeBrigNode rootRevoked = new FakeBrigNode("", null, false);
        FakeBrigNode pqRevoked = new FakeBrigNode("pq", dummyCmd, false);
        pqRevoked.addChild(new FakeBrigNode("args", dummyCmd, true));
        rootRevoked.addChild(pqRevoked);
        rootRevoked.addChild(new FakeBrigNode("spawn", dummyCmd, false));

        Player revokedPlayer = mock(Player.class);
        manager.filterBrigadierRoot(revokedPlayer, rootRevoked);
        assertNull(rootRevoked.getChild("pq"));
        assertNotNull(rootRevoked.getChild("spawn"));

        // 4. Shape 2（已有字面量子节点的 Brigadier 树）：按权限裁剪无权字面量
        FakeBrigNode rootShape2 = new FakeBrigNode("", null, false);
        FakeBrigNode pqShape2 = new FakeBrigNode("pq", dummyCmd, false);
        pqShape2.addChild(new FakeBrigNode("list", dummyCmd, false));
        pqShape2.addChild(new FakeBrigNode("editor", dummyCmd, false));
        pqShape2.addChild(new FakeBrigNode("area", null, false));
        rootShape2.addChild(pqShape2);

        manager.filterBrigadierRoot(normalPlayer, rootShape2);
        assertTrue(pqShape2.literals.containsKey("list"));
        assertFalse(pqShape2.literals.containsKey("editor"));
        assertFalse(pqShape2.literals.containsKey("area"));
    }

    @Test
    @SuppressWarnings({"unchecked", "rawtypes"})
    void foliaBatchCommandChangesCoalesceIntoSingleUpdateAndRetryOnCme() {
        Server server = mock(Server.class);
        PluginManager pluginManager = mock(PluginManager.class);
        when(server.getPluginManager()).thenReturn(pluginManager);

        Player player = mock(Player.class);
        when(player.getName()).thenReturn("t43");
        when(player.isOnline()).thenReturn(true);
        // 模拟首次 updateCommands 遇到并发修改异常，第 2 次重试恢复正常
        doThrow(new java.util.ConcurrentModificationException())
                .doNothing()
                .when(player).updateCommands();
        when(server.getOnlinePlayers()).thenReturn((Collection) Collections.singletonList(player));

        Plugin plugin = mock(Plugin.class);
        when(plugin.getName()).thenReturn("YEss");
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.isEnabled()).thenReturn(true);
        Logger logger = mock(Logger.class);

        FakeBukkitBrigForwardingMap forwardingMap = new FakeBukkitBrigForwardingMap();
        FakePaperCommandMap commandMap = new FakePaperCommandMap(server, forwardingMap);
        RecordingFoliaScheduler scheduler = new RecordingFoliaScheduler();
        scheduler.globalTickThread = true; // 模拟控制台在全局 tick 线程内批量执行 yess reload

        CommandManagerImpl manager = new CommandManagerImpl(plugin, logger, commandMap, server, scheduler);
        for (int i = 0; i < 6; i++) {
            manager.register(CommandNode.literal("cmd" + i).executes((s, ctx) -> {}));
        }
        for (int i = 0; i < 6; i++) {
            manager.unregisterCommand("cmd" + i);
            manager.register(CommandNode.literal("cmd" + i).executes((s, ctx) -> {}));
        }

        // 同一个全局 tick 内 18 次变更必须全部合并为 1 个延迟全局任务，批量变更期间尚未触发任何玩家区域线程刷新
        assertEquals(1, scheduler.globalTasks.size());
        assertTrue(scheduler.entityTasks.isEmpty());

        scheduler.drainAll();

        // 合并后首刷遇 CME 自动延迟重试 1 次成功（总计 2 次调用），且不打印 WARN 刷屏
        verify(player, times(2)).updateCommands();
        verify(logger, never()).warn(contains("客户端命令树失败"), any(), any());
    }
}
