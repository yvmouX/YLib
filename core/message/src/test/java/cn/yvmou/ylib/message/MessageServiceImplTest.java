package cn.yvmou.ylib.message;

import cn.yvmou.ylib.logger.Logger;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import net.kyori.adventure.title.Title;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.time.Duration;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MessageServiceImplTest {

    @TempDir
    Path tempDir;

    /** 模拟 Paper / Folia / Canvas 上带有原生 Adventure Audience 方法的 Player 子接口。 */
    interface PaperLikePlayer extends Player {
        void sendMessage(Component component);
        void sendActionBar(Component component);
        void showTitle(Title title);
    }

    private MessageServiceImpl createService(String yamlContent) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.getResource(anyString())).thenAnswer(inv -> {
            String path = inv.getArgument(0);
            if (path.endsWith("messages_zh_CN.yml")) {
                return new ByteArrayInputStream(yamlContent.getBytes(StandardCharsets.UTF_8));
            }
            return null;
        });
        Logger logger = mock(Logger.class);
        MessageSettings settings = MessageSettings.builder()
                .defaultLanguage("zh_CN")
                .availableLanguages("zh_CN")
                .filePattern("messages_%s.yml")
                .prefixKey("prefix")
                .build();
        return new MessageServiceImpl(plugin, logger, settings);
    }

    @Test
    void componentPreservesClickHoverAndInsertsArgumentsSafely() {
        MessageServiceImpl service = createService(
                "prefix: '<dark_gray>[<aqua>YEss</aqua>] '\n"
                        + "tpa_request: '<yellow>{0} <gray>请求传送 <click:run_command:\"/tpaccept {0}\"><green>[接受]</green></click>'\n"
                        + "chat_line: '<gray>{0}: <white>{1}{5}'\n"
        );
        Player sender = mock(Player.class);

        // 1. 保留 click 事件并替换标签属性内的 {0}
        Component tpaComp = service.component(sender, "tpa_request", "Steve");
        String plain = PlainTextComponentSerializer.plainText().serialize(tpaComp);
        assertEquals("Steve 请求传送 [接受]", plain);

        ClickEvent foundClick = findClickEvent(tpaComp);
        assertNotNull(foundClick, "MiniMessage <click> event should be preserved");
        assertEquals(ClickEvent.Action.RUN_COMMAND, foundClick.action());
        assertEquals("/tpaccept Steve", foundClick.value());

        // 2. 参数中含 MiniMessage 标签时必须保持纯文本字面，不被解析；多余占位符 {5} 被静默移除
        Component chatComp = service.component(sender, "chat_line", "Alex", "<red>fake-tag</red>");
        assertEquals("Alex: <red>fake-tag</red>", PlainTextComponentSerializer.plainText().serialize(chatComp));

        // 3. 参数本身为 Component 时直接嵌入保留交互
        Component badge = Component.text("[VIP]").clickEvent(ClickEvent.suggestCommand("/vip"));
        Component withBadge = service.component(sender, "chat_line", badge, "hello");
        assertEquals("[VIP]: hello", PlainTextComponentSerializer.plainText().serialize(withBadge));
        assertNotNull(findClickEvent(withBadge));
    }

    @Test
    void sendComponentActionBarAndTitleUseNativeAdventureOnPaperAndDegradeOnSpigot() {
        MessageServiceImpl service = createService(
                "prefix: '<aqua>[YEss] '\n"
                        + "action: '<green>倒计时 <yellow>{0}</yellow> 秒'\n"
                        + "title_main: '<gold>欢迎 {0}'\n"
                        + "title_sub: '<gray>生存一区'\n"
        );

        // --- Paper / Folia / Canvas 路径（原生 Adventure） ---
        PaperLikePlayer paperPlayer = mock(PaperLikePlayer.class);
        Component custom = Component.text("click me").clickEvent(ClickEvent.runCommand("/spawn"));
        service.sendComponent(paperPlayer, custom);
        verify(paperPlayer).sendMessage(custom);
        verify(paperPlayer, never()).sendMessage(anyString());

        service.sendActionBar(paperPlayer, "action", 3);
        verify(paperPlayer).sendActionBar(argThat(c ->
                "倒计时 3 秒".equals(PlainTextComponentSerializer.plainText().serialize(c))));

        service.sendTitle(paperPlayer, "title_main", "title_sub", 10, 40, 10, "Steve");
        verify(paperPlayer).showTitle(argThat(title ->
                "欢迎 Steve".equals(PlainTextComponentSerializer.plainText().serialize(title.title()))
                        && "生存一区".equals(PlainTextComponentSerializer.plainText().serialize(title.subtitle()))
                        && title.times() != null
                        && Duration.ofMillis(500).equals(title.times().fadeIn())
                        && Duration.ofMillis(2000).equals(title.times().stay())
                        && Duration.ofMillis(500).equals(title.times().fadeOut())));

        // 仅传 subtitleKey、titleKey=null 不告警且正常展示
        service.sendTitle(paperPlayer, null, "title_sub", 5, 20, 5);
        verify(paperPlayer, times(2)).showTitle(any(Title.class));

        // --- 纯 Spigot 路径（无 Adventure 方法，优雅降级为 legacy §） ---
        CommandSender spigotSender = mock(CommandSender.class);
        service.sendComponent(spigotSender, Component.text("hello"));
        verify(spigotSender).sendMessage("hello");

        Player spigotPlayer = mock(Player.class);
        service.sendActionBar(spigotPlayer, "action", 5);
        verify(spigotPlayer).sendMessage(argThat((String msg) -> msg.contains("倒计时") && msg.contains("5")));

        service.sendTitle(spigotPlayer, "title_main", "title_sub", 10, 40, 10, "Steve");
        verify(spigotPlayer).sendTitle(
                argThat(t -> t.contains("欢迎 Steve")),
                argThat(s -> s.contains("生存一区")),
                eq(10), eq(40), eq(10)
        );
    }

    @Test
    void sendTitleRawUsesNativeAdventureOnPaperAndDegradesOnSpigot() {
        MessageServiceImpl service = createService("prefix: ''\n");

        PaperLikePlayer paperPlayer = mock(PaperLikePlayer.class);
        service.sendTitleRaw(paperPlayer, "<gold>成就达成</gold>", "&7冰炎双绝", 5, 30, 10);
        verify(paperPlayer).showTitle(argThat(title ->
                "成就达成".equals(PlainTextComponentSerializer.plainText().serialize(title.title()))
                        && "冰炎双绝".equals(PlainTextComponentSerializer.plainText().serialize(title.subtitle()))
                        && title.times() != null
                        && Duration.ofMillis(250).equals(title.times().fadeIn())
                        && Duration.ofMillis(1500).equals(title.times().stay())
                        && Duration.ofMillis(500).equals(title.times().fadeOut())));

        service.sendTitleRaw(paperPlayer, "<green>仅主标题", null, 5, 20, 5);
        verify(paperPlayer, times(2)).showTitle(any(Title.class));

        Player spigotPlayer = mock(Player.class);
        service.sendTitleRaw(spigotPlayer, "&6成就达成", "<gray>冰炎双绝</gray>", 5, 30, 10);
        verify(spigotPlayer).sendTitle(
                argThat(t -> t.contains("成就达成")),
                argThat(s -> s.contains("冰炎双绝")),
                eq(5), eq(30), eq(10)
        );
    }

    private static ClickEvent findClickEvent(Component component) {
        if (component.clickEvent() != null) {
            return component.clickEvent();
        }
        for (Component child : component.children()) {
            ClickEvent found = findClickEvent(child);
            if (found != null) {
                return found;
            }
        }
        return null;
    }
}
