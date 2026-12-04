package cn.yvmou.ylib.module;

import cn.yvmou.ylib.command.CommandManager;
import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.tree.CommandNode;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.scheduler.TestScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Server;
import org.bukkit.event.Listener;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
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
        TestScheduler scheduler = TestScheduler.immediate();

        ModuleManagerImpl manager = new ModuleManagerImpl(plugin, logger, commandManager, () -> scheduler, false);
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
        TestScheduler scheduler = TestScheduler.immediate();
        ModuleManagerImpl manager = new ModuleManagerImpl(plugin, logger, commandManager, () -> scheduler, false);

        AtomicBoolean rolledBack = new AtomicBoolean(false);
        final UniversalTask[] leakedTask = new UniversalTask[1];

        PluginModule broken = new PluginModule("broken") {
            @Override
            protected void onEnable(ModuleContext context) {
                context.registerCommand(CommandNode.literal("broken_cmd"));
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
        TestScheduler scheduler = TestScheduler.immediate();
        ModuleManagerImpl manager = new ModuleManagerImpl(plugin, logger, commandManager, () -> scheduler, false);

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
}
