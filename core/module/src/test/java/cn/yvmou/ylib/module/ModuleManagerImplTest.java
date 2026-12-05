package cn.yvmou.ylib.module;

import cn.yvmou.ylib.ServerType;
import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.tree.CommandNode;
import cn.yvmou.ylib.event.RespawnService;
import cn.yvmou.ylib.event.RespawnServiceImpl;
import cn.yvmou.ylib.event.RespawnSubscription;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.TestScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Location;
import org.bukkit.Server;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.Event;
import org.bukkit.event.EventPriority;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.event.player.PlayerRespawnEvent;
import org.bukkit.plugin.EventExecutor;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.bukkit.plugin.RegisteredListener;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ModuleManagerImplTest {

    @Command(name = "home")
    static final class DummyHomeCommand {
    }

    static final class DummyListener implements Listener {
    }

    @Test
    void defaultDisabledAndLifecycleAutoCleanupZeroLeaks() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager pluginManager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(pluginManager);

        Logger logger = mock(Logger.class);
        CommandManager commandManager = mock(CommandManager.class);
        RespawnService respawnService = mock(RespawnService.class);
        RespawnSubscription respawnSub = mock(RespawnSubscription.class);
        RespawnSubscription postRespawnSub = mock(RespawnSubscription.class);
        when(respawnService.onRespawn(eq(plugin), eq(EventPriority.HIGH), any())).thenReturn(respawnSub);
        when(respawnService.onPostRespawn(eq(plugin), eq(EventPriority.NORMAL), any())).thenReturn(postRespawnSub);
        TestScheduler scheduler = TestScheduler.immediate();

        ModuleManagerImpl manager = new ModuleManagerImpl(
                plugin, logger, commandManager, () -> scheduler, () -> respawnService, false);
        assertFalse(manager.isDefaultEnabled());

        List<String> events = new ArrayList<String>();
        AtomicInteger timerTicks = new AtomicInteger();
        AtomicBoolean closeableClosed = new AtomicBoolean(false);
        DummyListener listener = new DummyListener();

        PluginModule homeModule = new PluginModule("home", "家园系统") {
            @Override
            protected void onEnable(ModuleContext context) {
                events.add("enable:home");
                context.registerListener(listener);
                context.onRespawn(EventPriority.HIGH, ctx -> {});
                context.onPostRespawn(ctx -> {});
                context.registerCommand(new DummyHomeCommand());
                context.registerCommand(CommandNode.literal("sethome").executes((s, ctx) -> {}));
                context.runTask(() -> events.add("oneshot"));
                context.runTimer(timerTicks::incrementAndGet, 1L, 1L);
                context.addCleanup(() -> events.add("cleanup-1"));
                context.trackCloseable(() -> {
                    closeableClosed.set(true);
                    events.add("cleanup-2-closeable");
                });
            }

            @Override
            protected void onReload() {
                events.add("reload:home");
            }

            @Override
            protected void onDisable() {
                events.add("disable:home");
            }
        };

        PluginModule warpModule = new PluginModule("warp", "地标系统") {
            @Override
            protected void onEnable(ModuleContext context) {
                events.add("enable:warp");
            }
        };

        manager.register(homeModule);
        manager.register(warpModule);

        // applyConfig 空映射时，按 defaultEnabled=false 全部保持关闭
        manager.applyConfig(Collections.<String, Boolean>emptyMap());
        assertFalse(manager.isEnabled("home"));
        assertFalse(manager.isEnabled("warp"));
        assertEquals(ModuleState.DISABLED, manager.getState("home"));

        // 仅开启 home
        Map<String, Boolean> cfg = new LinkedHashMap<String, Boolean>();
        cfg.put("home", true);
        cfg.put("warp", false);
        manager.applyConfig(cfg);

        assertTrue(manager.isEnabled("home"));
        assertFalse(manager.isEnabled("warp"));
        assertEquals(1, manager.getEnabledModules().size());
        verify(pluginManager).registerEvents(listener, plugin);
        verify(commandManager).register(any(DummyHomeCommand.class));
        verify(commandManager).register(any(CommandNode.class));

        // 已完成的 one-shot 任务已自动从活动集合移除，仅保留 1 个周期任务
        assertEquals(1, homeModule.getContext().getActiveTaskCount());
        assertEquals(1, homeModule.getContext().getListenerCount());
        assertEquals(2, homeModule.getContext().getRegisteredCommands().size());

        scheduler.tick(3);
        assertEquals(3, timerTicks.get());

        // 重载已启用模块成功，未启用模块返回 false
        assertTrue(manager.reloadModule("home"));
        assertFalse(manager.reloadModule("warp"));

        // 停用模块：先 onDisable，再 LIFO 执行清理，再取消任务、注销监听、注销全部命令
        assertTrue(manager.disableModule("home"));
        assertFalse(manager.isEnabled("home"));
        assertEquals(ModuleState.DISABLED, manager.getState("home"));
        assertNull(homeModule.getContext());
        assertTrue(closeableClosed.get());
        verify(respawnSub).close();
        verify(postRespawnSub).close();
        verify(commandManager).unregisterCommand("home");
        verify(commandManager).unregisterCommand("sethome");

        // 周期任务已取消，不再执行
        scheduler.tick(5);
        assertEquals(3, timerTicks.get());
        assertEquals(0, scheduler.pendingTaskCount());

        assertEquals(Arrays.asList(
                "enable:home",
                "oneshot",
                "reload:home",
                "disable:home",
                "cleanup-2-closeable",
                "cleanup-1"
        ), events);
    }

    @Test
    void failedEnableRollsBackPartialResourcesAndIsolatesOtherModules() {
        Plugin plugin = mock(Plugin.class);
        Server server = mock(Server.class);
        PluginManager pluginManager = mock(PluginManager.class);
        when(plugin.getServer()).thenReturn(server);
        when(server.getPluginManager()).thenReturn(pluginManager);

        Logger logger = mock(Logger.class);
        CommandManager commandManager = mock(CommandManager.class);
        RespawnService respawnService = mock(RespawnService.class);
        RespawnSubscription leakedRespawnSub = mock(RespawnSubscription.class);
        when(respawnService.onRespawn(eq(plugin), eq(EventPriority.NORMAL), any())).thenReturn(leakedRespawnSub);
        TestScheduler scheduler = TestScheduler.immediate();
        ModuleManagerImpl manager = new ModuleManagerImpl(
                plugin, logger, commandManager, () -> scheduler, () -> respawnService, false);

        AtomicBoolean rolledBack = new AtomicBoolean(false);
        final UniversalTask[] leakedTask = new UniversalTask[1];

        PluginModule broken = new PluginModule("broken") {
            @Override
            protected void onEnable(ModuleContext context) {
                context.registerCommand(CommandNode.literal("broken_cmd"));
                context.onRespawn(ctx -> {});
                leakedTask[0] = context.runTimer(() -> {}, 1L, 1L);
                context.addCleanup(() -> rolledBack.set(true));
                throw new RuntimeException("boom during enable");
            }
        };

        PluginModule healthy = new PluginModule("healthy") {
            @Override
            protected void onEnable(ModuleContext context) {
                context.registerCommand(CommandNode.literal("healthy_cmd"));
            }
        };

        manager.register(broken);
        manager.register(healthy);

        manager.enableAll();

        assertEquals(ModuleState.FAILED, manager.getState("broken"));
        assertFalse(manager.isEnabled("broken"));
        assertNotNull(broken.getLastError());
        assertNull(broken.getContext());
        assertTrue(rolledBack.get());
        assertTrue(leakedTask[0].isCancelled());
        verify(leakedRespawnSub).close();
        verify(commandManager).unregisterCommand("broken_cmd");

        // 异常隔离：healthy 模块正常启用
        assertEquals(ModuleState.ENABLED, manager.getState("healthy"));
        assertTrue(manager.isEnabled("healthy"));

        // disableAll 正常收尾
        manager.disableAll();
        assertEquals(ModuleState.DISABLED, manager.getState("healthy"));
        verify(commandManager).unregisterCommand("healthy_cmd");
    }

    @Test
    void disableAllRunsInReverseRegistrationOrder() {
        Plugin plugin = mock(Plugin.class);
        Logger logger = mock(Logger.class);
        CommandManager commandManager = mock(CommandManager.class);
        RespawnService respawnService = mock(RespawnService.class);
        TestScheduler scheduler = TestScheduler.immediate();
        ModuleManagerImpl manager = new ModuleManagerImpl(
                plugin, logger, commandManager, () -> scheduler, () -> respawnService, false);

        List<String> order = new ArrayList<String>();
        for (final String id : Arrays.asList("first", "second", "third")) {
            manager.register(new PluginModule(id) {
                @Override
                protected void onEnable(ModuleContext context) {
                    order.add("+" + id);
                }

                @Override
                protected void onDisable() {
                    order.add("-" + id);
                }
            });
        }

        manager.enableAll();
        manager.disableAll();
        assertEquals(Arrays.asList("+first", "+second", "+third", "-third", "-second", "-first"), order);
    }

    @Test
    void moduleContextRespawnHooksUnregisterAutomaticallyOnDisable() throws Exception {
        try {
            Plugin plugin = mock(Plugin.class);
            Server server = mock(Server.class);
            PluginManager pluginManager = mock(PluginManager.class);
            when(plugin.getName()).thenReturn("ModuleRespawnPlugin");
            when(plugin.isEnabled()).thenReturn(true);
            when(plugin.getServer()).thenReturn(server);
            when(server.getPluginManager()).thenReturn(pluginManager);

            doAnswer(inv -> {
                Listener listener = inv.getArgument(1);
                EventPriority priority = inv.getArgument(2);
                EventExecutor executor = inv.getArgument(3);
                Plugin owner = inv.getArgument(4);
                boolean ignoreCancelled = Boolean.TRUE.equals(inv.getArgument(5));
                PlayerRespawnEvent.getHandlerList().register(
                        new RegisteredListener(listener, executor, priority, owner, ignoreCancelled));
                return null;
            }).when(pluginManager).registerEvent(eq(PlayerRespawnEvent.class), any(), any(), any(), any(), anyBoolean());

            Logger logger = mock(Logger.class);
            CommandManager commandManager = mock(CommandManager.class);
            TestScheduler scheduler = TestScheduler.immediate().folia(false);
            RespawnServiceImpl respawnService = new RespawnServiceImpl(plugin, ServerType.SPIGOT, () -> scheduler, logger);

            ModuleManagerImpl manager = new ModuleManagerImpl(
                    plugin, logger, commandManager, () -> scheduler, () -> respawnService, false);

            World world = mock(World.class);
            Location hub = new Location(world, 42.5, 80.0, 42.5);
            Location initial = new Location(world, 0.5, 64.0, 0.5);
            Player player = mock(Player.class);
            when(player.getUniqueId()).thenReturn(java.util.UUID.randomUUID());
            when(player.getName()).thenReturn("ModuleHero");
            when(player.isOnline()).thenReturn(true);
            when(player.getLocation()).thenReturn(initial);

            AtomicInteger preHits = new AtomicInteger();
            AtomicInteger postHits = new AtomicInteger();

            manager.register(new PluginModule("spawn") {
                @Override
                protected void onEnable(ModuleContext context) {
                    context.onRespawn(EventPriority.HIGH, ctx -> {
                        preHits.incrementAndGet();
                        ctx.setRespawnLocation(hub);
                    });
                    context.onPostRespawn(ctx -> postHits.incrementAndGet());
                }
            });

            manager.enableModule("spawn");

            PlayerRespawnEvent event1 = new PlayerRespawnEvent(
                    player, initial, false, false, PlayerRespawnEvent.RespawnReason.DEATH);
            for (RegisteredListener rl : PlayerRespawnEvent.getHandlerList().getRegisteredListeners()) {
                rl.callEvent(event1);
            }
            scheduler.tick(1);
            assertEquals(1, preHits.get());
            assertEquals(1, postHits.get());
            assertEquals(42.5, event1.getRespawnLocation().getX(), 1e-6);

            // 停用模块后，两个跨平台重生订阅必须自动注销，后续事件不再触发
            manager.disableModule("spawn");
            PlayerRespawnEvent event2 = new PlayerRespawnEvent(
                    player, initial, false, false, PlayerRespawnEvent.RespawnReason.DEATH);
            for (RegisteredListener rl : PlayerRespawnEvent.getHandlerList().getRegisteredListeners()) {
                rl.callEvent(event2);
            }
            scheduler.tick(1);
            assertEquals(1, preHits.get());
            assertEquals(1, postHits.get());
            assertEquals(0.5, event2.getRespawnLocation().getX(), 1e-6);

            respawnService.unregisterAll();
        } finally {
            HandlerList.unregisterAll();
        }
    }
}
