package cn.yvmou.ylib.dialog.spi;

import cn.yvmou.ylib.dialog.DialogAfterAction;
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
}
