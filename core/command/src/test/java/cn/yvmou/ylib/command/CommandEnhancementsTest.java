package cn.yvmou.ylib.command;

import cn.yvmou.ylib.command.annotation.AnnotationParser;
import cn.yvmou.ylib.command.annotation.Arg;
import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.annotation.Optional;
import cn.yvmou.ylib.command.annotation.SubCommand;
import cn.yvmou.ylib.command.args.Argument;
import cn.yvmou.ylib.command.tree.CommandNode;
import cn.yvmou.ylib.logger.Logger;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.command.SimpleCommandMap;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.Map;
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
}
