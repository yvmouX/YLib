package cn.yvmou.ylib.plugin;

import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.client.ClientPlatform;
import cn.yvmou.ylib.client.ClientProfile;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.database.DatabaseConfig;
import cn.yvmou.ylib.database.DatabasePoolSnapshot;
import cn.yvmou.ylib.input.ChatInput;
import cn.yvmou.ylib.input.internal.InputRegistry;
import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuBuilder;
import cn.yvmou.ylib.menu.MenuConfigException;
import cn.yvmou.ylib.menu.MenuTemplate;
import cn.yvmou.ylib.menu.Menus;
import cn.yvmou.ylib.messaging.CrossServerBus;
import cn.yvmou.ylib.messaging.CrossServerConfig;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import cn.yvmou.ylib.scheduler.TestScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.entity.Player;
import org.bukkit.event.player.AsyncPlayerChatEvent;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.event.server.PluginDisableEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.lang.reflect.Proxy;
import java.nio.file.Path;
import java.sql.ResultSet;
import java.sql.Statement;
import java.util.Collections;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class MultiPluginIsolationTest {

    @AfterEach
    void cleanup() {
        YLib.shutdownAll();
        SharedEventBridge.detachSharedPlugin();
        ClientProfileService.get().clear();
        Menus.shutdownAll();
        ChatInput.shutdownAll();
    }

    @Test
    void disablingOnePluginReleasesOnlyItsOwnResourcesWithoutAffectingOthers(@TempDir Path tempDir) throws Exception {
        Plugin pluginA = mockPlugin("PluginA", "1.0.0", new File(tempDir.toFile(), "PluginA"));
        Plugin pluginB = mockPlugin("PluginB", "2.1.0", new File(tempDir.toFile(), "PluginB"));
        TestScheduler schedA = TestScheduler.immediate();
        TestScheduler schedB = TestScheduler.immediate();

        YLib ctxA = YLib.init(pluginA, schedA);
        YLib ctxB = YLib.init(pluginB, schedB);

        assertNotSame(ctxA, ctxB);
        assertSame(ctxA, YLib.of(pluginA));
        assertSame(ctxB, YLib.of(pluginB));
        assertEquals(2, YLib.contexts().size());

        // 1. Logger debug 开关按插件完全隔离（默认 true，关闭 A 不影响 B）
        ctxA.setLoggerDebug(false);
        assertFalse(ctxA.isLoggerDebug());
        assertFalse(ctxA.getLogger().isDebug());
        assertTrue(ctxB.isLoggerDebug());
        assertTrue(ctxB.getLogger().isDebug());

        // 2. 菜单注册隔离 + 跨插件重名 menuId 保护
        MenuTemplate menuA = simpleMenu("menu_alpha", "Alpha");
        MenuTemplate menuB = simpleMenu("menu_beta", "Beta");
        Menus.register(pluginA, menuA);
        Menus.register(pluginB, menuB);
        assertNotNull(Menus.definitionOf("menu_alpha"));
        assertNotNull(Menus.definitionOf("menu_beta"));
        assertThrows(MenuConfigException.class, () ->
                Menus.register(pluginB, simpleMenu("menu_alpha", "Conflict")));

        // 3. 聊天输入隔离
        ChatInput.init(pluginA, schedA);
        ChatInput.init(pluginB, schedB);
        Player playerA = mockPlayer("Alice");
        Player playerB = mockPlayer("Bob");
        AtomicReference<String> answerA = new AtomicReference<String>();
        AtomicReference<String> answerB = new AtomicReference<String>();

        ChatInput.of(pluginA, playerA)
                .prompt("A请输入")
                .onAnswer(answerA::set)
                .ask();
        ChatInput.of(pluginB, playerB)
                .prompt("B请输入")
                .onAnswer(answerB::set)
                .ask();

        // 4. 数据库句柄按插件隔离（各自独立 SQLite 文件）
        Database dbA = ctxA.createDatabase(DatabaseConfig.sqlite(new File(tempDir.toFile(), "a.db")).build());
        Database dbB = ctxB.createDatabase(DatabaseConfig.sqlite(new File(tempDir.toFile(), "b.db")).build());
        dbA.open();
        dbB.open();
        assertTrue(dbA.isOpen());
        assertTrue(dbB.isOpen());
        assertEquals(2, YLib.getDatabasePoolSnapshot().totalSqliteDatabases());

        // 5. 调度任务隔离
        AtomicInteger ticksA = new AtomicInteger(0);
        AtomicInteger ticksB = new AtomicInteger(0);
        UniversalTask taskA = schedA.runTimer(pluginA, ticksA::incrementAndGet, 5L, 5L);
        UniversalTask taskB = schedB.runTimer(pluginB, ticksB::incrementAndGet, 5L, 5L);
        assertFalse(taskA.isCancelled());
        assertFalse(taskB.isCancelled());

        // === 仅卸载 PluginA ===
        YLib.shutdown(pluginA);

        // PluginA 上下文被彻底移除，PluginB 毫发无损
        assertNull(YLib.find(pluginA));
        assertThrows(IllegalStateException.class, () -> YLib.of(pluginA));
        assertSame(ctxB, YLib.of(pluginB));
        assertEquals(1, YLib.contexts().size());

        // PluginA 菜单被注销，PluginB 菜单保留
        assertNull(Menus.definitionOf("menu_alpha"));
        assertNotNull(Menus.definitionOf("menu_beta"));

        // PluginA 的聊天输入已静默清除，PluginB 的提问仍正常接收回复
        InputRegistry sharedDispatcher = new InputRegistry();
        AsyncPlayerChatEvent chatA = new AsyncPlayerChatEvent(true, playerA, "helloA", Collections.<Player>emptySet());
        AsyncPlayerChatEvent chatB = new AsyncPlayerChatEvent(true, playerB, "helloB", Collections.<Player>emptySet());
        sharedDispatcher.onChat(chatA);
        sharedDispatcher.onChat(chatB);
        assertFalse(chatA.isCancelled());
        assertNull(answerA.get());
        assertTrue(chatB.isCancelled());
        assertEquals("helloB", answerB.get());

        // PluginA 的 SQLite 连接已关闭，PluginB 的 SQLite 连接依然可用
        assertFalse(dbA.isOpen());
        assertTrue(dbB.isOpen());
        Integer probe = dbB.withConnection(conn -> {
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT 42")) {
                return rs.next() ? Integer.valueOf(rs.getInt(1)) : Integer.valueOf(0);
            }
        });
        assertEquals(Integer.valueOf(42), probe);
        DatabasePoolSnapshot afterSnap = YLib.getDatabasePoolSnapshot();
        assertEquals(1, afterSnap.totalSqliteDatabases());
        assertEquals(1, afterSnap.sqliteDatabases().get(0).attachedPlugins().size());
        assertEquals("PluginB", afterSnap.sqliteDatabases().get(0).attachedPlugins().get(0));

        // PluginA 任务已取消，PluginB 任务仍按周期执行
        assertTrue(taskA.isCancelled());
        assertFalse(taskB.isCancelled());
        schedA.tick(10L);
        schedB.tick(10L);
        assertEquals(0, ticksA.get());
        assertTrue(ticksB.get() >= 2);
    }

    @Test
    void runtimeListenerDefersCleanupPastOnDisableAndDispatchesQuitBeforeClearingProfile(@TempDir Path tempDir) throws Exception {
        Plugin runtimePlugin = mockPlugin("YLib", "2.0.0", new File(tempDir.toFile(), "YLib"));
        Plugin pluginA = mockPlugin("PluginA", "1.0.0", new File(tempDir.toFile(), "PluginA"));
        Plugin pluginB = mockPlugin("PluginB", "2.0.0", new File(tempDir.toFile(), "PluginB"));
        Plugin pluginC = mockPlugin("PluginC", "3.0.0", new File(tempDir.toFile(), "PluginC"));

        SharedEventBridge.attachSharedPlugin(runtimePlugin);
        TestScheduler runtimeSched = TestScheduler.manual();
        YLibRuntimeListener listener = new YLibRuntimeListener(runtimePlugin, runtimeSched, () -> false);

        YLib ctxA = YLib.init(pluginA, TestScheduler.immediate());
        YLib ctxB = YLib.init(pluginB, TestScheduler.immediate());
        YLib ctxC = YLib.init(pluginC, TestScheduler.immediate());
        Database dbA = ctxA.createDatabase(DatabaseConfig.sqlite(new File(tempDir.toFile(), "runtime_a.db")).build());
        Database dbB = ctxB.createDatabase(DatabaseConfig.sqlite(new File(tempDir.toFile(), "runtime_b.db")).build());
        dbA.open();
        dbB.open();
        assertEquals(3, YLib.contexts().size());

        // 1. 复现 Paper/Canvas 真实卸载顺序：先派发 PluginDisableEvent（此时 isEnabled 仍为 true），随后才执行 plugin.onDisable()
        listener.onPluginDisable(new PluginDisableEvent(pluginA));
        assertNotNull(YLib.find(pluginA), "PluginDisableEvent 触发时绝不可提前销毁业务插件上下文");
        assertTrue(dbA.isOpen(), "业务插件 onDisable() 执行前数据库句柄必须保持打开，避免 Database is not open");
        Integer aliveProbe = dbA.withConnection(conn -> {
            try (Statement st = conn.createStatement(); ResultSet rs = st.executeQuery("SELECT 7")) {
                return rs.next() ? Integer.valueOf(rs.getInt(1)) : Integer.valueOf(0);
            }
        });
        assertEquals(Integer.valueOf(7), aliveProbe);

        // 模拟插件进入 onDisable()（isEnabled 变为 false），且遗漏手动调用 YLib.shutdown(pluginA)
        when(pluginA.isEnabled()).thenReturn(false);
        runtimeSched.tick(1L);
        assertNull(YLib.find(pluginA), "延迟 1 tick 兜底应自动回收已卸载且未手动 shutdown 的插件上下文");
        assertFalse(dbA.isOpen(), "延迟 1 tick 兜底应释放已卸载插件的数据库连接租约");
        assertNotNull(YLib.find(pluginB));
        assertTrue(dbB.isOpen());

        // 2. 若插件在延迟兜底触发前已重新启用（isEnabled 仍为 true），绝不误伤活跃上下文
        listener.onPluginDisable(new PluginDisableEvent(pluginC));
        runtimeSched.tick(1L);
        assertNotNull(YLib.find(pluginC), "重新启用或仍处于启用态的插件不可被延迟兜底误杀");

        // 3. 停服阶段（serverStopping=true）不提前清理也不调度延迟任务，保障业务插件 onDisable() 正常落盘
        TestScheduler stoppingSched = TestScheduler.manual();
        YLibRuntimeListener stoppingListener = new YLibRuntimeListener(runtimePlugin, stoppingSched, () -> true);
        stoppingListener.onPluginDisable(new PluginDisableEvent(pluginB));
        assertNotNull(YLib.find(pluginB));
        assertTrue(dbB.isOpen());
        when(pluginB.isEnabled()).thenReturn(false);
        stoppingSched.tick(5L);
        assertNotNull(YLib.find(pluginB), "停服阶段由插件自身 onDisable() 与随后的 YLibPlugin#onDisable 回收，不应由延迟任务干预");

        // 4. 收到自身 YLib 卸载事件时由 YLibPlugin#onDisable 接管，监听器不提前误删
        listener.onPluginDisable(new PluginDisableEvent(runtimePlugin));
        assertNotNull(YLib.find(pluginB));

        // 5. PlayerQuitEvent 先派发 SharedEventBridge 钩子（仍可读取画像），再回收 ClientProfileService
        Player pePlayer = mockPlayer("PE_Tester");
        UUID sessionUuid = pePlayer.getUniqueId();
        UUID unifiedUuid = UUID.randomUUID();
        ClientProfileService.get().putProfile(ClientProfile.builder(sessionUuid, ClientPlatform.PE_BEDROCK)
                .platformUid("uid-777")
                .unifiedUuid(unifiedUuid)
                .build());

        AtomicReference<UUID> unifiedSeenDuringQuitHook = new AtomicReference<UUID>();
        AutoCloseable handle = SharedEventBridge.registerQuitHook(p ->
                unifiedSeenDuringQuitHook.set(ClientProfileService.get().getUnifiedUuid(p.getUniqueId())));
        assertNotNull(handle);
        assertEquals(1, SharedEventBridge.getQuitHookCount());

        listener.onPlayerQuit(new PlayerQuitEvent(pePlayer, "left"));

        assertEquals(unifiedUuid, unifiedSeenDuringQuitHook.get(),
                "Quit 钩子执行期间应仍能读取到玩家的 Unified UUID 画像");
        assertNull(ClientProfileService.get().getAuthoritativeProfile(sessionUuid),
                "Quit 处理完成后应回收权威客户端画像");
        assertEquals(sessionUuid, ClientProfileService.get().getUnifiedUuid(sessionUuid),
                "Quit 处理完成后应回收 Unified UUID 绑定");
    }

    @Test
    void shutdownImmediatelyClosesOpenMenusWithoutSchedulingOnDisablingPlugin(@TempDir Path tempDir) {
        ensureTestBukkitServer();

        Plugin pluginA = mockPlugin("MenuPluginA", "1.0.0", new File(tempDir.toFile(), "MenuPluginA"));
        // 使用 manual 调度器：若 shutdown 误把 closeInventory 排到下一 tick，cancelAllTasks 会把它直接取消导致 closeInventory 永不触发
        TestScheduler manualSched = TestScheduler.manual();
        YLib.init(pluginA, manualSched);

        MenuTemplate menuA = simpleMenu("shutdown_close_menu", "ShutdownClose");
        Menus.register(pluginA, menuA);

        Player viewer = mockPlayer("ViewerA");
        Menus.open(menuA, viewer);
        verify(viewer, times(1)).openInventory(any(Inventory.class));
        verify(viewer, never()).closeInventory();

        YLib.shutdown(pluginA);

        verify(viewer, times(1)).closeInventory();
    }

    @Test
    void reloadReplacesClosedDatabaseAndStoppedCrossServerBusReferences(@TempDir Path tempDir) throws Exception {
        Plugin plugin = mockPlugin("YCalendar", "1.0.0", new File(tempDir.toFile(), "YCalendar"));
        YLib ctx = YLib.init(plugin, TestScheduler.immediate());

        Database db1 = ctx.createDatabase(DatabaseConfig.sqlite(new File(tempDir.toFile(), "v1.db")).build());
        db1.open();
        assertSame(db1, ctx.getDatabase());

        // 模拟 /reload：关闭旧库并创建新库，YLib.getDatabase() 必须更新为新句柄而非停留在已关闭的旧句柄
        db1.close();
        assertFalse(db1.isOpen());

        Database db2 = ctx.createDatabase(DatabaseConfig.sqlite(new File(tempDir.toFile(), "v2.db")).build());
        db2.open();
        assertSame(db2, ctx.getDatabase());
        assertTrue(ctx.getDatabase().isOpen());

        // 同样验证 CrossServerBus 停止并重建时刷新引用，且自动沿用新的 db2
        CrossServerBus bus1 = ctx.createCrossServerBus(CrossServerConfig.mysqlPoll("srv-1").build());
        bus1.start();
        assertSame(bus1, ctx.getCrossServerBus());
        assertTrue(bus1.isRunning());

        bus1.close();
        assertFalse(bus1.isRunning());

        CrossServerBus bus2 = ctx.createCrossServerBus(CrossServerConfig.mysqlPoll("srv-1").build());
        bus2.start();
        assertSame(bus2, ctx.getCrossServerBus());
        assertTrue(bus2.isRunning());

        YLib.shutdown(plugin);
        assertFalse(db2.isOpen());
        assertFalse(bus2.isRunning());
    }

    private static synchronized void ensureTestBukkitServer() {
        if (Bukkit.getServer() != null) {
            return;
        }
        Server server = (Server) Proxy.newProxyInstance(
                MultiPluginIsolationTest.class.getClassLoader(),
                new Class<?>[]{Server.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getLogger".equals(name)) {
                        return java.util.logging.Logger.getLogger("YLibPluginTest");
                    }
                    if ("getName".equals(name)) {
                        return "YLibPluginTest";
                    }
                    if ("toString".equals(name)) {
                        return "YLibPluginTestServer";
                    }
                    if ("createInventory".equals(name)) {
                        Inventory inv = mock(Inventory.class);
                        if (args != null && args.length > 0 && args[0] instanceof InventoryHolder) {
                            when(inv.getHolder()).thenReturn((InventoryHolder) args[0]);
                        }
                        when(inv.getSize()).thenReturn(Integer.valueOf(9));
                        return inv;
                    }
                    Class<?> ret = method.getReturnType();
                    if (!ret.isPrimitive()) {
                        return null;
                    }
                    if (ret == boolean.class) return Boolean.FALSE;
                    if (ret == int.class) return Integer.valueOf(0);
                    if (ret == long.class) return Long.valueOf(0L);
                    if (ret == float.class) return Float.valueOf(0F);
                    if (ret == double.class) return Double.valueOf(0D);
                    if (ret == char.class) return Character.valueOf('\0');
                    if (ret == byte.class) return Byte.valueOf((byte) 0);
                    if (ret == short.class) return Short.valueOf((short) 0);
                    return null;
                }
        );
        Bukkit.setServer(server);
    }

    private static Plugin mockPlugin(String name, String version, File dataFolder) {
        Plugin plugin = mock(Plugin.class);
        PluginDescriptionFile desc = new PluginDescriptionFile(name, version, "com.example." + name);
        when(plugin.getName()).thenReturn(name);
        when(plugin.getDescription()).thenReturn(desc);
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger(name));
        when(plugin.isEnabled()).thenReturn(true);
        return plugin;
    }

    private static Player mockPlayer(String name) {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        return player;
    }

    private static MenuTemplate simpleMenu(final String id, final String title) {
        return new MenuTemplate() {
            @Override
            public String menuId() {
                return id;
            }

            @Override
            public String title() {
                return title;
            }

            @Override
            public String[] layout() {
                return new String[]{"........."};
            }

            @Override
            public void declare(MenuBuilder menu) {
                menu.symbol('.', "bg").of(Items.of(Material.STONE)).visible(ctx -> false);
            }
        };
    }
}
