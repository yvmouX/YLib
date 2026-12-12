package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.action.ActionFactory;
import cn.yvmou.ylib.menu.action.ActionPipeline;
import cn.yvmou.ylib.menu.action.ActionResult;
import cn.yvmou.ylib.menu.action.ActionRouteMap;
import cn.yvmou.ylib.menu.action.MenuAction;
import cn.yvmou.ylib.menu.action.MenuActionParser;
import cn.yvmou.ylib.menu.internal.MenuActionsHolder;
import cn.yvmou.ylib.menu.internal.MenuItems;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import cn.yvmou.ylib.menu.spi.MenuEconomyProvider;
import cn.yvmou.ylib.menu.spi.MenuItemProvider;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.World;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.Deque;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Menu v2 M2 动作流水线全量单测：分键位路由优先级、游标式 delay + requireOpen + 防关闭重开串台、
 * if/else/deny/break/chance/random（含分支内 delay）、全部内置动作、开箱默认 MenuActionsHolder 与宿主覆写、自定义 ActionFactory。
 */
final class ActionPipelineTest {

    @BeforeAll
    static void installServer() {
        TestServer.install();
    }

    @AfterEach
    void tearDown() {
        Menus.shutdownAll();
        MenuActionParser.clearAll();
        MenuActionsHolder.clearAll();
        MenuSpiRegistry.clearAll();
        MenuScheduler.reset();
    }

    // ---------- 1. 分键位路由优先级 ----------

    @Test
    @DisplayName("ActionRouteMap：number_1..9 > number_key、ctrl_drop > drop、shift_* > 普通键 > all 完整优先级")
    void actionRouteMapPriority() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<String> trace = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "actions:\n"
                        + "  left: ['message: L']\n"
                        + "  shift_left: ['message: SL']\n"
                        + "  right: ['message: R']\n"
                        + "  drop: ['message: Q']\n"
                        + "  ctrl_drop: ['message: CQ']\n"
                        + "  number_1: ['message: N1']\n"
                        + "  number_9: ['message: N9']\n"
                        + "  number_key: ['message: N_ANY']\n"
                        + "  swap_offhand: ['message: F']\n"
                        + "  double_click: ['message: DBL']\n"
                        + "  all: ['message: ALL']\n"
        );
        ActionRouteMap routes = MenuActionParser.parseRoutes(plugin, yaml.get("actions"));
        assertFalse(routes.isEmpty());

        Player player = mockPlayer("Alice");
        RecordingActionContext ctx = new RecordingActionContext(plugin, player,
                MenuSession.of("act:route", player, 1800L));

        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.LEFT), -1).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.SHIFT_LEFT), -1).run(ctx);
        // shift_right 未配置时退化到 right
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.SHIFT_RIGHT), -1).run(ctx);
        // middle 未配置时退化到 all
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.MIDDLE), -1).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.DROP), -1).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.CONTROL_DROP), -1).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.NUMBER_KEY), 0).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.NUMBER_KEY), 8).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.NUMBER_KEY), 3).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.SWAP_OFFHAND), -1).run(ctx);
        routes.resolve(ClickType.of(org.bukkit.event.inventory.ClickType.DOUBLE_CLICK), -1).run(ctx);

        assertEquals(Arrays.asList(
                "msg:L", "msg:SL", "msg:R", "msg:ALL",
                "msg:Q", "msg:CQ", "msg:N1", "msg:N9", "msg:N_ANY",
                "msg:F", "msg:DBL"
        ), trace);

        // 键位别名归一化
        assertEquals("number_3", ActionRouteMap.normalizeRouteKey("num_3"));
        assertEquals("number_5", ActionRouteMap.normalizeRouteKey("hotbar-5"));
        assertEquals("number_7", ActionRouteMap.normalizeRouteKey("7"));
        assertEquals(ActionRouteMap.ROUTE_CTRL_DROP, ActionRouteMap.normalizeRouteKey("ctrl-q"));
        assertEquals(ActionRouteMap.ROUTE_SWAP_OFFHAND, ActionRouteMap.normalizeRouteKey("f"));
        assertEquals(ActionRouteMap.ROUTE_ALL, ActionRouteMap.normalizeRouteKey("*"));
    }

    // ---------- 2. 游标式 delay + requireOpen + 防关闭重开串台 ----------

    @Test
    @DisplayName("ActionPipeline：游标式 delay、requireOpen=true/false、离线拦截与防关闭重开跨代串台")
    void delayCursorRequireOpenAndAntiCrossGenerationReopen() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final Deque<Runnable> delayedQueue = new ArrayDeque<Runnable>();
        installFakeScheduler(plugin, delayedQueue, null);

        final List<String> trace = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));

        Player player = mockPlayer("Bob");
        MenuSession session = MenuSession.of("act:delay", player, 1800L);
        MenuSession.markOpenFor("act:delay", player.getUniqueId(), true);

        // 1) 基本顺序：before -> delay -> middle -> delay -> after
        YamlConfiguration y1 = new YamlConfiguration();
        y1.loadFromString(
                "actions:\n"
                        + "  - 'message: step1'\n"
                        + "  - 'delay: 10'\n"
                        + "  - 'message: step2'\n"
                        + "  - type: delay\n"
                        + "    ticks: 5\n"
                        + "    require_open: false\n"
                        + "  - 'message: step3'\n"
        );
        ActionPipeline pipeline = MenuActionParser.parsePipeline(plugin, y1.get("actions"));
        RecordingActionContext ctx = new RecordingActionContext(plugin, player, session);
        pipeline.run(ctx);

        assertEquals(Collections.singletonList("msg:step1"), trace);
        assertEquals(1, delayedQueue.size());

        // 推进第一段延迟（菜单仍开着）
        delayedQueue.pollFirst().run();
        assertEquals(Arrays.asList("msg:step1", "msg:step2"), trace);
        assertEquals(1, delayedQueue.size());

        // 关闭菜单，但第二段 delay 设置了 require_open: false -> 只要玩家仍在线就继续执行
        MenuSession.markOpenFor("act:delay", player.getUniqueId(), false);
        delayedQueue.pollFirst().run();
        assertEquals(Arrays.asList("msg:step1", "msg:step2", "msg:step3"), trace);

        // 2) require_open: true（默认）在关闭后阻止续跑
        trace.clear();
        MenuSession.markOpenFor("act:delay", player.getUniqueId(), true);
        ActionPipeline strictPipe = MenuActionParser.parsePipeline(plugin,
                Arrays.asList("message: start", "delay: 10", "message: should_not_run"));
        strictPipe.run(ctx);
        assertEquals(Collections.singletonList("msg:start"), trace);
        MenuSession.markOpenFor("act:delay", player.getUniqueId(), false);
        delayedQueue.pollFirst().run();
        assertEquals(Collections.singletonList("msg:start"), trace);

        // 3) 离线玩家阻止续跑（即便 require_open: false）
        trace.clear();
        ActionPipeline offlinePipe = MenuActionParser.parsePipeline(plugin, Arrays.asList(
                "message: pre",
                mapOf("type", "delay", "ticks", Integer.valueOf(5), "require_open", Boolean.FALSE),
                "message: post"
        ));
        offlinePipe.run(ctx);
        when(player.isOnline()).thenReturn(false);
        delayedQueue.pollFirst().run();
        assertEquals(Collections.singletonList("msg:pre"), trace);
        when(player.isOnline()).thenReturn(true);

        // 4) 防关闭重开同一菜单串台：打开 view1 -> 触发 delay -> 关闭并重开同 ID 菜单得 view2 -> 旧回调绝不在 view2 上续跑
        trace.clear();
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems);

            YamlConfiguration menuYaml = new YamlConfiguration();
            menuYaml.loadFromString(
                    "id: reopen_guard\n"
                            + "title: '&f防串台'\n"
                            + "layout:\n"
                            + "  - 'a........'\n"
                            + "items:\n"
                            + "  a:\n"
                            + "    material: DIAMOND\n"
                            + "    name: 'btn'\n"
            );
            Menus.loadYaml(plugin, "reopen_guard", menuYaml);

            Menus.open("reopen_guard", player);
            MenuView view1 = MenuRegistry.viewOf(player);
            assertNotNull(view1);

            ActionPipeline view1Pipe = MenuActionParser.parsePipeline(plugin,
                    Arrays.asList("message: v1_before", "delay: 20", "message: v1_stale_after"));
            view1Pipe.run(plugin, view1);
            assertEquals(Collections.singletonList("msg:v1_before"), trace);
            assertEquals(1, delayedQueue.size());

            // 玩家关闭后再次打开同一个菜单，产生新视图 view2（session.isOpen() 再次为 true！）
            Menus.open("reopen_guard", player);
            MenuView view2 = MenuRegistry.viewOf(player);
            assertNotNull(view2);
            assertNotSame(view1, view2);
            assertTrue(view2.session().isOpen());

            // 旧 view1 的延迟任务到期触发：OpenGuard 识别出当前视图已替换为 view2，拦截跨代续跑
            delayedQueue.pollFirst().run();
            assertEquals(Collections.singletonList("msg:v1_before"), trace,
                    "关闭重开同一菜单后，旧视图的延迟动作绝不能跨代误触发");
        }
    }

    // ---------- 3. 流程控制：if / else / deny / break / chance / random（含分支内 delay） ----------

    @Test
    @DisplayName("流程控制：if/else/deny/break/chance/random，且分支内含 delay 与 break 语义精确")
    void controlFlowWithNestedDelayAndBreak() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final Deque<Runnable> delayedQueue = new ArrayDeque<Runnable>();
        installFakeScheduler(plugin, delayedQueue, null);

        final List<String> trace = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));

        Player player = mockPlayer("Carol");
        when(player.hasPermission("vip.pass")).thenReturn(true);
        MenuSession session = MenuSession.of("act:flow", player, 1800L);
        MenuSession.markOpenFor("act:flow", player.getUniqueId(), true);
        RecordingActionContext ctx = new RecordingActionContext(plugin, player, session);

        // 1) if 分支内含 delay：先跑分支前段 -> delay -> 分支后段 -> 外层尾部
        YamlConfiguration yIf = new YamlConfiguration();
        yIf.loadFromString(
                "actions:\n"
                        + "  - 'message: outer_1'\n"
                        + "  - type: if\n"
                        + "    condition: 'perm:vip.pass'\n"
                        + "    then:\n"
                        + "      - 'message: then_1'\n"
                        + "      - 'delay: 5'\n"
                        + "      - 'message: then_2'\n"
                        + "    deny:\n"
                        + "      - 'message: denied'\n"
                        + "      - 'break'\n"
                        + "  - 'message: outer_2'\n"
        );
        ActionPipeline ifPipe = MenuActionParser.parsePipeline(plugin, yIf.get("actions"));
        ifPipe.run(ctx);
        assertEquals(Arrays.asList("msg:outer_1", "msg:then_1"), trace);
        delayedQueue.pollFirst().run();
        assertEquals(Arrays.asList("msg:outer_1", "msg:then_1", "msg:then_2", "msg:outer_2"), trace);

        // 2) 条件不满足走 deny + break：中止整条外层流水线，outer_2 不再执行
        trace.clear();
        when(player.hasPermission("vip.pass")).thenReturn(false);
        ifPipe.run(ctx);
        assertEquals(Arrays.asList("msg:outer_1", "msg:denied"), trace);

        // 3) chance（100% 走 then 含 delay；0% 走 else）
        trace.clear();
        YamlConfiguration yChance = new YamlConfiguration();
        yChance.loadFromString(
                "actions:\n"
                        + "  - type: chance\n"
                        + "    chance: '100%'\n"
                        + "    then:\n"
                        + "      - 'message: hit_1'\n"
                        + "      - 'delay: 2'\n"
                        + "      - 'message: hit_2'\n"
                        + "  - type: chance\n"
                        + "    chance: '0%'\n"
                        + "    then:\n"
                        + "      - 'message: never'\n"
                        + "    else:\n"
                        + "      - 'message: miss'\n"
        );
        MenuActionParser.parsePipeline(plugin, yChance.get("actions")).run(ctx);
        assertEquals(Collections.singletonList("msg:hit_1"), trace);
        delayedQueue.pollFirst().run();
        assertEquals(Arrays.asList("msg:hit_1", "msg:hit_2", "msg:miss"), trace);

        // 4) random（单分支 / 带权重分支含 delay）
        trace.clear();
        YamlConfiguration yRandom = new YamlConfiguration();
        yRandom.loadFromString(
                "actions:\n"
                        + "  - type: random\n"
                        + "    choices:\n"
                        + "      - weight: 10\n"
                        + "        actions:\n"
                        + "          - 'message: pick_1'\n"
                        + "          - 'delay: 3'\n"
                        + "          - 'message: pick_2'\n"
                        + "  - 'message: after_random'\n"
        );
        MenuActionParser.parsePipeline(plugin, yRandom.get("actions")).run(ctx);
        assertEquals(Collections.singletonList("msg:pick_1"), trace);
        delayedQueue.pollFirst().run();
        assertEquals(Arrays.asList("msg:pick_1", "msg:pick_2", "msg:after_random"), trace);
    }

    // ---------- 4. 全部内置动作覆盖 ----------

    @Test
    @DisplayName("内置动作：feedback/commands/open_menu带参/局部refresh/page/layout/meta/item/money")
    void allBuiltinActions() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<String> trace = new ArrayList<String>();
        final Map<String, Double> wallets = new HashMap<String, Double>();
        wallets.put("default", Double.valueOf(100.0D));
        wallets.put("gems", Double.valueOf(20.0D));

        Menus.actions(plugin, recordingActions(trace));
        Menus.economyProvider(plugin, new MenuEconomyProvider() {
            @Override
            public double balance(Player p, String currency) {
                String k = currency == null ? "default" : currency;
                Double v = wallets.get(k);
                return v == null ? 0.0D : v.doubleValue();
            }

            @Override
            public boolean withdraw(Player p, String currency, double amount) {
                String k = currency == null ? "default" : currency;
                wallets.put(k, Double.valueOf(balance(p, currency) - amount));
                return true;
            }

            @Override
            public boolean deposit(Player p, String currency, double amount) {
                String k = currency == null ? "default" : currency;
                wallets.put(k, Double.valueOf(balance(p, currency) + amount));
                return true;
            }
        });
        Menus.itemProvider(plugin, "ce", new MenuItemProvider() {
            @Override
            public ItemStack resolve(String id, MenuContext ctx) {
                return "pt:gift".equals(id) ? new ItemStack(Material.EMERALD) : null;
            }

            @Override
            public boolean matches(ItemStack stack, String id, MenuContext ctx) {
                return "pt:gift".equals(id) && stack != null && stack.getType() == Material.EMERALD;
            }
        });

        Player player = mockPlayer("Dave");
        World world = mock(World.class);
        Location loc = mock(Location.class);
        when(player.getWorld()).thenReturn(world);
        when(player.getLocation()).thenReturn(loc);

        PlayerInventory inv = mock(PlayerInventory.class);
        final ItemStack[] slots = new ItemStack[]{
                new ItemStack(Material.DIAMOND, 2),
                new ItemStack(Material.DIAMOND, 4),
                new ItemStack(Material.EMERALD, 3)
        };
        when(player.getInventory()).thenReturn(inv);
        when(inv.getStorageContents()).thenReturn(slots);
        when(inv.addItem(any(ItemStack[].class))).thenAnswer(invCall -> {
            ItemStack given = invCall.getArgument(0);
            trace.add("addItem:" + given.getType().name() + "x" + given.getAmount());
            return Collections.emptyMap();
        });

        MenuSession session = MenuSession.of("act:all", player, 1800L);
        RecordingActionContext ctx = new RecordingActionContext(plugin, player, session);
        ctx.pageCount = 5;
        ctx.layoutCount = 3;
        ctx.args.put("p", "2");
        ctx.args.put("l", "1");
        ctx.args.put("cost:tag", "15");
        ctx.args.put("targetTab", "weapons");

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "actions:\n"
                        + "  - '[message] Hello {player}'\n"
                        + "  - 'actionbar: Bar {arg.targetTab}'\n"
                        + "  - 'title: 主标题 | 副标题'\n"
                        + "  - 'sound: ui.button.click 0.7 1.2'\n"
                        + "  - 'player_command: /spawn {player}'\n"
                        + "  - 'console_command: /eco give {player} 10'\n"
                        + "  - open_menu: shop_main\n"
                        + "    args:\n"
                        + "      tab: '{arg.targetTab}'\n"
                        + "  - type: refresh\n"
                        + "    symbol: btn_buy\n"
                        + "  - type: refresh\n"
                        + "    slots: [1, 4]\n"
                        + "  - 'refresh_title'\n"
                        + "  - page: '{arg.p}'\n"
                        + "  - 'next_page'\n"
                        + "  - layout: '{arg.l}'\n"
                        + "  - type: layout\n"
                        + "    mode: next\n"
                        + "    wrap: true\n"
                        + "  - 'set_meta: flag=ready'\n"
                        + "  - 'inc_meta: clicks 3'\n"
                        + "  - 'remove_meta: temp'\n"
                        + "  - 'give_item: ce:pt:gift 2'\n"
                        + "  - 'take_item: DIAMOND 5'\n"
                        + "  - 'give_money: gems:5'\n"
                        + "  - 'take_money: {arg.cost:tag}'\n"
                        + "  - 'close'\n"
        );
        session.put("temp", "gone");

        MenuActionParser.parsePipeline(plugin, yaml.get("actions")).run(ctx);

        assertTrue(trace.contains("msg:Hello Dave"));
        assertTrue(trace.contains("ab:Bar weapons"));
        assertTrue(trace.contains("title:主标题|副标题|10,40,10"));
        assertTrue(trace.contains("sound:ui.button.click|0.7|1.2"));
        assertTrue(trace.contains("pcmd:spawn Dave"));
        assertTrue(trace.contains("ccmd:eco give Dave 10"));
        assertTrue(trace.contains("open:shop_main:{tab=weapons}"));
        assertTrue(trace.contains("addItem:EMERALDx2"));

        assertEquals(Collections.singletonList("btn_buy"), ctx.refreshedSymbols);
        assertEquals(1, ctx.refreshedSlotBatches.size());
        assertArrayEquals(new int[]{1, 4}, ctx.refreshedSlotBatches.get(0));
        assertEquals(1, ctx.refreshTitleCount);
        assertEquals(3, ctx.page()); // set to 2 -> next_page -> 3
        assertEquals(Arrays.asList(Integer.valueOf(1), Integer.valueOf(2)), ctx.switchedLayouts);
        assertEquals("ready", session.get("flag"));
        assertEquals(3.0D, ((Number) session.get("clicks")).doubleValue(), 1e-9);
        assertNull(session.get("temp"));
        assertEquals(25.0D, wallets.get("gems").doubleValue(), 1e-9);
        assertEquals(85.0D, wallets.get("default").doubleValue(), 1e-9);
        assertTrue(ctx.closed);

        // take_item 跨槽扣除 5 颗钻石（槽 0 清空、槽 1 从 4 剩 1）
        verify(inv).setItem(0, null);
        assertEquals(1, slots[1].getAmount());
        verify(inv).setItem(1, slots[1]);
    }

    // ---------- 5. 开箱默认 MenuActionsHolder 与宿主部分覆写 ----------

    @Test
    @DisplayName("MenuActionsHolder：开箱默认可执行反馈/命令/开菜单，宿主部分覆写其余方法自动回落默认")
    void defaultMenuActionsAndHostPartialOverride() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final Deque<Runnable> entityQueue = new ArrayDeque<Runnable>();
        final Deque<Runnable> globalQueue = new ArrayDeque<Runnable>();
        installFakeScheduler(plugin, entityQueue, globalQueue);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems);
            ConsoleCommandSender console = mock(ConsoleCommandSender.class);
            bukkit.when(Bukkit::getConsoleSender).thenReturn(console);
            bukkit.when(() -> Bukkit.dispatchCommand(eq(console), anyString())).thenReturn(true);

            // 注册一个可被 open_menu 默认打开的目标菜单
            YamlConfiguration targetYaml = new YamlConfiguration();
            targetYaml.loadFromString(
                    "id: target_menu\n"
                            + "title: '目标 {arg.from}'\n"
                            + "layout:\n"
                            + "  - 'a........'\n"
                            + "items:\n"
                            + "  a:\n"
                            + "    material: PAPER\n"
                            + "    name: 'ok'\n"
            );
            Menus.loadYaml(plugin, "target_menu", targetYaml);

            Player player = mockPlayer("Eve");
            Location loc = mock(Location.class);
            when(player.getLocation()).thenReturn(loc);

            // 未登记任何 Menus.actions(...) 时开箱默认即可工作
            MenuActions def = MenuActionsHolder.get(plugin);
            def.message(player, "&a开箱消息");
            def.title(player, "&e主", "&7副", 5, 20, 5);
            def.sound(player, "ENTITY_EXPERIENCE_ORB_PICKUP", 0.8F, 1.1F);
            def.playerCommand(player, "/help");
            def.consoleCommand("/say hi");
            def.openMenu(player, "target_menu", Collections.singletonMap("from", "hub"));

            verify(player).sendMessage(anyString());
            verify(player).sendTitle(anyString(), anyString(), eq(5), eq(20), eq(5));
            verify(player).playSound(eq(loc), eq(Sound.ENTITY_EXPERIENCE_ORB_PICKUP), eq(0.8F), eq(1.1F));
            assertEquals(1, entityQueue.size());
            entityQueue.pollFirst().run();
            verify(player).performCommand("help");
            assertEquals(1, globalQueue.size());
            globalQueue.pollFirst().run();
            bukkit.verify(() -> Bukkit.dispatchCommand(console, "say hi"));
            assertNotNull(MenuRegistry.viewOf(player));
            assertEquals("hub", MenuRegistry.viewOf(player).args().get("from"));

            // 宿主仅覆写 message：message 走宿主，sound 仍自动回落默认实现
            final List<String> hostMessages = new ArrayList<String>();
            Menus.actions(plugin, new MenuActions() {
                @Override
                public void message(Player viewer, String text) {
                    hostMessages.add("HOST:" + text);
                }
            });
            MenuActions overlaid = MenuActionsHolder.get(plugin);
            overlaid.message(player, "hello");
            overlaid.sound(player, "UI_BUTTON_CLICK", 0.5F, 1.0F);
            assertEquals(Collections.singletonList("HOST:hello"), hostMessages);
            verify(player).playSound(eq(loc), eq(Sound.UI_BUTTON_CLICK), eq(0.5F), eq(1.0F));
        }
    }

    // ---------- 6. 自定义 ActionFactory ----------

    @Test
    @DisplayName("自定义 ActionFactory：支持显式 type、Map 简写、字符串简写、插件隔离与清理")
    void customActionFactoryAndIsolation() throws Exception {
        Plugin pluginA = mock(Plugin.class);
        Plugin pluginB = mock(Plugin.class);
        final List<String> calls = new ArrayList<String>();

        ActionFactory dialogFactory = new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, final Map<String, Object> raw) {
                final String id = String.valueOf(raw.containsKey("dialog") ? raw.get("dialog") : raw.get("value"));
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        calls.add("dialog:" + ctx.resolveText(id));
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
        Menus.registerAction(pluginA, "open_dialog", dialogFactory);
        Menus.registerAction(null, "global_ping", (p, raw) -> ctx -> {
            calls.add("ping:" + raw.get("value"));
            return ActionResult.CONTINUE;
        });

        Player player = mockPlayer("Frank");
        RecordingActionContext ctxA = new RecordingActionContext(pluginA, player,
                MenuSession.of("act:custom", player, 1800L));
        ctxA.args.put("dlg", "confirm_buy");
        RecordingActionContext ctxB = new RecordingActionContext(pluginB, player,
                MenuSession.of("act:customB", player, 1800L));

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "actions:\n"
                        + "  - type: open_dialog\n"
                        + "    dialog: '{arg.dlg}'\n"
                        + "  - open_dialog: direct_map\n"
                        + "  - '[open_dialog] bracket_shorthand'\n"
                        + "  - 'open_dialog: colon_shorthand'\n"
        );
        MenuActionParser.parsePipeline(pluginA, yaml.get("actions")).run(ctxA);
        assertEquals(Arrays.asList(
                "dialog:confirm_buy",
                "dialog:direct_map",
                "dialog:bracket_shorthand",
                "dialog:colon_shorthand"
        ), calls);

        // pluginB 看不到 pluginA 的 open_dialog，但能回退全局 global_ping
        calls.clear();
        assertNull(MenuActionParser.parseAction(pluginB, "open_dialog: nope"));
        MenuActionParser.parsePipeline(pluginB, Collections.singletonList("global_ping: pong")).run(ctxB);
        assertEquals(Collections.singletonList("ping:pong"), calls);

        MenuActionParser.clear(pluginA);
        assertNull(MenuActionParser.factory(pluginA, "open_dialog"));
        assertNotNull(MenuActionParser.factory(pluginB, "global_ping"));
    }

    // ---------- 辅助 ----------

    private static Player mockPlayer(String name) {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn(name);
        when(p.isOnline()).thenReturn(true);
        return p;
    }

    private static void installFakeScheduler(Plugin plugin, final Deque<Runnable> entityQueue,
                                             final Deque<Runnable> globalQueue) {
        UniversalScheduler scheduler = mock(UniversalScheduler.class);
        UniversalTask dummyTask = mock(UniversalTask.class);
        when(scheduler.runLater(eq(plugin), any(Entity.class), any(Runnable.class), anyLong()))
                .thenAnswer(inv -> {
                    entityQueue.addLast(inv.getArgument(2));
                    return dummyTask;
                });
        when(scheduler.runTask(eq(plugin), any(Entity.class), any(Runnable.class)))
                .thenAnswer(inv -> {
                    entityQueue.addLast(inv.getArgument(2));
                    return dummyTask;
                });
        when(scheduler.runTask(eq(plugin), any(Runnable.class)))
                .thenAnswer(inv -> {
                    Deque<Runnable> target = globalQueue != null ? globalQueue : entityQueue;
                    target.addLast(inv.getArgument(1));
                    return dummyTask;
                });
        MenuScheduler.registerScheduler(plugin, scheduler);
    }

    private static MenuActions recordingActions(final List<String> trace) {
        return new MenuActions() {
            @Override
            public void message(Player viewer, String text) {
                trace.add("msg:" + text);
            }

            @Override
            public void actionBar(Player viewer, String text) {
                trace.add("ab:" + text);
            }

            @Override
            public void title(Player viewer, String title, String subtitle, int fadeIn, int stay, int fadeOut) {
                trace.add("title:" + title + "|" + subtitle + "|" + fadeIn + "," + stay + "," + fadeOut);
            }

            @Override
            public void sound(Player viewer, String sound, float volume, float pitch) {
                trace.add("sound:" + sound + "|" + volume + "|" + pitch);
            }

            @Override
            public void playerCommand(Player viewer, String command) {
                trace.add("pcmd:" + command);
            }

            @Override
            public void consoleCommand(String command) {
                trace.add("ccmd:" + command);
            }

            @Override
            public void openMenu(Player viewer, String menu, Map<String, String> args) {
                trace.add("open:" + menu + ":" + args);
            }
        };
    }

    private static Map<String, Object> mapOf(Object... kv) {
        Map<String, Object> map = new LinkedHashMap<String, Object>();
        for (int i = 0; i + 1 < kv.length; i += 2) {
            map.put(String.valueOf(kv[i]), kv[i + 1]);
        }
        return map;
    }

    private static void mockInventoryAndItems(MockedStatic<Bukkit> bukkit, MockedStatic<MenuItems> menuItems) {
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString()))
                .thenAnswer(call -> {
                    Inventory inv = mock(Inventory.class);
                    when(inv.getHolder()).thenReturn(call.getArgument(0));
                    return inv;
                });
        menuItems.when(() -> MenuItems.render(any(Material.class), any(), any()))
                .thenAnswer(call -> new ItemStack((Material) call.getArgument(0)));
        menuItems.when(() -> MenuItems.decorate(any(ItemStack.class), any(), any()))
                .thenAnswer(call -> call.getArgument(0));
    }

    private static final class RecordingActionContext implements ActionContext {
        final Plugin plugin;
        final Player viewer;
        final MenuSession session;
        final Map<String, String> args = new LinkedHashMap<String, String>();
        final List<String> refreshedSymbols = new ArrayList<String>();
        final List<int[]> refreshedSlotBatches = new ArrayList<int[]>();
        final List<Integer> switchedLayouts = new ArrayList<Integer>();
        int pageCount = -1;
        int layoutIndex;
        int layoutCount = 1;
        int refreshCount;
        int refreshTitleCount;
        boolean closed;

        RecordingActionContext(Plugin plugin, Player viewer, MenuSession session) {
            this.plugin = plugin;
            this.viewer = viewer;
            this.session = session;
        }

        @Override
        public Player viewer() {
            return viewer;
        }

        @Override
        public MenuSession session() {
            return session;
        }

        @Override
        public int page() {
            return session.page();
        }

        @Override
        public void page(int page) {
            session.page(page);
        }

        @Override
        public InventoryClickEvent event() {
            return null;
        }

        @Override
        public void close() {
            closed = true;
        }

        @Override
        public void refresh() {
            refreshCount++;
        }

        @Override
        public Map<String, String> args() {
            return args;
        }

        @Override
        public Plugin plugin() {
            return plugin;
        }

        @Override
        public int pageCount() {
            return pageCount;
        }

        @Override
        public int layoutIndex() {
            return layoutIndex;
        }

        @Override
        public int layoutCount() {
            return layoutCount;
        }

        @Override
        public void refreshSymbol(String symbol) {
            refreshedSymbols.add(symbol);
        }

        @Override
        public void refreshSlots(int... slots) {
            refreshedSlotBatches.add(slots);
        }

        @Override
        public void refreshTitle() {
            refreshTitleCount++;
        }

        @Override
        public void switchLayout(int index) {
            this.layoutIndex = index;
            switchedLayouts.add(Integer.valueOf(index));
        }
    }
}
