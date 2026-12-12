package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.bedrock.BedrockClients;
import cn.yvmou.ylib.menu.action.MenuActionParser;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import cn.yvmou.ylib.menu.internal.MenuActionsHolder;
import cn.yvmou.ylib.menu.internal.MenuItems;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import cn.yvmou.ylib.menu.spi.MenuBackground;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.spi.MenuTitleDecorator;
import cn.yvmou.ylib.menu.spi.MenuTitleUpdater;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.event.inventory.InventoryCloseEvent;
import org.bukkit.event.inventory.InventoryOpenEvent;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.event.player.PlayerQuitEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.mockito.MockedStatic;

import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.lang.reflect.Constructor;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyLong;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.ArgumentMatchers.eq;
import static org.mockito.ArgumentMatchers.isNull;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.mockStatic;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

/**
 * Menu v2 M3 纯 YAML 引擎与混合模式全量单测：
 * loadYaml/loadFile/loadDirectory（单文件错误隔离 + 热重载）、混合模式未声明静态符号与未知符号回退、
 * 多容器类型（HOPPER/DISPENSER/CHEST）、多布局同/异尺寸无损切换且抑制伪 onClose/onOpen、
 * 直接槽位 slots、多态条件 icons 优先级与独立 actions、帧动画/定时刷新及关闭自动取消句柄、
 * background 位图底板与基岩回退、生命周期事件（open/deny/close/catch/page_change）、args 展开与 shutdown(plugin) 隔离。
 */
final class YamlMenuEngineTest {

    @BeforeAll
    static void installServer() {
        TestServer.install();
    }

    @AfterEach
    void tearDown() {
        Menus.shutdownAll();
        BedrockClients.clearDetectors();
    }

    // ---------- 1. 纯 YAML 加载、目录隔离扫描与磁盘热重载 ----------

    @Test
    @DisplayName("纯 YAML：loadFile / loadDirectory 单文件错隔离与热重载原地刷新保 session")
    void pureYamlLoadDirectoryIsolationAndHotReload(@TempDir Path tempDir) throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<String> warnings = new ArrayList<String>();
        Menus.logger(plugin, warnings::add);

        File root = tempDir.toFile();
        File subDir = new File(root, "shops");
        assertTrue(subDir.mkdirs());

        File validFile = new File(root, "hub.yml");
        writeUtf8(validFile,
                "id: hub_main\n"
                        + "title: '&b大厅 V1'\n"
                        + "layout:\n"
                        + "  - 'a........'\n"
                        + "items:\n"
                        + "  a:\n"
                        + "    material: DIAMOND\n"
                        + "    name: '&a版本一'\n"
        );
        File nestedValid = new File(subDir, "vip.yaml");
        writeUtf8(nestedValid,
                "title: '&eVIP 商店'\n"
                        + "layout:\n"
                        + "  - 'v........'\n"
                        + "items:\n"
                        + "  v:\n"
                        + "    material: GOLD_INGOT\n"
                        + "    name: '&6VIP'\n"
        );
        // 坏文件：布局缺行（空布局）且语法/校验失败，必须隔离不影响其他两个菜单
        File brokenFile = new File(subDir, "broken.yml");
        writeUtf8(brokenFile,
                "id: broken_menu\n"
                        + "layout:\n"
                        + "  - 'short'\n"
        );

        List<MenuDefinition> loaded = Menus.loadDirectory(plugin, root);
        assertEquals(2, loaded.size());
        assertNotNull(Menus.definitionOf("hub_main"));
        assertNotNull(Menus.definitionOf("shops/vip"));
        assertNull(Menus.definitionOf("broken_menu"));
        assertFalse(warnings.isEmpty(), "坏文件应记录告警日志");

        // 打开 hub_main，写入 session 状态后修改磁盘文件热重载
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);

            Player player = mockPlayer("Alice");
            MenuSession session = Menus.open("hub_main", player);
            session.put("tab", "fav");
            MenuView view = MenuRegistry.viewOf(player);
            assertNotNull(view);
            assertEquals(Material.DIAMOND, view.renderedAt(0).stack().getType());

            writeUtf8(validFile,
                    "id: hub_main\n"
                            + "title: '&b大厅 V2'\n"
                            + "layout:\n"
                            + "  - 'a........'\n"
                            + "items:\n"
                            + "  a:\n"
                            + "    material: EMERALD\n"
                            + "    name: '&a版本二'\n"
            );

            MenuDefinition reloaded = Menus.reload(plugin, "hub_main");
            assertNotNull(reloaded);
            assertSame(reloaded, view.definition());
            assertEquals(Material.EMERALD, view.renderedAt(0).stack().getType());
            assertEquals("fav", view.session().get("tab"), "同尺寸热重载必须保留 session");
        }
    }

    // ---------- 2. 混合模式（@MenuConfig）：未声明静态符号与未知符号回退 ----------

    @MenuConfig(path = "gui/hybrid.yml", version = 1)
    private static final class HybridMenu implements MenuTemplate {
        @Override
        public String[] layout() {
            return new String[]{"#a#######"};
        }

        @Override
        public String title() {
            return "&f混合菜单";
        }

        @Override
        public void declare(MenuBuilder b) {
            b.symbol('#', "border").of(Items.filler());
            b.symbol('a', "main_btn").of(Items.of(Material.PAPER).name("&f主按钮"));
        }
    }

    @Test
    @DisplayName("混合模式 @MenuConfig：支持 YAML 未声明静态符号与直接槽位，未知符号仍整份回退代码布局")
    void hybridModeExtraStaticSymbolsAndUnknownFallback(@TempDir Path tempDir) throws Exception {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        final List<String> trace = new ArrayList<String>();
        final List<String> warnings = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));
        Menus.logger(plugin, warnings::add);

        // Case A：YAML 布局里新增了未在 Java declare() 声明的静态符号 x，且给出 items.x 完整定义与动作
        File cfgFile = new File(tempDir.toFile(), "gui/hybrid.yml");
        assertTrue(cfgFile.getParentFile().mkdirs());
        writeUtf8(cfgFile,
                "version: 1\n"
                        + "layout:\n"
                        + "  - '#a#x#####'\n"
                        + "items:\n"
                        + "  border:\n"
                        + "    material: GRAY_STAINED_GLASS_PANE\n"
                        + "    name: ' '\n"
                        + "    lore: []\n"
                        + "  main_btn:\n"
                        + "    icons:\n"
                        + "      - material: DIAMOND\n"
                        + "        name: '&b覆盖后的主按钮'\n"
                        + "  x:\n"
                        + "    material: EMERALD\n"
                        + "    name: '&a额外静态按钮'\n"
                        + "    actions:\n"
                        + "      - 'message: clicked_extra_x'\n"
        );

        HybridMenu template = new HybridMenu();
        MenuDefinition def = Menus.register(plugin, template);
        assertEquals("x", def.symbolAt(0, 3));

        // 校验 fillMissing 不会因为 main_btn 改写为 v2 icons 而把旧版 material 回写进磁盘
        YamlConfiguration onDisk = YamlConfiguration.loadConfiguration(cfgFile);
        assertFalse(onDisk.contains("items.main_btn.material"),
                "改写为 v2 icons 的配置项不应被 fillMissing 回写旧 default material");

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);
            Player player = mockPlayer("Alice");
            Menus.open(template, player);
            MenuView view = MenuRegistry.viewOf(player);
            assertEquals(Material.DIAMOND, view.renderedAt(1).stack().getType());
            assertEquals(Material.EMERALD, view.renderedAt(3).stack().getType());

            click(registry(), view, 3, org.bukkit.event.inventory.ClickType.LEFT);
            assertEquals(Collections.singletonList("msg:clicked_extra_x"), trace);
        }

        // Case B：YAML layout 引用既未在 Java 声明又未在 YAML items/icons 定义的未知符号 z -> 整份回退代码布局
        warnings.clear();
        writeUtf8(cfgFile,
                "version: 1\n"
                        + "layout:\n"
                        + "  - '#a#z#####'\n"
                        + "items:\n"
                        + "  border:\n"
                        + "    material: GRAY_STAINED_GLASS_PANE\n"
                        + "    name: ' '\n"
                        + "    lore: []\n"
                        + "  main_btn:\n"
                        + "    material: PAPER\n"
                        + "    name: '&f主按钮'\n"
                        + "    lore: []\n"
        );
        MenuDefinition reloaded = Menus.reload(plugin, template);
        assertEquals("#", reloaded.symbolAt(0, 3), "引用完全未知符号 z 时应整份回退代码布局");
        assertTrue(containsText(warnings, "回退"), "未知符号回退应产生警告");
    }

    // ---------- 3. 多容器类型 HOPPER / DISPENSER / CHEST ----------

    @Test
    @DisplayName("多容器类型：HOPPER(5x1) / DISPENSER(3x3) / CHEST(9xN) 正确创建与行列校验")
    void multipleContainerTypes() throws Exception {
        Plugin plugin = mock(Plugin.class);

        YamlConfiguration hopperYaml = new YamlConfiguration();
        hopperYaml.loadFromString(
                "id: c_hopper\n"
                        + "type: HOPPER\n"
                        + "title: '漏斗菜单'\n"
                        + "layout:\n"
                        + "  - 'a.b.c'\n"
                        + "items:\n"
                        + "  a: { material: APPLE }\n"
                        + "  b: { material: BREAD }\n"
                        + "  c: { material: CARROT }\n"
        );
        YamlConfiguration dispenserYaml = new YamlConfiguration();
        dispenserYaml.loadFromString(
                "id: c_dispenser\n"
                        + "type: DISPENSER\n"
                        + "title: '3x3菜单'\n"
                        + "layout:\n"
                        + "  - 'a.a'\n"
                        + "  - '.b.'\n"
                        + "  - 'a.a'\n"
                        + "items:\n"
                        + "  a: { material: IRON_INGOT }\n"
                        + "  b: { material: DIAMOND }\n"
        );
        YamlConfiguration chestYaml = new YamlConfiguration();
        chestYaml.loadFromString(
                "id: c_chest\n"
                        + "type: CHEST\n"
                        + "title: '箱子菜单'\n"
                        + "layout:\n"
                        + "  - 'a........'\n"
                        + "  - '.........'\n"
                        + "items:\n"
                        + "  a: { material: EMERALD }\n"
        );

        MenuDefinition hopperDef = Menus.loadYaml(plugin, "c_hopper", hopperYaml);
        MenuDefinition dispDef = Menus.loadYaml(plugin, "c_dispenser", dispenserYaml);
        MenuDefinition chestDef = Menus.loadYaml(plugin, "c_chest", chestYaml);

        assertEquals(MenuContainerType.HOPPER, hopperDef.containerType());
        assertEquals(5, hopperDef.size());
        assertEquals(MenuContainerType.DISPENSER, dispDef.containerType());
        assertEquals(9, dispDef.size());
        assertEquals(MenuContainerType.CHEST, chestDef.containerType());
        assertEquals(18, chestDef.size());

        // HOPPER 给了 9 列布局应当抛 MenuConfigException
        YamlConfiguration badHopper = new YamlConfiguration();
        badHopper.loadFromString(
                "id: bad_hopper\n"
                        + "type: HOPPER\n"
                        + "layout:\n"
                        + "  - '.........'\n"
        );
        assertThrows(MenuConfigException.class, () -> Menus.loadYaml(plugin, "bad_hopper", badHopper));

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            final List<String> created = new ArrayList<String>();
            mockInventoryAndItems(bukkit, menuItems, created);
            Player player = mockPlayer("Bob");

            Menus.open("c_hopper", player);
            Menus.open("c_dispenser", player);
            Menus.open("c_chest", player);

            assertEquals(Arrays.asList("TYPE:HOPPER:漏斗菜单", "TYPE:DISPENSER:3x3菜单", "SIZE:18:箱子菜单"), created);
        }
    }

    // ---------- 4. 多布局同/异尺寸无损切换且抑制伪 onClose / onOpen ----------

    @Test
    @DisplayName("多布局切换：同尺寸原地重绘、异尺寸无损重建保 session/args 且抑制伪 onClose 与 onOpen")
    void multiLayoutSameAndDifferentSizeSuppressesFakeCloseAndOpen() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<String> trace = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "id: multi_layout\n"
                        + "title: '布局 {layout}/{layouts}'\n"
                        + "args:\n"
                        + "  shop: default\n"
                        + "layouts:\n"
                        + "  - - 'a........'\n"
                        + "  - - 'b........'\n"
                        + "  - - 'c........'\n"
                        + "    - '.........'\n"
                        + "    - '.........'\n"
                        + "items:\n"
                        + "  a: { material: APPLE, name: 'L0' }\n"
                        + "  b: { material: BREAD, name: 'L1' }\n"
                        + "  c: { material: CAKE, name: 'L2' }\n"
                        + "events:\n"
                        + "  open:\n"
                        + "    - 'message: ev_open'\n"
                        + "  close:\n"
                        + "    - 'message: ev_close'\n"
        );
        Menus.loadYaml(plugin, "multi_layout", yaml);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);
            final MenuRegistry listener = registry();
            Player player = mockPlayer("Carol");

            // 模拟真实服务端行为：每次 viewer.openInventory(newInv) 若之前已有打开容器，先派发旧容器 close，再派发新容器 open
            final AtomicReference<Inventory> currentOpenInv = new AtomicReference<Inventory>();
            doAnswer(invCall -> {
                Inventory next = invCall.getArgument(0);
                Inventory prev = currentOpenInv.get();
                if (prev != null) {
                    fireClose(listener, player, prev);
                }
                currentOpenInv.set(next);
                fireOpen(listener, player, next);
                return null;
            }).when(player).openInventory(any(Inventory.class));

            MenuSession session = Menus.open("multi_layout", player, Collections.singletonMap("shop", "vip"));
            session.put("keepMe", "yes");
            MenuView view = MenuRegistry.viewOf(player);
            Inventory inv0 = view.inventory();
            assertEquals(9, view.activeSize());
            assertEquals(Material.APPLE, view.renderedAt(0).stack().getType());
            assertEquals(Collections.singletonList("msg:ev_open"), trace);

            // 0 -> 1（同尺寸 9 -> 9）：原地重绘，不调用第二次 openInventory，不触发 onClose / onOpen
            view.switchLayout(1);
            assertSame(inv0, view.inventory());
            assertEquals(1, view.layoutIndex());
            assertEquals(1, session.layoutIndex());
            assertEquals(Material.BREAD, view.renderedAt(0).stack().getType());
            verify(player, times(1)).openInventory(any(Inventory.class));
            assertEquals(Collections.singletonList("msg:ev_open"), trace);

            // 1 -> 2（异尺寸 9 -> 27）：新建 27 格容器并调用 openInventory，但伪 onClose 与伪 onOpen 全部被抑制！
            view.switchLayout(2);
            Inventory inv2 = view.inventory();
            assertNotSame(inv0, inv2);
            assertEquals(2, view.layoutIndex());
            assertEquals(27, view.activeSize());
            assertEquals(Material.CAKE, view.renderedAt(0).stack().getType());
            assertEquals("yes", view.session().get("keepMe"), "异尺寸切布局必须保留 session");
            assertEquals("vip", view.args().get("shop"), "异尺寸切布局必须保留 args");
            assertSame(view, MenuRegistry.viewOf(player));
            verify(player, times(2)).openInventory(any(Inventory.class));
            assertEquals(Collections.singletonList("msg:ev_open"), trace,
                    "异尺寸切布局绝不能触发伪 onClose 或二次 onOpen");

            // 真正关闭当前新容器 -> 触发恰好一次 ev_close（二次重复关闭事件去重）
            fireClose(listener, player, inv2);
            fireClose(listener, player, inv2);
            assertEquals(Arrays.asList("msg:ev_open", "msg:ev_close"), trace);
        }
    }

    // ---------- 5. 直接槽位 slot / slots ----------

    @Test
    @DisplayName("直接槽位 slot / slots：支持单槽、列表与区间语法且精准派发点击")
    void directSlotsAndRanges() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<String> trace = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "id: direct_slots\n"
                        + "title: '直接槽位'\n"
                        + "options:\n"
                        + "  rows: 3\n"
                        + "items:\n"
                        + "  center:\n"
                        + "    slot: 13\n"
                        + "    material: NETHER_STAR\n"
                        + "    actions: ['message: hit_center']\n"
                        + "  corners:\n"
                        + "    slots: [0, 8, '18-20']\n"
                        + "    material: GOLD_NUGGET\n"
                        + "    actions: ['message: hit_corner']\n"
        );
        Menus.loadYaml(plugin, "direct_slots", yaml);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);
            Player player = mockPlayer("Dave");
            Menus.open("direct_slots", player);
            MenuView view = MenuRegistry.viewOf(player);

            assertEquals(Material.NETHER_STAR, view.renderedAt(13).stack().getType());
            assertEquals(Material.GOLD_NUGGET, view.renderedAt(0).stack().getType());
            assertEquals(Material.GOLD_NUGGET, view.renderedAt(8).stack().getType());
            assertEquals(Material.GOLD_NUGGET, view.renderedAt(18).stack().getType());
            assertEquals(Material.GOLD_NUGGET, view.renderedAt(19).stack().getType());
            assertEquals(Material.GOLD_NUGGET, view.renderedAt(20).stack().getType());
            assertNull(view.renderedAt(1));

            MenuRegistry listener = registry();
            click(listener, view, 13, org.bukkit.event.inventory.ClickType.LEFT);
            click(listener, view, 19, org.bukkit.event.inventory.ClickType.LEFT);
            assertEquals(Arrays.asList("msg:hit_center", "msg:hit_corner"), trace);
        }
    }

    // ---------- 6. 多态条件 icons 优先级与各自独立 actions ----------

    @Test
    @DisplayName("多态条件 icons：自顶向下首个命中生效，且点击执行该状态专属 actions")
    void conditionalIconsPriorityAndPerStateActions() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<String> trace = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "id: poly_icons\n"
                        + "title: '多态图标'\n"
                        + "layout:\n"
                        + "  - 'r........'\n"
                        + "icons:\n"
                        + "  r:\n"
                        + "    icons:\n"
                        + "      - id: vip\n"
                        + "        condition: 'perm:rank.vip'\n"
                        + "        material: GOLD_BLOCK\n"
                        + "        actions: ['message: claim_vip']\n"
                        + "      - id: lv10\n"
                        + "        condition: 'level:>=10'\n"
                        + "        material: IRON_BLOCK\n"
                        + "        actions: ['message: claim_lv10']\n"
                        + "      - id: locked\n"
                        + "        material: BARRIER\n"
                        + "        actions: ['message: locked_msg']\n"
        );
        Menus.loadYaml(plugin, "poly_icons", yaml);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);
            MenuRegistry listener = registry();
            Player player = mockPlayer("Eve");

            // 同时满足 vip 与 lv10 -> 命中优先级最高的 vip
            when(player.hasPermission("rank.vip")).thenReturn(true);
            when(player.getLevel()).thenReturn(20);
            Menus.open("poly_icons", player);
            MenuView view = MenuRegistry.viewOf(player);
            assertEquals(Material.GOLD_BLOCK, view.renderedAt(0).stack().getType());
            assertEquals("vip", view.renderedAt(0).iconState().id());
            click(listener, view, 0, org.bukkit.event.inventory.ClickType.LEFT);

            // 去掉 vip 保留 lv10 -> 刷新后命中 lv10
            when(player.hasPermission("rank.vip")).thenReturn(false);
            view.refresh();
            assertEquals(Material.IRON_BLOCK, view.renderedAt(0).stack().getType());
            assertEquals("lv10", view.renderedAt(0).iconState().id());
            click(listener, view, 0, org.bukkit.event.inventory.ClickType.LEFT);

            // 降级到 1 -> 命中兜底态 locked
            when(player.getLevel()).thenReturn(1);
            view.refresh();
            assertEquals(Material.BARRIER, view.renderedAt(0).stack().getType());
            assertEquals("locked", view.renderedAt(0).iconState().id());
            click(listener, view, 0, org.bukkit.event.inventory.ClickType.LEFT);

            assertEquals(Arrays.asList("msg:claim_vip", "msg:claim_lv10", "msg:locked_msg"), trace);
        }
    }

    // ---------- 7. 帧动画、定时刷新与关闭/退出/卸载自动取消句柄 ----------

    @Test
    @DisplayName("帧动画与定时刷新：符号帧与标题帧推进、关闭/退出时 100% 取消全部 MenuTaskHandle")
    void frameAnimationTimersAndAutoCancelOnClose() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<Runnable> timerCallbacks = new ArrayList<Runnable>();
        final List<UniversalTask> scheduledTasks = new ArrayList<UniversalTask>();
        UniversalScheduler scheduler = mock(UniversalScheduler.class);
        when(scheduler.runTimer(eq(plugin), any(Entity.class), any(Runnable.class), anyLong(), isNull(), anyLong()))
                .thenAnswer(inv -> {
                    timerCallbacks.add(inv.getArgument(2));
                    UniversalTask task = mock(UniversalTask.class);
                    scheduledTasks.add(task);
                    return task;
                });
        MenuScheduler.registerScheduler(plugin, scheduler);

        final List<String> updatedTitles = new ArrayList<String>();
        Menus.titleUpdater(plugin, new MenuTitleUpdater() {
            @Override
            public boolean updateTitle(Player viewer, MenuView view, Object componentTitle, String legacyTitle) {
                updatedTitles.add(legacyTitle);
                return true;
            }
        });

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "id: animated_menu\n"
                        + "title:\n"
                        + "  - '帧标题1'\n"
                        + "  - '帧标题2'\n"
                        + "title-update: 20\n"
                        + "layout:\n"
                        + "  - 'a........'\n"
                        + "items:\n"
                        + "  a:\n"
                        + "    update: 10\n"
                        + "    material: [DIAMOND, EMERALD]\n"
                        + "    name: '动画图标'\n"
        );
        Menus.loadYaml(plugin, "animated_menu", yaml);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);
            Player player = mockPlayer("Frank");
            Menus.open("animated_menu", player);
            MenuView view = MenuRegistry.viewOf(player);

            // 应注册了 2 个定时任务：标题定时器 + 符号动画定时器
            assertEquals(2, timerCallbacks.size());
            assertEquals(Material.DIAMOND, view.renderedAt(0).stack().getType());

            // 触发标题定时器（索引 0）与符号动画定时器（索引 1）
            timerCallbacks.get(0).run();
            assertEquals(1, updatedTitles.size());
            assertTrue(updatedTitles.get(0).contains("帧标题2"));

            timerCallbacks.get(1).run();
            assertEquals(Material.EMERALD, view.renderedAt(0).stack().getType());
            assertEquals(1, view.renderedAt(0).frameIndex());

            // 再推进一帧回绕至 DIAMOND
            timerCallbacks.get(1).run();
            assertEquals(Material.DIAMOND, view.renderedAt(0).stack().getType());
            assertEquals(2, view.renderedAt(0).frameIndex());

            // 关闭界面后，全部 UniversalTask 必须被取消，且继续误触发回调不再推进
            fireClose(registry(), player, view.inventory());
            for (UniversalTask task : scheduledTasks) {
                verify(task, times(1)).cancel();
            }
            timerCallbacks.get(0).run();
            timerCallbacks.get(1).run();
            assertEquals(1, updatedTitles.size());
            assertEquals(2, view.renderedAt(0).frameIndex());

            // 再验证 PlayerQuitEvent 同样取消任务
            timerCallbacks.clear();
            scheduledTasks.clear();
            Menus.open("animated_menu", player);
            assertEquals(2, scheduledTasks.size());
            registry().onQuit(new PlayerQuitEvent(player, ""));
            for (UniversalTask task : scheduledTasks) {
                verify(task, times(1)).cancel();
            }
        }
    }

    // ---------- 8. background 位图底板与基岩自动回退 ----------

    @Test
    @DisplayName("background 位图底板：Java 端调用 MenuTitleDecorator，基岩端跳过底板并自动回退 bedrock-title")
    void backgroundTitleDecoratorAndBedrockFallback() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final AtomicInteger decoratorCalls = new AtomicInteger();
        final AtomicReference<MenuBackground> seenBg = new AtomicReference<MenuBackground>();

        Menus.titleDecorator(plugin, new MenuTitleDecorator() {
            @Override
            public Object decorate(Player viewer, Object baseComponent, String baseLegacy,
                                   MenuBackground bg, MenuContext ctx) {
                decoratorCalls.incrementAndGet();
                seenBg.set(bg);
                return "[BG:" + bg.image() + ":" + bg.shift() + "/" + bg.backShift() + "]" + baseLegacy;
            }
        });

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "id: bg_menu\n"
                        + "title: 'Java标题'\n"
                        + "bedrock-title: '基岩专属标题'\n"
                        + "background:\n"
                        + "  image: 'pt:gui/shop_bg'\n"
                        + "  shift: -8\n"
                        + "  back-shift: -168\n"
                        + "layout:\n"
                        + "  - 'a........'\n"
                        + "items:\n"
                        + "  a: { material: PAPER }\n"
        );
        Menus.loadYaml(plugin, "bg_menu", yaml);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            final List<String> created = new ArrayList<String>();
            mockInventoryAndItems(bukkit, menuItems, created);

            Player javaPlayer = mockPlayer("JavaUser");
            Player bedrockPlayer = mockPlayer("BE_User");
            BedrockClients.registerDetector("test-be", p -> "BE_User".equals(p.getName()));

            // Java 玩家：走 MenuTitleDecorator 拼接底板
            Menus.open("bg_menu", javaPlayer);
            assertEquals(1, decoratorCalls.get());
            assertEquals(new MenuBackground("pt:gui/shop_bg", -8, -168, null), seenBg.get());
            assertTrue(created.get(0).contains("[BG:pt:gui/shop_bg:-8/-168]"));
            assertTrue(created.get(0).contains("Java标题"));

            // 基岩玩家：跳过 MenuTitleDecorator，直接用 bedrock-title
            Menus.open("bg_menu", bedrockPlayer);
            assertEquals(1, decoratorCalls.get(), "基岩端不应调用 MenuTitleDecorator");
            assertTrue(created.get(1).contains("基岩专属标题"));
            assertFalse(created.get(1).contains("[BG:"));
        }
    }

    // ---------- 9. 生命周期事件：open 准入拦截 + deny / close / catch / page_change ----------

    @Test
    @DisplayName("生命周期事件：events.open 准入拦截与 deny、catch 点空槽/无回调槽与 page_change")
    void lifecycleEventsOpenDenyCatchAndPageChange() throws Exception {
        Plugin plugin = mock(Plugin.class);
        final List<String> trace = new ArrayList<String>();
        Menus.actions(plugin, recordingActions(trace));

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "id: events_menu\n"
                        + "title: '事件菜单'\n"
                        + "layout:\n"
                        + "  - 'ab.......'\n"
                        + "items:\n"
                        + "  a:\n"
                        + "    material: DIAMOND\n"
                        + "    actions: ['message: hit_a']\n"
                        + "  b:\n"
                        + "    material: GLASS_PANE\n"
                        + "events:\n"
                        + "  open:\n"
                        + "    condition: 'perm:menu.enter'\n"
                        + "    deny:\n"
                        + "      - 'message: access_denied'\n"
                        + "    actions:\n"
                        + "      - 'message: welcome_{player}'\n"
                        + "  close:\n"
                        + "    - 'message: bye_{player}'\n"
                        + "  catch:\n"
                        + "    - 'message: caught_click'\n"
                        + "  page_change:\n"
                        + "    - 'message: page_now_{page}'\n"
        );
        Menus.loadYaml(plugin, "events_menu", yaml);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);
            MenuRegistry listener = registry();

            // 1) 无权限：准入拦截，执行 deny，绝不打开容器
            Player guest = mockPlayer("Guest");
            when(guest.hasPermission("menu.enter")).thenReturn(false);
            Menus.open("events_menu", guest);
            verify(guest, never()).openInventory(any(Inventory.class));
            assertNull(MenuRegistry.viewOf(guest));
            assertEquals(Collections.singletonList("msg:access_denied"), trace);

            // 2) 有权限：放行打开，触发 open / catch / page_change / close
            trace.clear();
            Player vip = mockPlayer("Vip");
            when(vip.hasPermission("menu.enter")).thenReturn(true);
            Menus.open("events_menu", vip);
            MenuView view = MenuRegistry.viewOf(vip);
            assertNotNull(view);
            verify(vip, times(1)).openInventory(view.inventory());

            fireOpen(listener, vip, view.inventory());
            // 点有动作的 a -> 不触发 catch
            click(listener, view, 0, org.bukkit.event.inventory.ClickType.LEFT);
            // 点无动作的装饰符号 b -> 触发 catch
            click(listener, view, 1, org.bukkit.event.inventory.ClickType.LEFT);
            // 点空槽 5 -> 触发 catch
            click(listener, view, 5, org.bukkit.event.inventory.ClickType.LEFT);
            // 翻页 0 -> 1 触发 page_change；重复设 1 不重复触发
            view.page(1);
            view.page(1);
            // 关闭触发 close
            fireClose(listener, vip, view.inventory());

            assertEquals(Arrays.asList(
                    "msg:welcome_Vip",
                    "msg:hit_a",
                    "msg:caught_click",
                    "msg:caught_click",
                    "msg:page_now_2",
                    "msg:bye_Vip"
            ), trace);
        }
    }

    // ---------- 10. args 传参与占位符展开 ----------

    @Test
    @DisplayName("args 传参与占位符展开：默认 args 与调用 args 合并、覆盖且内置变量不被裸参数覆写")
    void argsPropagationAndPlaceholderExpansion() throws Exception {
        Plugin plugin = mock(Plugin.class);
        Menus.placeholderResolver(plugin, (p, text, ctx) -> text.replace("%server%", "Survival"));

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "id: args_menu\n"
                        + "title: '{arg.tab}-{arg.discount}-{player}-%server%'\n"
                        + "args:\n"
                        + "  tab: default\n"
                        + "  discount: '10'\n"
                        + "layout:\n"
                        + "  - 'a........'\n"
                        + "items:\n"
                        + "  a:\n"
                        + "    material: PAPER\n"
                        + "    name: '{tab}|{arg.player}|{player}|{meta.note}'\n"
        );
        Menus.loadYaml(plugin, "args_menu", yaml);

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            final List<String> created = new ArrayList<String>();
            final AtomicReference<String> renderedItemName = new AtomicReference<String>();
            mockInventoryAndItems(bukkit, menuItems, created);
            menuItems.when(() -> MenuItems.render(any(Material.class), any(), any()))
                    .thenAnswer(call -> {
                        renderedItemName.set(call.getArgument(1));
                        return new ItemStack((Material) call.getArgument(0));
                    });

            Player player = mockPlayer("Grace");
            Map<String, String> callArgs = new LinkedHashMap<String, String>();
            callArgs.put("tab", "vip");
            callArgs.put("player", "FAKE");

            Menus.open(Menus.definitionOf("args_menu"), player, Collections.<String, String>emptyMap(),
                    callArgs, s -> s.put("note", "ok"));

            assertTrue(created.get(0).contains("vip-10-Grace-Survival"),
                    "标题应展开覆盖后的 arg.tab、默认 arg.discount、真实 player 与外部 PAPI");
            assertEquals("vip|FAKE|Grace|ok", renderedItemName.get(),
                    "裸 {player} 必须保持内置玩家名，{arg.player} 返回传入参数");
        }
    }

    // ---------- 11. shutdown(plugin) 隔离清理全部注册表 ----------

    @Test
    @DisplayName("Menus.shutdown(plugin)：完整清理本插件定义/视图/任务/SPI/条件/动作，绝不影响其他插件")
    void shutdownPluginCleansAllRegistriesWithIsolation() throws Exception {
        Plugin pluginA = mock(Plugin.class);
        Plugin pluginB = mock(Plugin.class);

        final List<UniversalTask> tasksA = new ArrayList<UniversalTask>();
        UniversalScheduler schedA = mock(UniversalScheduler.class);
        when(schedA.runTimer(eq(pluginA), any(Entity.class), any(Runnable.class), anyLong(), isNull(), anyLong()))
                .thenAnswer(inv -> {
                    UniversalTask t = mock(UniversalTask.class);
                    tasksA.add(t);
                    return t;
                });
        MenuScheduler.registerScheduler(pluginA, schedA);

        YamlConfiguration yamlA = new YamlConfiguration();
        yamlA.loadFromString(
                "id: pluginA_menu\n"
                        + "title: 'A'\n"
                        + "layout:\n"
                        + "  - 'a........'\n"
                        + "items:\n"
                        + "  a:\n"
                        + "    update: 10\n"
                        + "    material: [DIAMOND, EMERALD]\n"
        );
        YamlConfiguration yamlB = new YamlConfiguration();
        yamlB.loadFromString(
                "id: pluginB_menu\n"
                        + "title: 'B'\n"
                        + "layout:\n"
                        + "  - 'b........'\n"
                        + "items:\n"
                        + "  b: { material: GOLD_INGOT }\n"
        );

        Menus.loadYaml(pluginA, "pluginA_menu", yamlA);
        Menus.loadYaml(pluginB, "pluginB_menu", yamlB);

        Menus.itemProvider(pluginA, "ce", (id, ctx) -> new ItemStack(Material.DIAMOND));
        Menus.itemProvider(pluginB, "ce", (id, ctx) -> new ItemStack(Material.EMERALD));
        Menus.placeholderResolver(pluginA, (p, t, ctx) -> t);
        Menus.placeholderResolver(pluginB, (p, t, ctx) -> t);
        Menus.registerCondition(pluginA, "c_a", (p, raw) -> ctx -> true);
        Menus.registerCondition(pluginB, "c_b", (p, raw) -> ctx -> true);
        Menus.registerAction(pluginA, "a_a", (p, raw) -> ctx -> cn.yvmou.ylib.menu.action.ActionResult.CONTINUE);
        Menus.registerAction(pluginB, "a_b", (p, raw) -> ctx -> cn.yvmou.ylib.menu.action.ActionResult.CONTINUE);
        Menus.actions(pluginA, new MenuActions() {
            @Override
            public void message(Player viewer, String text) {
            }
        });

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems, null);
            Player playerA = mockPlayer("UserA");
            Menus.open("pluginA_menu", playerA);
            assertEquals(1, tasksA.size());

            Menus.shutdown(pluginA);

            // 插件 A 全部资源已清空且视图已关闭、定时任务已取消
            assertNull(Menus.definitionOf("pluginA_menu"));
            assertTrue(Menus.definitions(pluginA).isEmpty());
            assertNull(MenuRegistry.viewOf(playerA));
            verify(playerA, times(1)).closeInventory();
            verify(tasksA.get(0), times(1)).cancel();
            assertNull(MenuSpiRegistry.itemProvider(pluginA, "ce"));
            assertNull(MenuSpiRegistry.placeholderResolver(pluginA));
            assertNull(MenuConditions.factory(pluginA, "c_a"));
            assertNull(MenuActionParser.factory(pluginA, "a_a"));
            assertFalse(MenuScheduler.injected(pluginA));

            // 插件 B 全部资源毫发无伤
            assertNotNull(Menus.definitionOf("pluginB_menu"));
            assertEquals(1, Menus.definitions(pluginB).size());
            assertNotNull(MenuSpiRegistry.itemProvider(pluginB, "ce"));
            assertNotNull(MenuSpiRegistry.placeholderResolver(pluginB));
            assertNotNull(MenuConditions.factory(pluginB, "c_b"));
            assertNotNull(MenuActionParser.factory(pluginB, "a_b"));
        }
    }

    @Test
    @DisplayName("文档示例校验：文档/菜单YAML规范示例.yml 可直接无报错解析并注册")
    void docYamlExampleLoadsCleanly() {
        File example = new File("../文档/菜单YAML规范示例.yml");
        if (!example.isFile()) {
            example = new File("文档/菜单YAML规范示例.yml");
        }
        if (!example.isFile()) {
            return;
        }
        Plugin plugin = mock(Plugin.class);
        MenuDefinition def = Menus.loadYaml(plugin, example);
        assertNotNull(def);
        assertEquals("shop_hub", def.key());
        assertEquals(MenuContainerType.CHEST, def.containerType());
        assertEquals(2, def.layoutCount());
        assertEquals(27, def.size(0));
        assertEquals(45, def.size(1));
        assertEquals(2, def.titleFrames().size());
        assertNotNull(def.background());
        assertEquals("pt:gui/shop_hub", def.background().image());
    }

    // ---------- 辅助 ----------

    private static Player mockPlayer(String name) {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn(name);
        when(p.isOnline()).thenReturn(true);
        return p;
    }

    private static void mockInventoryAndItems(MockedStatic<Bukkit> bukkit, MockedStatic<MenuItems> menuItems,
                                              final List<String> createdLog) {
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString()))
                .thenAnswer(call -> {
                    InventoryHolder holder = call.getArgument(0);
                    int size = ((Integer) call.getArgument(1)).intValue();
                    String title = call.getArgument(2);
                    if (createdLog != null) {
                        createdLog.add("SIZE:" + size + ":" + title);
                    }
                    Inventory inv = mock(Inventory.class);
                    when(inv.getHolder()).thenReturn(holder);
                    when(inv.getSize()).thenReturn(Integer.valueOf(size));
                    return inv;
                });
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), any(InventoryType.class), anyString()))
                .thenAnswer(call -> {
                    InventoryHolder holder = call.getArgument(0);
                    InventoryType type = call.getArgument(1);
                    String title = call.getArgument(2);
                    if (createdLog != null) {
                        createdLog.add("TYPE:" + type.name() + ":" + title);
                    }
                    Inventory inv = mock(Inventory.class);
                    when(inv.getHolder()).thenReturn(holder);
                    when(inv.getType()).thenReturn(type);
                    return inv;
                });
        menuItems.when(() -> MenuItems.render(any(Material.class), any(), any()))
                .thenAnswer(call -> new ItemStack((Material) call.getArgument(0)));
        menuItems.when(() -> MenuItems.decorate(any(ItemStack.class), any(), any()))
                .thenAnswer(call -> call.getArgument(0));
    }

    private static MenuRegistry registry() {
        try {
            Constructor<MenuRegistry> ctor = MenuRegistry.class.getDeclaredConstructor();
            ctor.setAccessible(true);
            return ctor.newInstance();
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException("MenuRegistry 反射实例化失败", e);
        }
    }

    private static void click(MenuRegistry listener, MenuView view, int slot,
                              org.bukkit.event.inventory.ClickType clickType) {
        InventoryView invView = mock(InventoryView.class);
        when(invView.getTopInventory()).thenReturn(view.inventory());

        InventoryClickEvent event = mock(InventoryClickEvent.class);
        when(event.getView()).thenReturn(invView);
        when(event.getClickedInventory()).thenReturn(view.inventory());
        when(event.getInventory()).thenReturn(view.inventory());
        when(event.getSlot()).thenReturn(Integer.valueOf(slot));
        when(event.getClick()).thenReturn(clickType);
        when(event.getCursor()).thenReturn(new ItemStack(Material.AIR));
        listener.onClick(event);
    }

    private static void fireOpen(MenuRegistry listener, Player player, Inventory top) {
        InventoryView invView = mock(InventoryView.class);
        when(invView.getTopInventory()).thenReturn(top);
        InventoryOpenEvent event = mock(InventoryOpenEvent.class);
        when(event.getView()).thenReturn(invView);
        when(event.getPlayer()).thenReturn(player);
        listener.onOpen(event);
    }

    private static void fireClose(MenuRegistry listener, Player player, Inventory top) {
        InventoryView invView = mock(InventoryView.class);
        when(invView.getTopInventory()).thenReturn(top);
        InventoryCloseEvent event = mock(InventoryCloseEvent.class);
        when(event.getView()).thenReturn(invView);
        when(event.getPlayer()).thenReturn(player);
        listener.onClose(event);
    }

    private static MenuActions recordingActions(final List<String> trace) {
        return new MenuActions() {
            @Override
            public void message(Player viewer, String text) {
                trace.add("msg:" + text);
            }
        };
    }

    private static void writeUtf8(File file, String content) throws Exception {
        OutputStreamWriter writer = new OutputStreamWriter(new FileOutputStream(file), StandardCharsets.UTF_8);
        try {
            writer.write(content);
        } finally {
            writer.close();
        }
    }

    private static boolean containsText(List<String> lines, String needle) {
        for (String line : lines) {
            if (line != null && line.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
