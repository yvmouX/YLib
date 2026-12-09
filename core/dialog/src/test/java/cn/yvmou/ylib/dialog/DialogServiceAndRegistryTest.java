package cn.yvmou.ylib.dialog;

import cn.yvmou.ylib.bedrock.BedrockClients;
import cn.yvmou.ylib.client.ClientPlatform;
import cn.yvmou.ylib.client.ClientProfile;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.dialog.spi.DialogBackend;
import cn.yvmou.ylib.dialog.spi.DialogTextRenderer;
import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuBuilder;
import cn.yvmou.ylib.menu.MenuTemplate;
import cn.yvmou.ylib.menu.Menus;
import cn.yvmou.ylib.scheduler.TestScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.Server;
import org.bukkit.command.ConsoleCommandSender;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryType;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.ByteArrayInputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.OutputStreamWriter;
import java.io.Writer;
import java.lang.reflect.Proxy;
import java.nio.charset.StandardCharsets;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.Executor;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyInt;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.*;

class DialogServiceAndRegistryTest {

    @AfterEach
    void cleanupMenus() {
        Menus.shutdownAll();
        ClientProfileService.get().clear();
    }

    /** 记录全部 show / close 调用与回调执行器的伪后端。 */
    private static final class FakeBackend implements DialogBackend {
        boolean available = true;
        boolean throwOnShow = false;
        final List<DialogSpec> shown = new ArrayList<DialogSpec>();
        final List<Executor> callbackRunners = new ArrayList<Executor>();
        final AtomicInteger closeCount = new AtomicInteger(0);
        final List<String> events = new ArrayList<String>();

        @Override
        public boolean isAvailable() {
            return available;
        }

        @Override
        public void show(Player player, DialogSpec spec, DialogTextRenderer textRenderer, Executor callbackRunner) {
            if (throwOnShow) {
                throw new IllegalStateException("simulated backend failure");
            }
            shown.add(spec);
            callbackRunners.add(callbackRunner);
            events.add("showDialog");
        }

        @Override
        public void close(Player player) {
            closeCount.incrementAndGet();
            events.add("closeDialog");
        }

        DialogSpec lastSpec() {
            return shown.get(shown.size() - 1);
        }

        Executor lastRunner() {
            return callbackRunners.get(callbackRunners.size() - 1);
        }
    }

    @Test
    void specRejectsPauseTrueWithAfterActionNoneAndUsesAntiCursorResetDefaults() {
        DialogSpec defaults = DialogSpec.multiAction("测试").build();
        assertFalse(defaults.pause());
        assertEquals(DialogAfterAction.NONE, defaults.afterAction());
        assertTrue(defaults.canCloseWithEscape());
        assertEquals(2, defaults.columns());
        assertEquals(340, defaults.bodyWidth());
        assertEquals(148, defaults.buttonWidth());
        assertEquals(300, defaults.callbackTimeoutSeconds());

        assertThrows(IllegalArgumentException.class, new org.junit.jupiter.api.function.Executable() {
            @Override
            public void execute() {
                DialogSpec.notice("非法组合")
                        .pause(true)
                        .afterAction(DialogAfterAction.NONE)
                        .build();
            }
        });

        DialogSpec validPause = DialogSpec.notice("合法暂停")
                .pause(true)
                .afterAction(DialogAfterAction.CLOSE)
                .build();
        assertTrue(validPause.pause());
        assertEquals(DialogAfterAction.CLOSE, validPause.afterAction());
    }

    @Test
    void pagedDialogBuilderClampsPageSubstitutesPlaceholdersAndWiresPagination() {
        List<String> items = Arrays.asList("A", "B", "C", "D", "E");
        AtomicInteger navigatedPage = new AtomicInteger(-1);
        Player player = mockJavaPlayer("Steve");

        DialogSpec spec = DialogSpec.paged("背包 {page}/{max_page} 共{total}个", items)
                .page(2)
                .pageSize(2)
                .bodyText("当前第 {page} 页")
                .itemButton((item, ctx) -> DialogButton.of(item + "#" + ctx.globalIndex())
                        .onClick((p, r) -> {})
                        .build())
                .extraButton("刷新", (p, r) -> {})
                .onPageChange((p, target) -> navigatedPage.set(target.intValue()))
                .prevLabel("上页 {page}")
                .nextLabel("下页 {page}")
                .navSound("UI_BUTTON_CLICK")
                .exitButton(DialogButton.closeButton("返回"))
                .build();

        assertEquals("背包 2/3 共5个", spec.title());
        assertEquals("当前第 2 页", spec.bodies().get(0).text());
        // 2 个条目按钮 + 上一页 + 下一页 + 1 个扩展按钮 = 5
        assertEquals(5, spec.buttons().size());
        assertEquals("C#2", spec.buttons().get(0).label());
        assertEquals("D#3", spec.buttons().get(1).label());
        assertEquals("上页 2", spec.buttons().get(2).label());
        assertEquals("UI_BUTTON_CLICK", spec.buttons().get(2).sound());
        assertEquals("下页 2", spec.buttons().get(3).label());
        assertEquals("刷新", spec.buttons().get(4).label());
        assertNotNull(spec.exitButton());
        assertEquals("返回", spec.exitButton().label());

        spec.buttons().get(3).clickHandler().onClick(player, DialogResponse.empty());
        assertEquals(3, navigatedPage.get());
        spec.buttons().get(2).clickHandler().onClick(player, DialogResponse.empty());
        assertEquals(1, navigatedPage.get());

        // 空列表自动注入 emptyText
        DialogSpec emptySpec = DialogSpec.paged("空列表 {page}/{max_page}", Collections.<String>emptyList())
                .page(99)
                .emptyText("没有记录")
                .build();
        assertEquals("空列表 1/1", emptySpec.title());
        assertEquals(1, emptySpec.bodies().size());
        assertEquals("没有记录", emptySpec.bodies().get(0).text());
    }

    @Test
    void serviceFallbacksGracefullyWhenUnsupportedBedrockOfflineOrBackendThrows() {
        Plugin plugin = mock(Plugin.class);
        TestScheduler scheduler = TestScheduler.immediate().folia(true);
        DialogSpec spec = DialogSpec.notice("测试").build();

        // 1. 平台不支持（backend == null）
        DialogServiceImpl unsupported = new DialogServiceImpl(plugin, () -> scheduler, mock(Logger.class), null, null);
        Player javaPlayer = mockJavaPlayer("Alex");
        assertFalse(unsupported.isSupported());
        assertFalse(unsupported.isSupportedFor(javaPlayer));
        AtomicBoolean fellBack = new AtomicBoolean(false);
        assertFalse(unsupported.showOrFallback(javaPlayer, spec, () -> fellBack.set(true)));
        assertTrue(fellBack.get());

        // 2. 基岩版玩家（经共享 BedrockClients 判定器识别）自动回退
        FakeBackend backend = new FakeBackend();
        DialogServiceImpl service = new DialogServiceImpl(plugin, () -> scheduler, mock(Logger.class), backend, null);
        Player bedrockPlayer = mock(Player.class);
        UUID bedrockUuid = new UUID(0L, 123456789L);
        when(bedrockPlayer.getUniqueId()).thenReturn(bedrockUuid);
        when(bedrockPlayer.isOnline()).thenReturn(true);
        BedrockClients.registerDetector("test-bedrock", p -> bedrockUuid.equals(p.getUniqueId()));

        assertTrue(service.isSupported());
        assertTrue(service.isSupportedFor(javaPlayer));
        assertFalse(service.isSupportedFor(bedrockPlayer));
        AtomicBoolean bedrockFallback = new AtomicBoolean(false);
        assertFalse(service.showOrFallback(bedrockPlayer, spec, () -> bedrockFallback.set(true)));
        assertTrue(bedrockFallback.get());
        assertTrue(backend.shown.isEmpty());

        // 2b. 低版本 PC Java 玩家（协议号 < 771）自动回退，1.21.6+（>= 771）放行
        Player oldJavaPlayer = mock(Player.class);
        UUID oldJavaUuid = UUID.randomUUID();
        when(oldJavaPlayer.getUniqueId()).thenReturn(oldJavaUuid);
        when(oldJavaPlayer.isOnline()).thenReturn(true);
        ClientProfileService.get().putProfile(
                ClientProfile.builder(oldJavaUuid, ClientPlatform.PC_JAVA).protocolVersion(763).build()
        );
        assertFalse(service.isSupportedFor(oldJavaPlayer));

        Player modernJavaPlayer = mock(Player.class);
        UUID modernJavaUuid = UUID.randomUUID();
        when(modernJavaPlayer.getUniqueId()).thenReturn(modernJavaUuid);
        when(modernJavaPlayer.isOnline()).thenReturn(true);
        ClientProfileService.get().putProfile(
                ClientProfile.builder(modernJavaUuid, ClientPlatform.PC_JAVA).protocolVersion(ClientProfile.PROTOCOL_MC_1_21_6).build()
        );
        assertTrue(service.isSupportedFor(modernJavaPlayer));

        // 3. 离线玩家不发送
        Player offlinePlayer = mockJavaPlayer("Offline");
        when(offlinePlayer.isOnline()).thenReturn(false);
        assertFalse(service.isSupportedFor(offlinePlayer));

        // 4. 后端抛异常时安全捕获并触发回退
        backend.throwOnShow = true;
        AtomicBoolean errorFallback = new AtomicBoolean(false);
        assertFalse(service.showOrFallback(javaPlayer, spec, () -> errorFallback.set(true)));
        assertTrue(errorFallback.get());

        service.shutdown();
        assertFalse(service.isSupported());
    }

    @Test
    void registryHandlesYamlLifecycleConditionsActionsInputsOpenMenuAndAntiCursorReset(@TempDir Path tempDir) throws Exception {
        ensureTestBukkitServer();

        final String bundledYaml = ""
                + "defaults:\n"
                + "  callback-timeout-seconds: 300\n"
                + "  body-width: 340\n"
                + "  button-width: 148\n"
                + "menus:\n"
                + "  main_menu:\n"
                + "    title: \"<bold>欢迎 {player}</bold> {papi_tag}\"\n"
                + "    body:\n"
                + "      - type: text\n"
                + "        text: \"余额 {balance}\"\n"
                + "    buttons:\n"
                + "      - label: \"去表单\"\n"
                + "        require-module: \"form\"\n"
                + "        action: \"open_dialog:apply_form\"\n"
                + "      - label: \"去商店页2\"\n"
                + "        action: \"open_dialog:shop 2\"\n"
                + "      - label: \"开箱子菜单\"\n"
                + "        action: \"open_menu:demo_chest\"\n"
                + "      - label: \"仅管理员\"\n"
                + "        permission: \"demo.admin\"\n"
                + "        action: \"close\"\n"
                + "      - label: \"被禁模块\"\n"
                + "        require-module: \"disabled_mod\"\n"
                + "        action: \"close\"\n"
                + "      - label: \"静音按钮\"\n"
                + "        sound: \"none\"\n"
                + "        action: \"custom_ping:hello\"\n"
                + "      - label: \"官网\"\n"
                + "        action: \"url:https://example.com/{player}\"\n"
                + "      - label: \"复制\"\n"
                + "        action: \"copy:CODE-{player}\"\n"
                + "    exit-button:\n"
                + "      label: \"关闭\"\n"
                + "      action: \"close\"\n"
                + "  shop:\n"
                + "    title: \"商店 {page}/{max_page}\"\n"
                + "    page-size: 2\n"
                + "custom-dialogs:\n"
                + "  apply_form:\n"
                + "    type: multi_action\n"
                + "    permission: \"demo.form\"\n"
                + "    require-module: \"form\"\n"
                + "    title: \"申请表单\"\n"
                + "    inputs:\n"
                + "      - type: text\n"
                + "        key: nick\n"
                + "        label: \"称号\"\n"
                + "      - type: boolean\n"
                + "        key: vip\n"
                + "        label: \"VIP\"\n"
                + "        on-true: \"是VIP\"\n"
                + "        on-false: \"非VIP\"\n"
                + "      - type: number_range\n"
                + "        key: count\n"
                + "        label: \"数量\"\n"
                + "        min: 1\n"
                + "        max: 10\n"
                + "    buttons:\n"
                + "      - label: \"提交\"\n"
                + "        actions:\n"
                + "          - \"command:/say {player} {input:nick} {input:vip} {balance}\"\n"
                + "          - \"console_command:/give {player} diamond {input:count}\"\n"
                + "          - \"message:<#FFD166>完成 <image:pt:ok>\"\n"
                + "          - \"custom_ping:{input:nick}\"\n"
                + "  deletable_guide:\n"
                + "    type: notice\n"
                + "    title: \"待删除指南\"\n";

        Plugin plugin = mock(Plugin.class);
        Server mockServer = mock(Server.class);
        ConsoleCommandSender console = mock(ConsoleCommandSender.class);
        when(plugin.getDataFolder()).thenReturn(tempDir.toFile());
        when(plugin.getServer()).thenReturn(mockServer);
        when(plugin.isEnabled()).thenReturn(true);
        when(mockServer.getConsoleSender()).thenReturn(console);
        when(plugin.getResource("dialogs.yml")).thenAnswer(inv ->
                new ByteArrayInputStream(bundledYaml.getBytes(StandardCharsets.UTF_8)));

        TestScheduler scheduler = TestScheduler.immediate().folia(true);
        FakeBackend backend = new FakeBackend();
        DialogServiceImpl service = new DialogServiceImpl(plugin, () -> scheduler, mock(Logger.class), backend, null);

        // 注册一个真实的 YLib Menus 菜单用于验证 open_menu:
        Menus.register(plugin, new MenuTemplate() {
            @Override
            public String menuId() {
                return "demo_chest";
            }

            @Override
            public String title() {
                return "演示箱子菜单";
            }

            @Override
            public String[] layout() {
                return new String[]{"........."};
            }

            @Override
            public void declare(MenuBuilder menu) {
                menu.symbol('.', "bg").of(Items.of(Material.STONE)).visible(ctx -> false);
            }
        });

        DialogRegistry registry = service.loadYaml(plugin, "dialogs.yml");
        File extracted = new File(tempDir.toFile(), "dialogs.yml");
        assertTrue(extracted.isFile(), "首次加载应自动释放 dialogs.yml");
        assertTrue(registry.hasCustom("deletable_guide"));

        AtomicInteger shopOpenedPage = new AtomicInteger(-1);
        AtomicReference<String> pingArg = new AtomicReference<String>();
        AtomicReference<String> deniedId = new AtomicReference<String>();
        AtomicReference<String> notFoundId = new AtomicReference<String>();

        registry.registerCondition("require-module", (p, val) -> "form".equals(String.valueOf(val)))
                .registerAction("custom_ping", ctx -> pingArg.set(ctx.argument()))
                .placeholderHook((p, text) -> text.replace("{papi_tag}", "[VIP]"))
                .defaultClickSound(() -> "UI_BUTTON_CLICK")
                .baseVariablesProvider(p -> Collections.singletonMap("balance", "999"))
                .onDenied((p, id) -> deniedId.set(id))
                .onNotFound((p, id) -> notFoundId.set(id))
                .bindPage("main_menu", (p, page, tpl, reg) -> reg.service().show(p, tpl.render(p, null)), "menu")
                .bindPage("shop", p -> true, (p, page, tpl, reg) -> {
                    shopOpenedPage.set(page);
                    DialogSpec pagedSpec = tpl.toPagedBuilder(p, Arrays.asList("s1", "s2", "s3"), page, null)
                            .itemButton((s, ctx) -> DialogButton.of(s).staticNoOp().build())
                            .build();
                    reg.service().show(p, pagedSpec);
                });

        Player player = mockJavaPlayer("Steve");
        when(player.getServer()).thenReturn(mockServer);
        when(player.hasPermission("demo.form")).thenReturn(true);
        when(player.hasPermission("demo.admin")).thenReturn(false);

        // 1. availableIds 仅含可见页面与通过权限/条件的自定义弹窗
        List<String> avail = registry.availableIds(player);
        assertEquals(Arrays.asList("main_menu", "shop", "apply_form", "deletable_guide"), avail);

        // 2. 通过别名 "menu" 打开主菜单
        assertTrue(registry.open(player, "menu"));
        assertEquals(1, backend.shown.size());
        DialogSpec mainSpec = backend.lastSpec();
        assertEquals("<bold>欢迎 Steve</bold> [VIP]", mainSpec.title());
        assertEquals("余额 999", mainSpec.bodies().get(0).text());
        // 8 个配置按钮过滤掉 仅管理员(permission) 与 被禁模块(require-module)，剩余 6 个
        assertEquals(6, mainSpec.buttons().size());
        assertEquals("UI_BUTTON_CLICK", mainSpec.buttons().get(0).sound());
        assertNull(mainSpec.buttons().get(3).sound(), "sound: none 应显式静音而非回退默认音效");
        assertEquals(DialogButton.ActionType.OPEN_URL, mainSpec.buttons().get(4).actionType());
        assertEquals("https://example.com/Steve", mainSpec.buttons().get(4).actionValue());
        assertEquals(DialogButton.ActionType.COPY_TO_CLIPBOARD, mainSpec.buttons().get(5).actionType());
        assertEquals("CODE-Steve", mainSpec.buttons().get(5).actionValue());
        assertEquals(DialogButton.ActionType.CLOSE, mainSpec.exitButton().actionType());
        assertEquals("UI_BUTTON_CLICK", mainSpec.exitButton().sound());

        // 3. 点击「去商店页2」：通过实体线程调度，且绝不调用 closeDialog（防光标重置）
        int entityDispatchesBefore = scheduler.dispatches(TestScheduler.Scope.ENTITY).size();
        DialogButton toShopBtn = mainSpec.buttons().get(1);
        backend.lastRunner().execute(() -> toShopBtn.clickHandler().onClick(player, DialogResponse.empty()));
        assertEquals(entityDispatchesBefore + 1, scheduler.dispatches(TestScheduler.Scope.ENTITY).size());
        assertEquals(2, shopOpenedPage.get());
        assertEquals("商店 2/2", backend.lastSpec().title());
        assertEquals(0, backend.closeCount.get(), "open_dialog 切换绝不应先调用 closeDialog");

        // 4. 点击「开箱子菜单」：先 Menus.open（openInventory），紧接着 closeDialog，同时杜绝叠屏与鼠标回中
        backend.events.clear();
        when(player.openInventory(any(Inventory.class))).thenAnswer(inv -> {
            backend.events.add("openInventory");
            return null;
        });
        DialogButton toMenuBtn = mainSpec.buttons().get(2);
        backend.lastRunner().execute(() -> toMenuBtn.clickHandler().onClick(player, DialogResponse.empty()));
        verify(player, times(1)).openInventory(any(Inventory.class));
        assertEquals(1, backend.closeCount.get(), "open_menu 应在 openInventory 后紧接着关闭顶层 Dialog");
        assertEquals(
                Arrays.asList("openInventory", "closeDialog"),
                backend.events,
                "open_menu 必须严格按先 openInventory 后 closeDialog 的顺序执行"
        );
        assertFalse(service.isDialogActive(player), "closeDialog 后玩家应从活跃 Dialog 集合移除");

        // 5. 点击「去表单」并提交输入，校验单遍占位符防注入、boolean on-true、console_command 走 GLOBAL 调度器
        DialogButton toFormBtn = mainSpec.buttons().get(0);
        backend.lastRunner().execute(() -> toFormBtn.clickHandler().onClick(player, DialogResponse.empty()));
        DialogSpec formSpec = backend.lastSpec();
        assertEquals("申请表单", formSpec.title());
        assertEquals(3, formSpec.inputs().size());

        Map<String, Object> submitted = new HashMap<String, Object>();
        // 故意在用户输入中放入 {balance} 验证单遍替换不会二次展开变量
        submitted.put("nick", "{balance}");
        submitted.put("vip", Boolean.TRUE);
        submitted.put("count", Float.valueOf(4.0f));
        DialogResponse response = DialogResponse.of(submitted);

        int globalBefore = scheduler.dispatches(TestScheduler.Scope.GLOBAL).size();
        DialogButton submitBtn = formSpec.buttons().get(0);
        backend.lastRunner().execute(() -> submitBtn.clickHandler().onClick(player, response));

        verify(player).performCommand("say Steve {balance} 是VIP 999");
        assertEquals(globalBefore + 1, scheduler.dispatches(TestScheduler.Scope.GLOBAL).size());
        verify(mockServer).dispatchCommand(console, "give Steve diamond 4");
        assertEquals("{balance}", pingArg.get());

        // 6. 无权限访问 custom-dialog 触发 onDenied 且不触发 fallback
        Player noPermPlayer = mockJavaPlayer("Guest");
        when(noPermPlayer.hasPermission("demo.form")).thenReturn(false);
        AtomicBoolean deniedFallback = new AtomicBoolean(false);
        assertFalse(registry.open(noPermPlayer, "apply_form", 1, () -> deniedFallback.set(true)));
        assertEquals("apply_form", deniedId.get());
        assertFalse(deniedFallback.get());

        // 7. 未知 ID 触发 onNotFound
        assertFalse(registry.open(player, "does_not_exist"));
        assertEquals("does_not_exist", notFoundId.get());

        // 8. 用户删除 custom-dialogs.deletable_guide 后热重载，绝不被 bundled 复活，同时保留已注册绑定
        String editedUserYaml = ""
                + "menus:\n"
                + "  main_menu:\n"
                + "    title: \"重载后的主菜单\"\n"
                + "custom-dialogs:\n"
                + "  apply_form:\n"
                + "    type: notice\n"
                + "    title: \"仅剩一个自定义弹窗\"\n";
        try (Writer w = new OutputStreamWriter(new FileOutputStream(extracted), StandardCharsets.UTF_8)) {
            w.write(editedUserYaml);
        }
        registry.reload();
        assertFalse(registry.hasCustom("deletable_guide"), "删除的 custom-dialogs 热重载后绝不可复活");
        assertTrue(registry.hasCustom("apply_form"));
        assertEquals("重载后的主菜单", registry.template("main_menu").title());
        // 缺失的 shop 仍从 bundled 回退
        assertTrue(registry.hasTemplate("shop"));
        assertTrue(registry.open(player, "menu"), "热重载后应保留 bindPage 与别名");

        // 9. service.shutdown() 联动关闭 registry
        service.shutdown();
        assertFalse(registry.open(player, "menu"));
    }

    @Test
    void showAutoClosesContainerInventoryAndDelaysOneTickWhileKeepingZeroTickWithoutContainer() {
        Plugin plugin = mock(Plugin.class);
        TestScheduler scheduler = TestScheduler.immediate().folia(true);
        FakeBackend backend = new FakeBackend();
        DialogServiceImpl service = new DialogServiceImpl(plugin, () -> scheduler, mock(Logger.class), backend, null);
        DialogSpec spec = DialogSpec.notice("防叠屏测试").build();

        // 1. 玩家打开箱子（CHEST）时：先 closeInventory，1 tick 后再 backend.show
        Player chestPlayer = mockJavaPlayer("ChestUser");
        mockOpenInventoryType(chestPlayer, InventoryType.CHEST);
        doAnswer(inv -> {
            backend.events.add("closeInventory");
            return null;
        }).when(chestPlayer).closeInventory();

        assertTrue(service.show(chestPlayer, spec));
        verify(chestPlayer, times(1)).closeInventory();
        assertTrue(backend.shown.isEmpty(), "开箱状态下应推迟到下一 tick 再派发 Dialog");
        assertFalse(service.isDialogActive(chestPlayer), "尚未真正发送时不应登记为活跃 Dialog");
        List<TestScheduler.Dispatch> entityDispatches = scheduler.dispatches(TestScheduler.Scope.ENTITY);
        assertEquals(1, entityDispatches.size());
        assertEquals(1L, entityDispatches.get(0).getDelay());

        scheduler.tick();
        assertEquals(1, backend.shown.size());
        assertEquals(Arrays.asList("closeInventory", "showDialog"), backend.events);
        assertTrue(service.isDialogActive(chestPlayer));

        // 2. CRAFTING（普通玩家背包）/ CREATIVE / 无容器时保持 0 tick 直接派发，绝不调用 closeInventory
        Player craftingPlayer = mockJavaPlayer("CraftingUser");
        mockOpenInventoryType(craftingPlayer, InventoryType.CRAFTING);
        int dispatchesBefore = scheduler.dispatches().size();
        assertTrue(service.show(craftingPlayer, spec));
        verify(craftingPlayer, never()).closeInventory();
        assertEquals(2, backend.shown.size(), "CRAFTING 视图应 0 tick 直接发送");
        assertEquals(dispatchesBefore, scheduler.dispatches().size());

        Player creativePlayer = mockJavaPlayer("CreativeUser");
        mockOpenInventoryType(creativePlayer, InventoryType.CREATIVE);
        assertTrue(service.show(creativePlayer, spec));
        verify(creativePlayer, never()).closeInventory();
        assertEquals(3, backend.shown.size(), "CREATIVE 视图应 0 tick 直接发送");
        assertEquals(dispatchesBefore, scheduler.dispatches().size());

        // 3. 延迟 1 tick 尚未触发前调用 closeIfOpen，应取消待发任务且不发多余 close 包
        Player cancelledPlayer = mockJavaPlayer("CancelUser");
        when(cancelledPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        mockOpenInventoryType(cancelledPlayer, InventoryType.HOPPER);
        assertTrue(service.show(cancelledPlayer, spec));
        verify(cancelledPlayer, times(1)).closeInventory();
        service.closeIfOpen(cancelledPlayer);
        assertEquals(0, backend.closeCount.get(), "尚未发出 Dialog 时 closeIfOpen 不应发多余关闭包");
        scheduler.tick();
        assertEquals(3, backend.shown.size(), "已取消的延迟 show 在下一 tick 不应再弹出");

        // 4. 单元测试无 scheduler 时：开箱状态下先 closeInventory 后直接同步 show
        DialogServiceImpl noSchedulerService = new DialogServiceImpl(plugin, () -> null, mock(Logger.class), backend, null);
        Player noSchedPlayer = mockJavaPlayer("NoSchedUser");
        when(noSchedPlayer.getUniqueId()).thenReturn(UUID.randomUUID());
        mockOpenInventoryType(noSchedPlayer, InventoryType.CHEST);
        backend.events.clear();
        doAnswer(inv -> {
            backend.events.add("closeInventory");
            return null;
        }).when(noSchedPlayer).closeInventory();

        assertTrue(noSchedulerService.show(noSchedPlayer, spec));
        assertEquals(Arrays.asList("closeInventory", "showDialog"), backend.events);
        assertTrue(noSchedulerService.isDialogActive(noSchedPlayer));

        service.shutdown();
        noSchedulerService.shutdown();
    }

    @Test
    void closeIfOpenAndTransitionToMenuTrackActiveDialogPlayersAndPreserveOrder() {
        Plugin plugin = mock(Plugin.class);
        TestScheduler scheduler = TestScheduler.immediate().folia(true);
        FakeBackend backend = new FakeBackend();
        DialogServiceImpl service = new DialogServiceImpl(plugin, () -> scheduler, mock(Logger.class), backend, null);
        DialogSpec spec = DialogSpec.notice("切换菜单测试").build();

        Player player = mockJavaPlayer("Switcher");
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());

        // 1. 未打开 Dialog 时，closeIfOpen 不发包，transitionToMenu 只执行 openMenuAction 不发多余 close 包
        service.closeIfOpen(player);
        assertEquals(0, backend.closeCount.get());

        backend.events.clear();
        service.transitionToMenu(player, () -> backend.events.add("openMenu"));
        assertEquals(Collections.singletonList("openMenu"), backend.events);
        assertEquals(0, backend.closeCount.get(), "玩家无活跃 Dialog 时 transitionToMenu 不应发送 closeDialog");

        // 2. 打开 Dialog 后，transitionToMenu 先执行 openMenuAction 再 closeDialog
        assertTrue(service.show(player, spec));
        assertTrue(service.isDialogActive(player));

        backend.events.clear();
        service.transitionToMenu(player, () -> backend.events.add("openMenu"));
        assertEquals(Arrays.asList("openMenu", "closeDialog"), backend.events);
        assertEquals(1, backend.closeCount.get());
        assertFalse(service.isDialogActive(player));

        // 3. 再次 closeIfOpen 幂等不重复发包
        service.closeIfOpen(player);
        assertEquals(1, backend.closeCount.get());

        // 4. shutdown 清空活跃集合与待发任务
        assertTrue(service.show(player, spec));
        assertTrue(service.isDialogActive(player));
        service.shutdown();
        assertFalse(service.isDialogActive(player));
    }

    private static void mockOpenInventoryType(Player player, InventoryType type) {
        Inventory top = mock(Inventory.class);
        when(top.getType()).thenReturn(type);
        InventoryView view = mock(InventoryView.class);
        when(view.getTopInventory()).thenReturn(top);
        when(player.getOpenInventory()).thenReturn(view);
    }

    private static Player mockJavaPlayer(String name) {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(new UUID(0x123456789ABCDEF0L, 0x0FEDCBA987654321L));
        when(player.isOnline()).thenReturn(true);
        return player;
    }

    private static synchronized void ensureTestBukkitServer() {
        if (Bukkit.getServer() != null) {
            return;
        }
        Server server = (Server) Proxy.newProxyInstance(
                DialogServiceAndRegistryTest.class.getClassLoader(),
                new Class<?>[]{Server.class},
                (proxy, method, args) -> {
                    String name = method.getName();
                    if ("getLogger".equals(name)) {
                        return java.util.logging.Logger.getLogger("YLibDialogTest");
                    }
                    if ("getName".equals(name)) {
                        return "YLibDialogTest";
                    }
                    if ("toString".equals(name)) {
                        return "YLibDialogTestServer";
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
}
