package cn.yvmou.ylib.command.help;

import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.annotation.SubCommand;
import net.md_5.bungee.api.chat.BaseComponent;
import net.md_5.bungee.api.chat.ClickEvent;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.Mockito.atLeastOnce;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class CommandHelpTest {

    private static CommandHelp sampleHelp(String label, int page) {
        CommandHelp help = CommandHelp.builder("TestPlugin").page(page);
        if (label != null) {
            help.commandLabel(label);
        }
        for (int i = 1; i <= 10; i++) {
            help.entry("/pq cmd" + i, "命令 " + i);
        }
        return help;
    }

    private static List<String> runCommands(BaseComponent[] comps) {
        List<String> out = new ArrayList<String>();
        for (BaseComponent root : comps) {
            collectRunCommands(root, out);
        }
        return out;
    }

    private static void collectRunCommands(BaseComponent comp, List<String> out) {
        ClickEvent click = comp.getClickEvent();
        if (click != null && click.getAction() == ClickEvent.Action.RUN_COMMAND) {
            out.add(click.getValue());
        }
        if (comp.getExtra() != null) {
            for (BaseComponent child : comp.getExtra()) {
                collectRunCommands(child, out);
            }
        }
    }

    @Test
    void bareAndPrefixedLabelsEmitCleanPaginationCommands() {
        assertEquals("/pq help 2", sampleHelp("pq", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("/pq", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("/pq help", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("pq help", 1).pageCommand(2));
        assertEquals("/pq help 2", sampleHelp("  //pq   HELP  ", 1).pageCommand(2));
        assertEquals("/help 2", sampleHelp(null, 1).pageCommand(2));
        assertEquals("/help 2", sampleHelp("/help", 1).pageCommand(2));
    }

    @Test
    void footerComponentsAndConsoleLineAgreeOnPageCommands() {
        CommandHelp page1 = sampleHelp("/pq help", 1);
        List<String> page1Clicks = runCommands(page1.footerComponents());
        assertEquals(1, page1Clicks.size());
        assertEquals("/pq help 2", page1Clicks.get(0));

        List<String> page1Lines = page1.lines();
        String footerLine = page1Lines.get(page1Lines.size() - 1);
        assertTrue(footerLine.contains("/pq help 2"), "footer should contain '/pq help 2', got: " + footerLine);

        CommandHelp page2 = sampleHelp("pq", 2);
        List<String> page2Clicks = runCommands(page2.footerComponents());
        assertEquals(1, page2Clicks.size());
        assertEquals("/pq help 1", page2Clicks.get(0));

        CommandHelp noLabel = sampleHelp(null, 1);
        List<String> noLabelClicks = runCommands(noLabel.footerComponents());
        assertEquals(1, noLabelClicks.size());
        assertEquals("/help 2", noLabelClicks.get(0));
    }

    @Command(name = "supremeadvancements", aliases = {"supreme", "adv"})
    static final class SampleAnnotatedCommand {

        @SubCommand(value = "open", description = "Open tree")
        public void open() {
        }

        @SubCommand(value = "reload", permission = "supreme.admin", description = "Reload config")
        public void reload() {
        }

        @SubCommand(value = "close", hidden = true, description = "Internal close")
        public void close() {
        }

        @SubCommand(value = "admin", description = "Admin group")
        static final class AdminGroup {
            @SubCommand(value = "reset", permission = "supreme.admin", description = "Reset progress")
            public void reset() {
            }
        }

        @SubCommand(value = "secret", hidden = true, description = "Hidden group")
        static final class HiddenGroup {
            @SubCommand(value = "ping", description = "Secret ping")
            public void ping() {
            }
        }
    }

    @Test
    void hiddenSubcommandsSkippedAndForSenderFiltersWithLabelRewrite() {
        CommandSender player = mock(CommandSender.class);
        when(player.hasPermission("supreme.admin")).thenReturn(false);

        CommandHelp playerHelp = CommandHelp.ofAnnotations("SupremeAdvancements", SampleAnnotatedCommand.class)
                .commandLabel("supreme")
                .forSender(player);

        assertEquals(1, playerHelp.size());
        List<String> playerLines = playerHelp.lines();
        assertTrue(playerLines.stream().anyMatch(l -> l.contains("/supreme open")));
        assertFalse(playerLines.stream().anyMatch(l -> l.contains("supremeadvancements")));
        assertFalse(playerLines.stream().anyMatch(l -> l.contains("reload")));
        assertFalse(playerLines.stream().anyMatch(l -> l.contains("close")));
        assertFalse(playerLines.stream().anyMatch(l -> l.contains("Admin group")));
        assertFalse(playerLines.stream().anyMatch(l -> l.contains("ping")));

        CommandSender admin = mock(CommandSender.class);
        when(admin.hasPermission("supreme.admin")).thenReturn(true);

        CommandHelp adminHelp = CommandHelp.ofAnnotations("SupremeAdvancements", SampleAnnotatedCommand.class)
                .commandLabel("supreme")
                .forSender(admin);

        assertEquals(3, adminHelp.size());
        List<String> adminLines = adminHelp.lines();
        assertTrue(adminLines.stream().anyMatch(l -> l.contains("Admin group")));
        assertTrue(adminLines.stream().anyMatch(l -> l.contains("/supreme admin reset")));
        assertTrue(adminLines.stream().anyMatch(l -> l.contains("/supreme reload")));
        assertFalse(adminLines.stream().anyMatch(l -> l.contains("[supreme.admin]")));
        assertFalse(adminLines.stream().anyMatch(l -> l.contains("close")));
    }

    @Test
    void sendFiltersByPermissionAndPredicateDropsEmptyGroupAndRecalculatesPaginationByDefault() {
        CommandHelp help = CommandHelp.builder("PlayerQuest")
                .commandLabel("pq")
                .entry("/pq", "打开任务大厅")
                .entry("/pq list", "列出任务")
                .entry("/pq progress", "查看进度")
                .entry("/pq claim <id>", "领取奖励")
                .entry("/pq submit", "提交物品")
                .entry("/pq daily", "每日任务")
                .entry("/pq pass", "赛季通行证")
                .group("管理")
                .entry("/pq editor", "打开 Web 编辑器", "playerquest.admin.editor")
                .entry("/pq guide-admin", "引导管理",
                        s -> s.hasPermission("playerquest.guide.admin") || s.hasPermission("kite.manage"))
                .entry("/pq reload", "重载配置", "playerquest.admin.reload", s -> s.isOp());

        // 未绑定 viewer 的无参视图保留全量条目与 [permission] 后缀
        assertEquals(10, help.size());
        assertEquals(2, help.totalPages());
        assertTrue(help.lines().stream().anyMatch(l -> l.contains("[playerquest.admin.editor]")));

        // 1. 普通玩家调用 send()：无需手动 forSender()，自动过滤全部管理条目、隐藏「管理」分组并重算为 1 页
        Player normalPlayer = mock(Player.class);
        Player.Spigot normalSpigot = mock(Player.Spigot.class);
        when(normalPlayer.spigot()).thenReturn(normalSpigot);

        assertEquals(7, help.size(normalPlayer));
        assertEquals(1, help.totalPages(normalPlayer));
        help.send(normalPlayer);

        ArgumentCaptor<String> normalMsgCap = ArgumentCaptor.forClass(String.class);
        verify(normalPlayer, atLeastOnce()).sendMessage(normalMsgCap.capture());
        List<String> normalSent = normalMsgCap.getAllValues();
        assertTrue(normalSent.stream().anyMatch(l -> l.contains("/pq list")));
        assertFalse(normalSent.stream().anyMatch(l -> l.contains("管理")),
                "Empty admin group header must be omitted for normal player: " + normalSent);
        assertFalse(normalSent.stream().anyMatch(l -> l.contains("/pq editor")));
        assertFalse(normalSent.stream().anyMatch(l -> l.contains("playerquest.admin.editor")));
        assertFalse(normalSent.stream().anyMatch(l -> l.contains("guide-admin")));
        assertFalse(normalSent.stream().anyMatch(l -> l.contains("/pq reload")));
        verify(normalSpigot, never()).sendMessage(any(BaseComponent[].class));

        // 2. 仅持有旧版 kite.manage 权限的管理员：Predicate 命中的条目可见，其余管理条目仍隐藏，合计 8 条恰好 1 页
        Player kiteAdmin = mock(Player.class);
        Player.Spigot kiteSpigot = mock(Player.Spigot.class);
        when(kiteAdmin.spigot()).thenReturn(kiteSpigot);
        when(kiteAdmin.hasPermission("kite.manage")).thenReturn(true);

        assertEquals(8, help.size(kiteAdmin));
        assertEquals(1, help.totalPages(kiteAdmin));
        help.send(kiteAdmin);

        ArgumentCaptor<String> kiteMsgCap = ArgumentCaptor.forClass(String.class);
        verify(kiteAdmin, atLeastOnce()).sendMessage(kiteMsgCap.capture());
        List<String> kiteSent = kiteMsgCap.getAllValues();
        assertTrue(kiteSent.stream().anyMatch(l -> l.contains("管理")));
        assertTrue(kiteSent.stream().anyMatch(l -> l.contains("/pq guide-admin")));
        assertFalse(kiteSent.stream().anyMatch(l -> l.contains("/pq editor")));
        assertFalse(kiteSent.stream().anyMatch(l -> l.contains("/pq reload")));
        verify(kiteSpigot, never()).sendMessage(any(BaseComponent[].class));

        // 3. 完整管理员（OP + 全权限）：10 条 -> 2 页，下发可点击翻页页脚且无 [permission] 后缀
        Player fullAdmin = mock(Player.class);
        Player.Spigot adminSpigot = mock(Player.Spigot.class);
        when(fullAdmin.spigot()).thenReturn(adminSpigot);
        when(fullAdmin.isOp()).thenReturn(true);
        when(fullAdmin.hasPermission("playerquest.admin.editor")).thenReturn(true);
        when(fullAdmin.hasPermission("playerquest.guide.admin")).thenReturn(true);
        when(fullAdmin.hasPermission("playerquest.admin.reload")).thenReturn(true);

        assertEquals(10, help.size(fullAdmin));
        assertEquals(2, help.totalPages(fullAdmin));
        help.send(fullAdmin);

        ArgumentCaptor<BaseComponent[]> footerCap = ArgumentCaptor.forClass(BaseComponent[].class);
        verify(adminSpigot, atLeastOnce()).sendMessage(footerCap.capture());
        assertEquals(1, runCommands(footerCap.getValue()).size());
        assertEquals("/pq help 2", runCommands(footerCap.getValue()).get(0));
    }
}
