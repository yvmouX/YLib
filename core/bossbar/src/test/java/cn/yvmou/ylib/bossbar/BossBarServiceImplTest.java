package cn.yvmou.ylib.bossbar;

import cn.yvmou.ylib.bedrock.BedrockHudCodec;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.TestScheduler;
import net.kyori.adventure.bossbar.BossBar;
import net.kyori.adventure.key.Key;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.KeybindComponent;
import net.kyori.adventure.text.TextComponent;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Server;
import org.bukkit.boss.BarColor;
import org.bukkit.boss.BarStyle;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class BossBarServiceImplTest {

    /**
     * 模拟 Paper / Folia / Canvas 上实现了 Adventure Audience BossBar 方法的玩家接口。
     */
    interface AdventurePlayer extends Player {
        void showBossBar(BossBar bar);

        void hideBossBar(BossBar bar);
    }

    @Test
    void adventurePathSupportsShowInPlaceUpdateClampingQuitAndHideKeyAll() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(pm);

        TestScheduler scheduler = TestScheduler.immediate().folia(true);
        BossBarServiceImpl service = new BossBarServiceImpl(plugin, () -> scheduler, mock(Logger.class), () -> false);

        UUID p1Id = UUID.randomUUID();
        AdventurePlayer p1 = mock(AdventurePlayer.class);
        when(p1.getUniqueId()).thenReturn(p1Id);
        when(p1.isOnline()).thenReturn(true);
        when(server.getPlayer(p1Id)).thenReturn(p1);

        List<BossBar> shownBars = new ArrayList<BossBar>();
        List<BossBar> hiddenBars = new ArrayList<BossBar>();
        doAnswer(inv -> {
            shownBars.add(inv.getArgument(0));
            return null;
        }).when(p1).showBossBar(any(BossBar.class));
        doAnswer(inv -> {
            hiddenBars.add(inv.getArgument(0));
            return null;
        }).when(p1).hideBossBar(any(BossBar.class));

        // 1. 首次 show 通过实体调度器派发并钳制越界进度
        service.show(p1, "guide", "<yellow>步骤 1/6", 1.5f, BossBarColor.YELLOW, BossBarOverlay.NOTCHED_6);
        assertTrue(service.isShowing(p1, "guide"));
        assertEquals(1, shownBars.size());
        assertEquals(1, scheduler.dispatches(TestScheduler.Scope.ENTITY).size());
        BossBar active = shownBars.get(0);
        assertEquals("步骤 1/6", PlainTextComponentSerializer.plainText().serialize(active.name()));
        assertEquals(1.0f, active.progress(), 1e-6f);
        assertEquals(BossBar.Color.YELLOW, active.color());
        assertEquals(BossBar.Overlay.NOTCHED_6, active.overlay());

        // 2. 再次 show 同 key 原地更新，不重复调用 showBossBar（零闪烁）
        service.show(p1, "guide", "&a步骤 2/6", -0.5f, BossBarColor.GREEN, BossBarOverlay.PROGRESS);
        assertEquals(1, shownBars.size());
        assertEquals("步骤 2/6", PlainTextComponentSerializer.plainText().serialize(active.name()));
        assertEquals(0.0f, active.progress(), 1e-6f);
        assertEquals(BossBar.Color.GREEN, active.color());
        assertEquals(BossBar.Overlay.PROGRESS, active.overlay());

        // 3. 部分 update 保留现有颜色与分段，未显示 key 返回 false
        assertTrue(service.update(p1, "guide", "<gold>步骤 3/6", 0.5f));
        assertEquals("步骤 3/6", PlainTextComponentSerializer.plainText().serialize(active.name()));
        assertEquals(0.5f, active.progress(), 1e-6f);
        assertEquals(BossBar.Color.GREEN, active.color());
        assertFalse(service.update(p1, "nonexistent", "x", 0.5f));

        // 4. NaN 进度安全钳制为 0
        assertTrue(service.update(p1, "guide", "步骤 4/6", Float.NaN, BossBarColor.BLUE, BossBarOverlay.NOTCHED_10));
        assertEquals(0.0f, active.progress(), 1e-6f);
        assertEquals(BossBar.Color.BLUE, active.color());
        assertEquals(BossBar.Overlay.NOTCHED_10, active.overlay());

        // 5. hideKeyAll 按键清理全部玩家
        AdventurePlayer p2 = mock(AdventurePlayer.class);
        UUID p2Id = UUID.randomUUID();
        when(p2.getUniqueId()).thenReturn(p2Id);
        when(p2.isOnline()).thenReturn(true);
        when(server.getPlayer(p2Id)).thenReturn(p2);

        service.show(p2, "guide", "P2 引导", 0.25f, BossBarColor.WHITE, BossBarOverlay.PROGRESS);
        service.show(p2, "other", "P2 其他", 0.8f, BossBarColor.RED, BossBarOverlay.PROGRESS);
        service.hideKeyAll("guide");

        assertFalse(service.isShowing(p1, "guide"));
        assertFalse(service.isShowing(p2, "guide"));
        assertTrue(service.isShowing(p2, "other"));
        assertEquals(1, hiddenBars.size());
        assertSame(active, hiddenBars.get(0));
        verify(p2, times(1)).hideBossBar(any(BossBar.class));

        // 6. 玩家离线自动回收剩余 BossBar
        service.onPlayerQuit(p2);
        assertFalse(service.isShowing(p2, "other"));
        assertEquals(0, service.trackedPlayerCount());
        verify(p2, times(2)).hideBossBar(any(BossBar.class));

        service.shutdown();
        HandlerList.unregisterAll();
    }

    @Test
    void legacySpigotFallbackUsesBukkitBossBar() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(pm);

        org.bukkit.boss.BossBar bukkitBar = mock(org.bukkit.boss.BossBar.class);
        when(server.createBossBar(anyString(), any(BarColor.class), any(BarStyle.class))).thenReturn(bukkitBar);

        TestScheduler scheduler = TestScheduler.immediate().folia(false);
        BossBarServiceImpl service = new BossBarServiceImpl(plugin, () -> scheduler, mock(Logger.class), () -> false);

        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);

        service.show(player, "quest", "&e主线任务", 0.4f, BossBarColor.YELLOW, BossBarOverlay.NOTCHED_12);
        verify(server).createBossBar(anyString(), eq(BarColor.YELLOW), eq(BarStyle.SEGMENTED_12));
        verify(bukkitBar).setProgress(0.4f);
        verify(bukkitBar).addPlayer(player);
        verify(bukkitBar).setVisible(true);

        service.update(player, "quest", "&a主线完成", 1.0f, BossBarColor.GREEN, BossBarOverlay.PROGRESS);
        verify(bukkitBar).setColor(BarColor.GREEN);
        verify(bukkitBar).setStyle(BarStyle.SOLID);
        verify(bukkitBar).setProgress(1.0f);

        service.hide(player, "quest");
        assertFalse(service.isShowing(player, "quest"));
        verify(bukkitBar).removePlayer(player);
        verify(bukkitBar).removeAll();

        service.shutdown();
        HandlerList.unregisterAll();
    }

    @Test
    void stoppingServerGuardSkipsEntityCallsAndSchedulingOnShutdown() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(pm);

        AtomicBoolean stopping = new AtomicBoolean(false);
        TestScheduler scheduler = TestScheduler.immediate().folia(true);
        BossBarServiceImpl service = new BossBarServiceImpl(plugin, () -> scheduler, mock(Logger.class), stopping::get);

        UUID pid = UUID.randomUUID();
        AdventurePlayer player = mock(AdventurePlayer.class);
        when(player.getUniqueId()).thenReturn(pid);
        when(player.isOnline()).thenReturn(true);
        when(server.getPlayer(pid)).thenReturn(player);

        service.show(player, "guide", "停服测试", 0.5f, BossBarColor.BLUE, BossBarOverlay.PROGRESS);
        int dispatchesBeforeStop = scheduler.dispatches().size();

        // 模拟 Folia / Canvas RegionShutdownThread 停服阶段：绝不可再调度任务或触发 hideBossBar
        stopping.set(true);
        service.shutdown();

        assertEquals(0, service.trackedPlayerCount());
        assertEquals(dispatchesBeforeStop, scheduler.dispatches().size());
        verify(player, never()).hideBossBar(any(BossBar.class));
        HandlerList.unregisterAll();
    }

    @Test
    void bedrockHudFrameUsesRawFontAndEmptyKeybindToBypassCraftEngineBossBarLayout() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager pm = mock(PluginManager.class);
        when(plugin.isEnabled()).thenReturn(true);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(pm);

        TestScheduler scheduler = TestScheduler.immediate().folia(true);
        BossBarServiceImpl service = new BossBarServiceImpl(plugin, () -> scheduler, mock(Logger.class), () -> false);

        UUID pid = UUID.randomUUID();
        AdventurePlayer player = mock(AdventurePlayer.class);
        when(player.getUniqueId()).thenReturn(pid);
        when(player.isOnline()).thenReturn(true);
        when(server.getPlayer(pid)).thenReturn(player);

        List<BossBar> shownBars = new ArrayList<BossBar>();
        doAnswer(inv -> {
            shownBars.add(inv.getArgument(0));
            return null;
        }).when(player).showBossBar(any(BossBar.class));

        String frame = BedrockHudCodec.encodeSeason(BedrockHudCodec.SEASON_SUMMER, "星启二年", "夏季", " 第64日");
        service.show(player, "season", frame, 1.0f, BedrockHudCodec.CHANNEL_COLOR, BedrockHudCodec.CHANNEL_OVERLAY);
        assertEquals(1, shownBars.size());

        Component name = shownBars.get(0).name();
        assertTrue(name instanceof TextComponent);
        assertEquals(frame, ((TextComponent) name).content());
        assertEquals(Key.key("pthud", "raw"), name.font());
        assertEquals(1, name.children().size());
        assertTrue(name.children().get(0) instanceof KeybindComponent);
        assertEquals("", ((KeybindComponent) name.children().get(0)).keybind());

        // 原地更新仍保持透传包装
        String updatedFrame = BedrockHudCodec.encodeMana(BedrockHudCodec.MANA_STATE_HOT, true, "84/120", "+4.5/s");
        assertTrue(service.update(player, "season", updatedFrame, 0.7f));
        Component updated = shownBars.get(0).name();
        assertEquals(updatedFrame, ((TextComponent) updated).content());
        assertEquals(Key.key("pthud", "raw"), updated.font());
        assertEquals(1, updated.children().size());
        assertTrue(updated.children().get(0) instanceof KeybindComponent);

        service.shutdown();
        HandlerList.unregisterAll();
    }
}
