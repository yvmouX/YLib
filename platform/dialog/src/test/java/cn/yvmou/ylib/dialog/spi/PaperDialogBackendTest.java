package cn.yvmou.ylib.dialog.spi;

import cn.yvmou.ylib.dialog.DialogAfterAction;
import cn.yvmou.ylib.dialog.DialogBody;
import cn.yvmou.ylib.dialog.DialogButton;
import cn.yvmou.ylib.dialog.DialogInput;
import cn.yvmou.ylib.dialog.DialogResponse;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback;
import net.kyori.adventure.audience.Audience;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.ServiceLoader;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

@SuppressWarnings("UnstableApiUsage")
class PaperDialogBackendTest {

    private static final DialogTextRenderer PASSTHROUGH = raw -> raw == null ? "" : raw;

    @Test
    void serviceLoaderDiscoversPaperDialogBackendAndReportsAvailable() {
        ServiceLoader<DialogBackend> loader = ServiceLoader.load(DialogBackend.class);
        DialogBackend found = null;
        for (DialogBackend b : loader) {
            if (b instanceof PaperDialogBackend) {
                found = b;
                break;
            }
        }
        assertNotNull(found, "META-INF/services 应成功注册 PaperDialogBackend");
        assertTrue(found.isAvailable());
        assertNotNull(PaperDialogBackend.class.getDeclaredMethods());
    }

    @Test
    void mapsAfterActionsAndCallbackOptionsAccurately() {
        assertEquals(DialogBase.DialogAfterAction.NONE,
                PaperDialogBackend.toPaperAfterAction(DialogAfterAction.NONE));
        assertEquals(DialogBase.DialogAfterAction.CLOSE,
                PaperDialogBackend.toPaperAfterAction(DialogAfterAction.CLOSE));
        assertEquals(DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE,
                PaperDialogBackend.toPaperAfterAction(DialogAfterAction.WAIT_FOR_RESPONSE));

        ClickCallback.Options opts = PaperDialogBackend.callbackOptions(180);
        assertEquals(ClickCallback.UNLIMITED_USES, opts.uses());
        assertEquals(Duration.ofSeconds(180), opts.lifetime());

        ClickCallback.Options minOpts = PaperDialogBackend.callbackOptions(0);
        assertEquals(Duration.ofSeconds(1), minOpts.lifetime());
    }

    @Test
    void extractsAllFourInputTypesFromDialogResponseView() {
        List<DialogInput> inputs = Arrays.asList(
                DialogInput.text("nick", "昵称").build(),
                DialogInput.bool("agree", "同意").build(),
                DialogInput.numberRange("qty", "数量", 1f, 10f).build(),
                DialogInput.singleOption("theme", "主题").option("gold", "金", true).build()
        );

        assertTrue(PaperDialogBackend.extractResponse(null, inputs).isEmpty());

        DialogResponseView view = mock(DialogResponseView.class);
        when(view.getText("nick")).thenReturn("Hero");
        when(view.getBoolean("agree")).thenReturn(Boolean.TRUE);
        when(view.getFloat("qty")).thenReturn(Float.valueOf(7.0f));
        when(view.getText("theme")).thenReturn("gold");

        DialogResponse resp = PaperDialogBackend.extractResponse(view, inputs);
        assertEquals("Hero", resp.getText("nick"));
        assertTrue(resp.getBoolean("agree", false));
        assertEquals(7, resp.getInt("qty", 0));
        assertEquals("7", resp.getText("qty"));
        assertEquals("gold", resp.getText("theme"));
    }

    @Test
    void callbackDispatchesThroughExecutorPlaysSoundAndHandlesOfflineAndClose() {
        List<DialogInput> inputs = Collections.singletonList(DialogInput.text("nick", "昵称").build());
        DialogResponseView view = mock(DialogResponseView.class);
        when(view.getText("nick")).thenReturn("Steve");

        Player player = mock(Player.class);
        Location loc = mock(Location.class);
        when(player.isOnline()).thenReturn(true);
        when(player.getLocation()).thenReturn(loc);

        AtomicBoolean runnerInvoked = new AtomicBoolean(false);
        Executor trackingExecutor = task -> {
            runnerInvoked.set(true);
            task.run();
        };

        // 1. CALLBACK 按钮通过 executor 派发、播放音效并传入表单响应
        AtomicReference<DialogResponse> captured = new AtomicReference<>();
        DialogButton cbBtn = DialogButton.of("提交")
                .sound("minecraft:ui.button.click")
                .onClick((p, r) -> captured.set(r))
                .build();
        DialogActionCallback cb = PaperDialogBackend.createCallback(cbBtn, inputs, trackingExecutor);
        assertNotNull(cb);
        cb.accept(view, player);

        assertTrue(runnerInvoked.get());
        assertNotNull(captured.get());
        assertEquals("Steve", captured.get().getText("nick"));
        verify(player, times(1)).playSound(loc, "minecraft:ui.button.click", 0.8f, 1.0f);

        // 2. CLOSE 按钮通过 executor 派发、播放音效并调用 player.closeDialog()
        DialogButton closeBtn = DialogButton.of("关闭")
                .sound("minecraft:ui.button.click")
                .close()
                .build();
        DialogActionCallback closeCb = PaperDialogBackend.createCallback(closeBtn, inputs, trackingExecutor);
        assertNotNull(closeCb);
        closeCb.accept(view, player);

        verify(player, times(1)).closeDialog();
        verify(player, times(2)).playSound(loc, "minecraft:ui.button.click", 0.8f, 1.0f);

        // 3. 离线玩家跳过回调与音效
        when(player.isOnline()).thenReturn(false);
        captured.set(null);
        cb.accept(view, player);
        assertNull(captured.get());

        // 4. 非 Player Audience 仍可安全关闭
        Audience audience = mock(Audience.class);
        closeCb.accept(view, audience);
        verify(audience, times(1)).closeDialog();

        // 5. 静态/无动作按钮不产生服务端回调
        assertNull(PaperDialogBackend.createCallback(DialogButton.of("展示").staticNoOp().build(), inputs, trackingExecutor));
        assertNull(PaperDialogBackend.createCallback(DialogButton.of("外链").openUrl("https://example.com").build(), inputs, trackingExecutor));

        // 6. backend.close(player) 直接调用 player.closeDialog()
        new PaperDialogBackend().close(player);
        verify(player, times(2)).closeDialog();
    }

    @Test
    void rendersComponentsPreservingCraftEngineTagsAndDisablingItemItalics() {
        Component comp = PaperDialogBackend.renderComponent(
                "<bold><#FFD166>称号</#FFD166></bold> <image:pt:star>",
                PASSTHROUGH
        );
        assertEquals("称号 <image:pt:star>", PlainTextComponentSerializer.plainText().serialize(comp));

        Component itemComp = PaperDialogBackend.renderItemComponent("<#FFD166>徽章</#FFD166>", PASSTHROUGH);
        assertEquals(TextDecoration.State.FALSE, itemComp.decoration(TextDecoration.ITALIC));
        assertEquals("徽章", PlainTextComponentSerializer.plainText().serialize(itemComp));

        // 静音值 "none" / "off" 不触发播放
        Player player = mock(Player.class);
        when(player.getLocation()).thenReturn(mock(Location.class));
        PaperDialogBackend.playSoundQuietly(player, "none");
        PaperDialogBackend.playSoundQuietly(player, "off");
        PaperDialogBackend.playSoundQuietly(player, null);
        verify(player, never()).playSound(any(Location.class), anyString(), anyFloat(), anyFloat());
    }

    @Test
    void resolvesCompactItemDescriptionWidthAutomaticallyAndRespectsExplicitWidth() {
        // 1. 短中文 + 星号（含 MiniMessage 标签）自动剥离并估算紧凑宽度，不继承 340px 默认大宽度
        DialogBody shortBody = DialogBody.item("NETHER_STAR")
                .description("<bold><#FFD166>★ 传说</#FFD166></bold>")
                .build();
        Component shortComp = PaperDialogBackend.renderComponent(shortBody.description(), PASSTHROUGH);
        int shortWidth = PaperDialogBackend.resolveItemDescriptionWidth(shortBody, shortComp, 340);
        // "★ 传说" = 7 + 3 + 8 + 8 = 26，+ 6 = 32 -> 钳制到最小值 50
        assertEquals(50, shortWidth);

        // 2. 混排宽度（星号 7px + 空格 3px + CJK 8px + ASCII 5px + 余量 6px）
        DialogBody mixedBody = DialogBody.item("DIAMOND_SWORD")
                .description("<bold><#FFD166>★★★★★</#FFD166></bold> <#F3F4F6>苍穹裂星剑</#F3F4F6> <#9CA3AF>x1</#9CA3AF>")
                .build();
        Component mixedComp = PaperDialogBackend.renderComponent(mixedBody.description(), PASSTHROUGH);
        int mixedWidth = PaperDialogBackend.resolveItemDescriptionWidth(mixedBody, mixedComp, 340);
        // "★★★★★ 苍穹裂星剑 x1" = 5*7 + 3 + 5*8 + 3 + 2*5 + 6 = 97
        assertEquals(97, mixedWidth);

        // 3. 传统 & / § 颜色码在透传模式下也能正确剥离
        DialogBody legacyBody = DialogBody.item("AMETHYST_SHARD")
                .description("&6★ &f星辉结晶 &7(3个)")
                .build();
        Component legacyComp = PaperDialogBackend.renderComponent(legacyBody.description(), PASSTHROUGH);
        int legacyWidth = PaperDialogBackend.resolveItemDescriptionWidth(legacyBody, legacyComp, 340);
        // "★ 星辉结晶 (3个)" = 7 + 3 + 4*8 + 3 + 5 + 5 + 8 + 5 + 6 = 74
        assertEquals(74, legacyWidth);

        // 4. 多行说明按最长行计算（同时支持 \n 与 <br>）
        DialogBody multilineBody = DialogBody.item("BOOK")
                .description("<#FFD166>短题</#FFD166><br><#9CA3AF>这是一段十二个汉字组成的行</#9CA3AF>")
                .build();
        Component multilineComp = PaperDialogBackend.renderComponent(multilineBody.description(), PASSTHROUGH);
        int multilineWidth = PaperDialogBackend.resolveItemDescriptionWidth(multilineBody, multilineComp, 340);
        // 第 2 行 13 个汉字 * 8 + 6 = 110
        assertEquals(110, multilineWidth);

        // 5. 超长文本受 [50, Math.min(260, defaultWidth)] 上限钳制
        String veryLong = "这是一段非常非常长的物品说明文案用来验证自动宽度上限不会超过两百六十像素且遵守默认宽度约束";
        DialogBody longBody = DialogBody.item("PAPER").description(veryLong).build();
        Component longComp = PaperDialogBackend.renderComponent(longBody.description(), PASSTHROUGH);
        assertEquals(260, PaperDialogBackend.resolveItemDescriptionWidth(longBody, longComp, 340));
        assertEquals(180, PaperDialogBackend.resolveItemDescriptionWidth(longBody, longComp, 180));

        // 6. 调用方显式指定 descriptionWidth > 0 时严格尊重显式值（即使大于 260 或远大于文本本身）
        DialogBody explicitBody = DialogBody.item("NETHER_STAR")
                .description("<#FFD166>短标签</#FFD166>", 220)
                .build();
        Component explicitComp = PaperDialogBackend.renderComponent(explicitBody.description(), PASSTHROUGH);
        assertEquals(220, PaperDialogBackend.resolveItemDescriptionWidth(explicitBody, explicitComp, 340));

        DialogBody explicitWideBody = DialogBody.item("NETHER_STAR")
                .description("<#FFD166>短标签</#FFD166>")
                .descriptionWidth(310)
                .build();
        Component explicitWideComp = PaperDialogBackend.renderComponent(explicitWideBody.description(), PASSTHROUGH);
        assertEquals(310, PaperDialogBackend.resolveItemDescriptionWidth(explicitWideBody, explicitWideComp, 340));

        // 7. 空串/纯格式码钳制至下限 50px；非标签的 '<' '>' 符号不会被误剥离
        assertEquals(50, PaperDialogBackend.estimateCompactDescriptionWidth("", 340));
        assertEquals(50, PaperDialogBackend.estimateCompactDescriptionWidth("&6&l", 340));
        // "等级 1 < 5 > 0 有效" = 4*8 + 5*5 + 6*3 + 6 = 32 + 25 + 18 + 6 = 81
        assertEquals(81, PaperDialogBackend.estimateCompactDescriptionWidth("等级 1 < 5 > 0 有效", 340));
    }
}
