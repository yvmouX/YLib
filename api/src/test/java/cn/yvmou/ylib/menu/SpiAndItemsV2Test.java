package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuItems;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import cn.yvmou.ylib.menu.spi.MenuBackground;
import cn.yvmou.ylib.menu.spi.MenuEconomyProvider;
import cn.yvmou.ylib.menu.spi.MenuItemProvider;
import cn.yvmou.ylib.menu.spi.MenuPlaceholderResolver;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.spi.MenuTextRenderer;
import cn.yvmou.ylib.menu.spi.MenuTitleDecorator;
import cn.yvmou.ylib.menu.spi.MenuTitleUpdater;
import cn.yvmou.ylib.scheduler.UniversalScheduler;
import cn.yvmou.ylib.scheduler.UniversalTask;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemFactory;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.profile.PlayerProfile;
import org.bukkit.profile.PlayerTextures;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyLong;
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
 * Menu v2 M1 能力单测：SPI 插件隔离与全局回退、自定义物品/头颅/富属性与帧动画解析、
 * 文本渲染与无 Adventure 降级、实体/全局/定时调度句柄取消以及上下文/会话扩展。
 */
final class SpiAndItemsV2Test {

    @BeforeAll
    static void installServer() {
        TestServer.install();
    }

    @AfterEach
    void tearDown() {
        Menus.shutdownAll();
        MenuSpiRegistry.clearAll();
        MenuScheduler.reset();
    }

    // ---------- 1. MenuSpiRegistry 插件隔离与全局回退 ----------

    @Test
    @DisplayName("MenuSpiRegistry：6 类 SPI 按插件隔离、未注册回退全局默认、clear 仅清理指定插件")
    void spiRegistryPluginIsolationAndGlobalFallback() {
        Plugin pluginA = mock(Plugin.class);
        Plugin pluginB = mock(Plugin.class);

        MenuItemProvider globalCe = (id, ctx) -> new ItemStack(Material.GOLD_INGOT);
        MenuItemProvider pluginACe = (id, ctx) -> new ItemStack(Material.DIAMOND);
        MenuPlaceholderResolver globalPh = (p, text, ctx) -> text.replace("%g%", "GLOBAL");
        MenuPlaceholderResolver pluginAPh = (p, text, ctx) -> text.replace("%g%", "PLUGIN_A");
        MenuTextRenderer globalText = fixedRenderer("[G]");
        MenuTextRenderer pluginAText = fixedRenderer("[A]");
        MenuTitleDecorator globalDec = (p, comp, legacy, bg, ctx) -> "G:" + legacy;
        MenuTitleDecorator pluginADec = (p, comp, legacy, bg, ctx) -> "A:" + legacy;
        MenuTitleUpdater globalUpd = (p, view, comp, legacy) -> true;
        MenuTitleUpdater pluginAUpd = (p, view, comp, legacy) -> false;
        MenuEconomyProvider globalEco = fixedEconomy(10.0D);
        MenuEconomyProvider pluginAEco = fixedEconomy(99.0D);

        // 全局默认注册（plugin == null），前缀大小写与末尾冒号归一化
        MenuSpiRegistry.registerItemProvider(null, " CE: ", globalCe);
        MenuSpiRegistry.registerPlaceholderResolver(null, globalPh);
        MenuSpiRegistry.registerTextRenderer(null, globalText);
        MenuSpiRegistry.registerTitleDecorator(null, globalDec);
        MenuSpiRegistry.registerTitleUpdater(null, globalUpd);
        MenuSpiRegistry.registerEconomyProvider(null, globalEco);

        // 插件 A 独立覆盖
        MenuSpiRegistry.registerItemProvider(pluginA, "ce", pluginACe);
        MenuSpiRegistry.registerPlaceholderResolver(pluginA, pluginAPh);
        MenuSpiRegistry.registerTextRenderer(pluginA, pluginAText);
        MenuSpiRegistry.registerTitleDecorator(pluginA, pluginADec);
        MenuSpiRegistry.registerTitleUpdater(pluginA, pluginAUpd);
        MenuSpiRegistry.registerEconomyProvider(pluginA, pluginAEco);

        // 插件 A 命中自身注册
        assertSame(pluginACe, MenuSpiRegistry.itemProvider(pluginA, "CE:"));
        assertSame(pluginAPh, MenuSpiRegistry.placeholderResolver(pluginA));
        assertSame(pluginAText, MenuSpiRegistry.textRenderer(pluginA));
        assertSame(pluginAText, MenuSpiRegistry.customTextRenderer(pluginA));
        assertSame(pluginADec, MenuSpiRegistry.titleDecorator(pluginA));
        assertSame(pluginAUpd, MenuSpiRegistry.titleUpdater(pluginA));
        assertSame(pluginAEco, MenuSpiRegistry.economyProvider(pluginA));

        // 插件 B 回退到全局默认
        assertSame(globalCe, MenuSpiRegistry.itemProvider(pluginB, "ce"));
        assertSame(globalPh, MenuSpiRegistry.placeholderResolver(pluginB));
        assertSame(globalText, MenuSpiRegistry.textRenderer(pluginB));
        assertSame(globalDec, MenuSpiRegistry.titleDecorator(pluginB));
        assertSame(globalUpd, MenuSpiRegistry.titleUpdater(pluginB));
        assertSame(globalEco, MenuSpiRegistry.economyProvider(pluginB));

        // 清理插件 A 后，插件 A 回退到全局默认，全局与插件 B 不受影响
        MenuSpiRegistry.clear(pluginA);
        assertSame(globalCe, MenuSpiRegistry.itemProvider(pluginA, "ce"));
        assertSame(globalPh, MenuSpiRegistry.placeholderResolver(pluginA));
        assertSame(globalText, MenuSpiRegistry.textRenderer(pluginA));
        assertSame(globalDec, MenuSpiRegistry.titleDecorator(pluginA));
        assertSame(globalUpd, MenuSpiRegistry.titleUpdater(pluginA));
        assertSame(globalEco, MenuSpiRegistry.economyProvider(pluginA));

        // 清理全局默认后，textRenderer 永不返回 null（回退内置默认渲染器）
        MenuSpiRegistry.clear(null);
        assertNull(MenuSpiRegistry.itemProvider(pluginB, "ce"));
        assertNull(MenuSpiRegistry.customTextRenderer(pluginB));
        assertSame(MenuTextRenderer.defaultRenderer(), MenuSpiRegistry.textRenderer(pluginB));
    }

    @Test
    @DisplayName("MenuSpiRegistry：外部占位符解析、异常兜底与 MenuEconomyProvider 默认格式化")
    void spiPlaceholderFaultToleranceAndEconomyFormat() {
        Plugin plugin = mock(Plugin.class);
        Player viewer = mock(Player.class);

        assertEquals("hello %x%", MenuSpiRegistry.resolvePlaceholders(plugin, viewer, "hello %x%", null));

        MenuSpiRegistry.registerPlaceholderResolver(plugin, (p, text, ctx) -> {
            throw new IllegalStateException("PAPI boom");
        });
        assertEquals("hello %x%", MenuSpiRegistry.resolvePlaceholders(plugin, viewer, "hello %x%", null));

        MenuEconomyProvider eco = fixedEconomy(123.5D);
        assertEquals("100", eco.format(null, 100.0D));
        assertEquals("12.5 coins", eco.format("coins", 12.50D));
        assertEquals("0 gems", eco.format("gems", 0.0D));
    }

    // ---------- 2. ce: 自定义物品 / head: 头颅 / Items.merge ----------

    @Test
    @DisplayName("ce: 自定义物品解析返回克隆、支持占位符与自定义 matches，解析失败回退 PAPER")
    void customItemProviderResolveMatchesAndFallback() {
        Plugin plugin = mock(Plugin.class);
        final ItemStack template = new ItemStack(Material.NETHER_STAR, 2);
        final AtomicReference<String> lastResolvedId = new AtomicReference<String>();

        Menus.itemProvider(plugin, "ce", new MenuItemProvider() {
            @Override
            public ItemStack resolve(String id, MenuContext ctx) {
                lastResolvedId.set(id);
                if ("pt:vip_star".equals(id)) {
                    return template;
                }
                return null;
            }

            @Override
            public boolean matches(ItemStack stack, String id, MenuContext ctx) {
                return "pt:vip_star".equals(id) && stack != null && stack.getType() == Material.NETHER_STAR;
            }
        });

        MenuContext ctx = stubContext(plugin, "Alice", Collections.singletonMap("itemId", "pt:vip_star"));
        ItemStack resolved = MenuSpiRegistry.resolveItem(plugin, "ce:{arg.itemId}", ctx);
        assertNotNull(resolved);
        assertEquals("pt:vip_star", lastResolvedId.get());
        assertEquals(Material.NETHER_STAR, resolved.getType());
        assertNotSame(template, resolved, "返回物品必须是克隆，不能污染提供者内部模板");
        resolved.setAmount(1);
        assertEquals(2, template.getAmount());

        assertTrue(MenuSpiRegistry.matchesItem(plugin, new ItemStack(Material.NETHER_STAR), "ce:pt:vip_star", ctx));
        assertFalse(MenuSpiRegistry.matchesItem(plugin, new ItemStack(Material.DIAMOND), "ce:pt:vip_star", ctx));

        // Items.ofCustom 正常解析与未命中回退 PAPER
        Items validCustom = Items.ofCustom("ce:pt:vip_star").build();
        assertEquals(Material.NETHER_STAR, validCustom.render(ctx, null, null, plugin).getType());

        Items missingCustom = Items.ofCustom("ce:pt:not_exists").build();
        assertEquals(Material.PAPER, missingCustom.render(ctx, null, null, plugin).getType());

        // vanilla: 与 minecraft: 前缀
        ItemStack vanilla = MenuSpiRegistry.resolveItem(plugin, "vanilla:emerald", ctx);
        assertNotNull(vanilla);
        assertEquals(Material.EMERALD, vanilla.getType());
        assertTrue(MenuSpiRegistry.matchesItem(plugin, vanilla, "minecraft:emerald", ctx));
    }

    @Test
    @DisplayName("head: 原生头颅支持玩家名 / UUID / 纹理 URL / Base64 JSON 及其匹配与单次 applySkull")
    void headSkullResolutionAndMatching() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            ItemFactory factory = mock(ItemFactory.class);
            SkullMeta skullMeta = mock(SkullMeta.class);
            final AtomicReference<OfflinePlayer> storedOwner = new AtomicReference<OfflinePlayer>();
            final AtomicReference<PlayerProfile> storedProfile = new AtomicReference<PlayerProfile>();

            when(skullMeta.clone()).thenReturn(skullMeta);
            when(factory.getItemMeta(Material.PLAYER_HEAD)).thenReturn(skullMeta);
            when(factory.isApplicable(any(ItemMeta.class), eq(Material.PLAYER_HEAD))).thenReturn(true);
            when(factory.asMetaFor(any(ItemMeta.class), eq(Material.PLAYER_HEAD)))
                    .thenAnswer(inv -> inv.getArgument(0));
            when(factory.updateMaterial(any(ItemMeta.class), any(Material.class)))
                    .thenAnswer(inv -> inv.getArgument(1));
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);

            doAnswer(inv -> {
                storedOwner.set(inv.getArgument(0));
                return true;
            }).when(skullMeta).setOwningPlayer(any(OfflinePlayer.class));
            when(skullMeta.getOwningPlayer()).thenAnswer(inv -> storedOwner.get());

            doAnswer(inv -> {
                storedProfile.set(inv.getArgument(0));
                return null;
            }).when(skullMeta).setOwnerProfile(any(PlayerProfile.class));
            when(skullMeta.getOwnerProfile()).thenAnswer(inv -> storedProfile.get());

            // 1) 在线玩家名
            Player steve = mock(Player.class);
            UUID steveId = UUID.randomUUID();
            when(steve.getUniqueId()).thenReturn(steveId);
            when(steve.getName()).thenReturn("Steve");
            bukkit.when(() -> Bukkit.getPlayerExact("Steve")).thenReturn(steve);

            ItemStack byName = MenuSpiRegistry.resolveItem(null, "head:Steve", null);
            assertNotNull(byName);
            assertEquals(Material.PLAYER_HEAD, byName.getType());
            assertSame(steve, storedOwner.get());
            assertTrue(MenuItems.matchesHead(byName, "head:Steve"));

            // 2) UUID
            UUID targetId = UUID.randomUUID();
            OfflinePlayer offline = mock(OfflinePlayer.class);
            when(offline.getUniqueId()).thenReturn(targetId);
            bukkit.when(() -> Bukkit.getOfflinePlayer(targetId)).thenReturn(offline);
            storedOwner.set(null);

            ItemStack byUuid = MenuItems.resolveHead("skull:" + targetId.toString());
            assertEquals(Material.PLAYER_HEAD, byUuid.getType());
            assertSame(offline, storedOwner.get());
            assertTrue(MenuItems.matchesHead(byUuid, targetId.toString()));

            // 3) Base64 皮肤 JSON -> PlayerProfile / PlayerTextures
            String urlStr = "https://textures.minecraft.net/texture/abcdef1234567890abcdef1234567890abcdef12";
            String json = "{\"textures\":{\"SKIN\":{\"url\":\"" + urlStr + "\"}}}";
            String b64 = Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));

            PlayerProfile profile = mock(PlayerProfile.class);
            PlayerTextures textures = mock(PlayerTextures.class);
            final AtomicReference<URL> skinUrl = new AtomicReference<URL>();
            when(profile.getTextures()).thenReturn(textures);
            doAnswer(inv -> {
                skinUrl.set(inv.getArgument(0));
                return null;
            }).when(textures).setSkin(any(URL.class));
            when(textures.getSkin()).thenAnswer(inv -> skinUrl.get());
            bukkit.when(() -> Bukkit.createPlayerProfile(any(UUID.class))).thenReturn(profile);

            ItemStack byBase64 = MenuItems.resolveHead("head:" + b64);
            assertEquals(Material.PLAYER_HEAD, byBase64.getType());
            assertEquals(urlStr, skinUrl.get().toExternalForm());
            assertTrue(MenuItems.matchesHead(byBase64, urlStr));

            // 4) Items.merge 当仅设置 skull（无 material）渲染时不重复调用 setOwningPlayer
            storedOwner.set(null);
            Items headOnly = Items.of(Material.PLAYER_HEAD).skull("Steve").build();
            headOnly.render(null, null, null, null);
            verify(skullMeta, times(2)).setOwningPlayer(steve); // 前面 byName 1 次 + 这里 1 次，总共 2 次
        }
    }

    @Test
    @DisplayName("Items.merge：of(ItemStack) 顶掉底材质/customExpr，且正确合并富属性与 Map")
    void itemsMergeSemanticsAndRichProperties() {
        Items base = Items.ofCustom("ce:pt:base_icon")
                .name("&7Base")
                .lore("line1")
                .amount(2)
                .customModelData(100)
                .itemModel("pt:gui/base")
                .hideTooltip(true)
                .glow(true)
                .unbreakable(true)
                .damage(5)
                .color(0x112233)
                .enchant("sharpness", 2)
                .pdc("ns:k1", "v1")
                .pdc("ns:shared", "old")
                .flags(ItemFlag.HIDE_ATTRIBUTES)
                .build();

        // top 用 ItemStack 覆盖：必须清除 bottom 的 customExpr / material
        ItemStack rawStack = new ItemStack(Material.EMERALD, 4);
        Items stackOverride = Items.of(rawStack)
                .name("&aTop")
                .enchant("unbreaking", 3)
                .pdc("ns:shared", "new")
                .pdc("ns:k2", "v2")
                .realItem(true)
                .build();

        Items merged = Items.merge(base, stackOverride);
        assertNull(merged.material());
        assertNull(merged.customExpr());
        assertNotNull(merged.rawStack());
        assertEquals(Material.EMERALD, merged.rawStack().getType());
        assertEquals("&aTop", merged.name());
        assertEquals(Collections.singletonList("line1"), merged.lore());
        assertEquals(Integer.valueOf(100), merged.customModelData());
        assertEquals("pt:gui/base", merged.itemModel());
        assertTrue(merged.hideTooltip());
        assertTrue(merged.glowing());
        assertTrue(merged.unbreakable());
        assertEquals(Integer.valueOf(5), merged.damage());
        assertEquals(Integer.valueOf(0x112233), merged.color());
        assertTrue(merged.isRealItem());
        assertEquals(Integer.valueOf(2), merged.enchantments().get("sharpness"));
        assertEquals(Integer.valueOf(3), merged.enchantments().get("unbreaking"));
        assertEquals("v1", merged.pdc().get("ns:k1"));
        assertEquals("new", merged.pdc().get("ns:shared"));
        assertEquals("v2", merged.pdc().get("ns:k2"));
    }

    // ---------- 3. MenuItemSpec 全属性解析、帧列表与 applyExtraMeta ----------

    @Test
    @DisplayName("MenuItemSpec.parseItem：全属性解析、颜色格式、附魔列表（含命名空间+空格）与 flags ALL")
    void itemSpecParsesAllAttributes() throws Exception {
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "item:\n"
                        + "  material: LEATHER_CHESTPLATE\n"
                        + "  name: '<gold>勇士胸甲'\n"
                        + "  lore:\n"
                        + "    - '&7第一行'\n"
                        + "    - '&7数量 {arg.qty}'\n"
                        + "  amount: '{arg.qty}'\n"
                        + "  custom-model-data: 2048\n"
                        + "  item-model: 'pt:armor/hero'\n"
                        + "  hide-tooltip: true\n"
                        + "  glow: true\n"
                        + "  unbreakable: true\n"
                        + "  damage: 12\n"
                        + "  color: '#FF8040'\n"
                        + "  flags: ALL\n"
                        + "  enchantments:\n"
                        + "    - 'unbreaking:3'\n"
                        + "    - 'minecraft:sharpness 5'\n"
                        + "  potion-type: STRONG_HEALING\n"
                        + "  pdc:\n"
                        + "    pt:tag: '{arg.tag}'\n"
                        + "  real-item: true\n"
        );

        Items parsed = MenuItemSpec.parseItem(null, yaml.getConfigurationSection("item"), null);
        assertNotNull(parsed);
        assertEquals(Material.LEATHER_CHESTPLATE, parsed.material());
        assertEquals("<gold>勇士胸甲", parsed.name());
        assertEquals(Arrays.asList("&7第一行", "&7数量 {arg.qty}"), parsed.lore());
        assertEquals("{arg.qty}", parsed.amountPlaceholder());
        assertEquals(Integer.valueOf(2048), parsed.customModelData());
        assertEquals("pt:armor/hero", parsed.itemModel());
        assertTrue(parsed.hideTooltip());
        assertTrue(parsed.glowing());
        assertTrue(parsed.unbreakable());
        assertEquals(Integer.valueOf(12), parsed.damage());
        assertEquals(Integer.valueOf(0xFF8040), parsed.color());
        assertArrayEquals(ItemFlag.values(), parsed.itemFlags());
        assertEquals(Integer.valueOf(3), parsed.enchantments().get("unbreaking"));
        assertEquals(Integer.valueOf(5), parsed.enchantments().get("minecraft:sharpness"));
        assertEquals("STRONG_HEALING", parsed.potion());
        assertEquals("{arg.tag}", parsed.pdc().get("pt:tag"));
        assertTrue(parsed.isRealItem());

        // 颜色解析覆盖多种格式
        assertEquals(Integer.valueOf(0x12AB34), MenuItemSpec.parseColor("#12AB34"));
        assertEquals(Integer.valueOf(0x12AB34), MenuItemSpec.parseColor("0x12AB34"));
        assertEquals(Integer.valueOf(0x12AB34), MenuItemSpec.parseColor("12AB34"));
        assertEquals(Integer.valueOf((255 << 16) | (128 << 8) | 64), MenuItemSpec.parseColor("255, 128, 64"));
        assertEquals(Integer.valueOf(0x00FF00), MenuItemSpec.parseColor(Integer.valueOf(0x00FF00)));
        assertNotNull(MenuItemSpec.parseColor("RED"));
        assertNull(MenuItemSpec.parseColor("not_a_color"));
    }

    @Test
    @DisplayName("MenuItemSpec.parseFrames：显式 frames、标量列表轮播与 lore-frames 三种写法")
    void itemSpecParsesAnimationFrames() throws Exception {
        // 1) 显式 frames 继承外层共享字段
        YamlConfiguration y1 = new YamlConfiguration();
        y1.loadFromString(
                "btn:\n"
                        + "  lore:\n"
                        + "    - '&7共享说明'\n"
                        + "  frames:\n"
                        + "    - material: DIAMOND\n"
                        + "      name: '&b帧1'\n"
                        + "    - material: EMERALD\n"
                        + "      name: '&a帧2'\n"
        );
        List<Items> explicitFrames = MenuItemSpec.parseFrames(null, y1.getConfigurationSection("btn"), null);
        assertEquals(2, explicitFrames.size());
        assertEquals(Material.DIAMOND, explicitFrames.get(0).material());
        assertEquals("&b帧1", explicitFrames.get(0).name());
        assertEquals(Collections.singletonList("&7共享说明"), explicitFrames.get(0).lore());
        assertEquals(Material.EMERALD, explicitFrames.get(1).material());
        assertEquals("&a帧2", explicitFrames.get(1).name());
        assertEquals(Collections.singletonList("&7共享说明"), explicitFrames.get(1).lore());

        // 2) 标量字段列表轮播 + lore-frames（不同长度按取模循环对齐）
        YamlConfiguration y2 = new YamlConfiguration();
        y2.loadFromString(
                "btn:\n"
                        + "  material: [RED_WOOL, GREEN_WOOL]\n"
                        + "  name: ['&c一', '&a二', '&b三']\n"
                        + "  lore-frames:\n"
                        + "    - ['L1']\n"
                        + "    - ['L2']\n"
        );
        List<Items> scalarFrames = MenuItemSpec.parseFrames(null, y2.getConfigurationSection("btn"), null);
        assertEquals(3, scalarFrames.size());
        assertEquals(Material.RED_WOOL, scalarFrames.get(0).material());
        assertEquals("&c一", scalarFrames.get(0).name());
        assertEquals(Collections.singletonList("L1"), scalarFrames.get(0).lore());

        assertEquals(Material.GREEN_WOOL, scalarFrames.get(1).material());
        assertEquals("&a二", scalarFrames.get(1).name());
        assertEquals(Collections.singletonList("L2"), scalarFrames.get(1).lore());

        assertEquals(Material.RED_WOOL, scalarFrames.get(2).material());
        assertEquals("&b三", scalarFrames.get(2).name());
        assertEquals(Collections.singletonList("L1"), scalarFrames.get(2).lore());
    }

    @Test
    @DisplayName("MenuItems.applyExtraMeta：写入 CMD / 耐久 / 皮革色 / Flags / PDC 并安全跳过高版本 API")
    void applyExtraMetaWritesSupportedFieldsSafely() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            ItemFactory factory = mock(ItemFactory.class);
            LeatherArmorMeta leatherMeta = mock(LeatherArmorMeta.class,
                    org.mockito.Mockito.withSettings().extraInterfaces(Damageable.class));
            PersistentDataContainer pdc = mock(PersistentDataContainer.class);
            when(leatherMeta.clone()).thenReturn(leatherMeta);
            when(leatherMeta.getPersistentDataContainer()).thenReturn(pdc);
            when(factory.getItemMeta(Material.LEATHER_CHESTPLATE)).thenReturn(leatherMeta);
            when(factory.isApplicable(any(ItemMeta.class), eq(Material.LEATHER_CHESTPLATE))).thenReturn(true);
            when(factory.asMetaFor(any(ItemMeta.class), eq(Material.LEATHER_CHESTPLATE)))
                    .thenAnswer(inv -> inv.getArgument(0));
            when(factory.updateMaterial(any(ItemMeta.class), any(Material.class)))
                    .thenAnswer(inv -> inv.getArgument(1));
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);

            Plugin plugin = mock(Plugin.class);
            when(plugin.getName()).thenReturn("testplugin");
            Map<String, String> args = new LinkedHashMap<String, String>();
            args.put("qty", "3");
            args.put("badge", "vip");
            MenuContext ctx = stubContext(plugin, "Bob", args);

            // 可堆叠物品验证 amountPlaceholder 动态数量展开
            ItemMeta diamondMeta = mock(ItemMeta.class);
            when(diamondMeta.clone()).thenReturn(diamondMeta);
            when(factory.getItemMeta(Material.DIAMOND)).thenReturn(diamondMeta);
            when(factory.isApplicable(any(ItemMeta.class), eq(Material.DIAMOND))).thenReturn(true);
            when(factory.asMetaFor(any(ItemMeta.class), eq(Material.DIAMOND)))
                    .thenAnswer(inv -> inv.getArgument(0));
            ItemStack stacked = Items.of(Material.DIAMOND).amountPlaceholder("{arg.qty}").build()
                    .render(ctx, "&b钻石", null, plugin);
            assertEquals(3, stacked.getAmount());

            // 皮革胸甲（最大堆叠=1）验证自动夹紧到堆叠上限并写入全部富属性
            Items spec = Items.of(Material.LEATHER_CHESTPLATE)
                    .amountPlaceholder("{arg.qty}")
                    .customModelData(77)
                    .itemModel("pt:custom/chest")
                    .hideTooltip(true)
                    .unbreakable(true)
                    .damage(9)
                    .color(0x336699)
                    .flags(ItemFlag.HIDE_DYE, ItemFlag.HIDE_ATTRIBUTES)
                    .pdc("pt:rank", "{arg.badge}")
                    .build();

            ItemStack built = spec.render(ctx, "&e护甲", Collections.singletonList("&7测试"), plugin);
            assertEquals(1, built.getAmount(), "不可堆叠装备数量应夹紧在 maxStackSize=1");
            assertEquals(Material.LEATHER_CHESTPLATE, built.getType());
            verify(leatherMeta).setCustomModelData(Integer.valueOf(77));
            verify(leatherMeta).setUnbreakable(true);
            verify((Damageable) leatherMeta).setDamage(9);
            verify(leatherMeta).setColor(Color.fromRGB(0x336699));
            verify(leatherMeta).addItemFlags(ItemFlag.HIDE_DYE, ItemFlag.HIDE_ATTRIBUTES);
            verify(pdc).set(eq(NamespacedKey.fromString("pt:rank")), eq(PersistentDataType.STRING), eq("vip"));
        }
    }

    // ---------- 4. MenuTextRenderer MiniMessage + Legacy + 降级 ----------

    @Test
    @DisplayName("MenuTextRenderer：默认实现支持 MiniMessage / & 色码 / Hex，且无 Component 时平滑降级 setDisplayName")
    void textRendererMiniMessageLegacyAndFallback() {
        MenuTextRenderer def = MenuTextRenderer.defaultRenderer();
        assertNull(def.renderComponent(null, null));
        assertNull(def.renderLegacy(null, null));
        assertEquals("", def.renderLegacy(null, ""));

        // & 色码、Hex 与 MiniMessage 标签均能渲染为含 § 的字符串，且产出非空 Component
        String legacy = def.renderLegacy(null, "&a绿色 <#FF8800>橙色 <bold>加粗</bold>");
        assertNotNull(legacy);
        assertTrue(legacy.contains("\u00A7"));
        assertTrue(legacy.contains("绿色"));
        assertTrue(legacy.contains("橙色"));
        assertTrue(legacy.contains("加粗"));
        Object comp = def.renderComponent(null, "<green>你好</green>");
        assertNotNull(comp);
        assertEquals("net.kyori.adventure.text.Component", comp.getClass().getInterfaces().length > 0
                ? findComponentInterface(comp.getClass()) : comp.getClass().getName());

        // 模拟无 Adventure / Component 返回 null 时的纯 Spigot 降级路径
        MenuTextRenderer legacyOnly = new MenuTextRenderer() {
            @Override
            public Object renderComponent(Player viewer, String text) {
                return null;
            }

            @Override
            public String renderLegacy(Player viewer, String text) {
                return text == null ? null : text.replace('&', '\u00A7');
            }
        };

        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            ItemFactory factory = mock(ItemFactory.class);
            ItemMeta meta = mock(ItemMeta.class);
            when(meta.clone()).thenReturn(meta);
            when(factory.getItemMeta(Material.DIAMOND)).thenReturn(meta);
            when(factory.isApplicable(any(ItemMeta.class), eq(Material.DIAMOND))).thenReturn(true);
            when(factory.asMetaFor(any(ItemMeta.class), eq(Material.DIAMOND)))
                    .thenAnswer(inv -> inv.getArgument(0));
            when(factory.updateMaterial(any(ItemMeta.class), any(Material.class)))
                    .thenAnswer(inv -> inv.getArgument(1));
            bukkit.when(Bukkit::getItemFactory).thenReturn(factory);

            Plugin plugin = mock(Plugin.class);
            Menus.textRenderer(plugin, legacyOnly);
            Items item = Items.of(Material.DIAMOND).name("&b钻石").lore("&7行一\n&7行二").build();
            item.render(null, "&b钻石", Collections.singletonList("&7行一\n&7行二"), plugin);

            verify(meta).setDisplayName("\u00A7b钻石");
            verify(meta).setLore(Arrays.asList("\u00A77行一", "\u00A77行二"));
        }
    }

    // ---------- 5. MenuScheduler 实体 / 全局 / 定时句柄取消 ----------

    @Test
    @DisplayName("MenuScheduler：实体线程、全局线程、定时任务调度及 MenuTaskHandle 双向取消保护")
    void menuSchedulerEntityGlobalTimerAndCancel() {
        Plugin plugin = mock(Plugin.class);
        Player viewer = mock(Player.class);
        UniversalScheduler scheduler = mock(UniversalScheduler.class);

        final AtomicReference<Runnable> capturedEntityLater = new AtomicReference<Runnable>();
        final AtomicReference<Runnable> capturedEntityTimer = new AtomicReference<Runnable>();
        final AtomicReference<Runnable> capturedGlobal = new AtomicReference<Runnable>();

        UniversalTask laterTask = mock(UniversalTask.class);
        UniversalTask timerTask = mock(UniversalTask.class);
        UniversalTask globalTask = mock(UniversalTask.class);

        when(scheduler.runLater(eq(plugin), eq((Entity) viewer), any(Runnable.class), eq(10L)))
                .thenAnswer(inv -> {
                    capturedEntityLater.set(inv.getArgument(2));
                    return laterTask;
                });
        when(scheduler.runTimer(eq(plugin), eq((Entity) viewer), any(Runnable.class), eq(5L), isNull(), eq(20L)))
                .thenAnswer(inv -> {
                    capturedEntityTimer.set(inv.getArgument(2));
                    return timerTask;
                });
        when(scheduler.runTask(eq(plugin), any(Runnable.class)))
                .thenAnswer(inv -> {
                    capturedGlobal.set(inv.getArgument(1));
                    return globalTask;
                });

        MenuScheduler.registerScheduler(plugin, scheduler);

        final AtomicInteger laterRuns = new AtomicInteger();
        MenuTaskHandle h1 = MenuScheduler.runLater(plugin, viewer, laterRuns::incrementAndGet, 10L);
        assertNotNull(capturedEntityLater.get());
        h1.cancel();
        verify(laterTask, times(1)).cancel();
        capturedEntityLater.get().run();
        assertEquals(0, laterRuns.get(), "取消句柄后即便底层回调仍被触发也绝不再执行业务任务");

        final AtomicInteger timerRuns = new AtomicInteger();
        MenuTaskHandle h2 = MenuScheduler.runTimer(plugin, viewer, timerRuns::incrementAndGet, 5L, 20L);
        assertNotNull(capturedEntityTimer.get());
        capturedEntityTimer.get().run();
        assertEquals(1, timerRuns.get());
        h2.cancel();
        verify(timerTask, times(1)).cancel();
        capturedEntityTimer.get().run();
        assertEquals(1, timerRuns.get(), "定时句柄取消后不再执行");

        final AtomicInteger globalRuns = new AtomicInteger();
        MenuTaskHandle h3 = MenuScheduler.runGlobal(plugin, globalRuns::incrementAndGet);
        assertNotNull(capturedGlobal.get());
        capturedGlobal.get().run();
        assertEquals(1, globalRuns.get());
        h3.cancel();
        verify(globalTask, times(1)).cancel();

        // 无调度器时 runTimer 返回安全可取消句柄且不死循环
        MenuScheduler.clear(plugin);
        assertFalse(MenuScheduler.injected(plugin));
        MenuTaskHandle offlineHandle = MenuScheduler.runTimer(null, null, () -> {
            throw new AssertionError("离线无调度器时 runTimer 不应同步执行");
        }, 5L, 5L);
        assertNotNull(offlineHandle);
        offlineHandle.cancel();
    }

    // ---------- 6. MenuSession 与 MenuContext v2 契约 ----------

    @Test
    @DisplayName("MenuSession & MenuContext：increment/remove/layoutIndex 与内置变量不被同名裸参数覆盖")
    void sessionAndContextV2Contract() {
        Player viewer = mock(Player.class);
        UUID uuid = UUID.randomUUID();
        when(viewer.getUniqueId()).thenReturn(uuid);
        when(viewer.getName()).thenReturn("Steve");

        MenuSession session = MenuSession.of("v2:test", viewer, 1800L);
        assertEquals(0, session.layoutIndex());
        session.layoutIndex(2);
        assertEquals(2, session.layoutIndex());
        session.put("mode", "vip");
        assertEquals(1.5D, session.increment("score", 1.5D), 1e-9);
        assertEquals(4.0D, session.increment("score", 2.5D), 1e-9);
        assertTrue(session.keys().contains("mode"));
        assertTrue(session.keys().contains("score"));
        session.remove("mode");
        assertNull(session.get("mode"));

        Plugin plugin = mock(Plugin.class);
        Menus.placeholderResolver(plugin, (p, text, ctx) -> text.replace("%ext%", "OK"));

        Map<String, String> args = new LinkedHashMap<String, String>();
        args.put("tab", "weapons");
        args.put("player", "SPOOFED");
        args.put("page", "999");

        MenuContext ctx = stubContext(plugin, viewer, session, args);
        String resolved = ctx.resolveText(
                "{player}|{arg.player}|{page}|{arg.page}|{layout}/{layouts}|{arg.tab}|{tab}|{meta.score}|%ext%");
        assertEquals("Steve|SPOOFED|1|999|3/3|weapons|weapons|4.0|OK", resolved);

        session.reset();
        assertEquals(0, session.layoutIndex());
        assertTrue(session.keys().isEmpty());
    }

    @Test
    @DisplayName("MenuBackground：值语义与字段访问器")
    void menuBackgroundValueSemantics() {
        MenuBackground bg1 = new MenuBackground("pt:gui/shop", -8, -168, "&e商店");
        MenuBackground bg2 = new MenuBackground("pt:gui/shop", -8, -168, "&e商店");
        MenuBackground bg3 = new MenuBackground("pt:gui/shop", -8, -168);

        assertEquals("pt:gui/shop", bg1.image());
        assertEquals(-8, bg1.shift());
        assertEquals(-168, bg1.backShift());
        assertEquals("&e商店", bg1.bedrockFallback());
        assertNull(bg3.bedrockFallback());
        assertEquals(bg1, bg2);
        assertEquals(bg1.hashCode(), bg2.hashCode());
        assertFalse(bg1.equals(bg3));
    }

    // ---------- 辅助 ----------

    private static MenuTextRenderer fixedRenderer(final String prefix) {
        return new MenuTextRenderer() {
            @Override
            public Object renderComponent(Player viewer, String text) {
                return null;
            }

            @Override
            public String renderLegacy(Player viewer, String text) {
                return prefix + text;
            }
        };
    }

    private static MenuEconomyProvider fixedEconomy(final double balance) {
        return new MenuEconomyProvider() {
            @Override
            public double balance(Player player, String currency) {
                return balance;
            }

            @Override
            public boolean withdraw(Player player, String currency, double amount) {
                return true;
            }

            @Override
            public boolean deposit(Player player, String currency, double amount) {
                return true;
            }
        };
    }

    private static String findComponentInterface(Class<?> cls) {
        for (Class<?> cur = cls; cur != null; cur = cur.getSuperclass()) {
            for (Class<?> iface : cur.getInterfaces()) {
                if ("net.kyori.adventure.text.Component".equals(iface.getName())) {
                    return iface.getName();
                }
                String nested = findComponentInterface(iface);
                if (nested != null) {
                    return nested;
                }
            }
        }
        return null;
    }

    private static MenuContext stubContext(Plugin plugin, String playerName, Map<String, String> args) {
        Player player = mock(Player.class);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.getName()).thenReturn(playerName);
        return stubContext(plugin, player, MenuSession.of("stub", player, 1800L), args);
    }

    private static MenuContext stubContext(final Plugin plugin, final Player viewer,
                                           final MenuSession session, final Map<String, String> args) {
        return new MenuContext() {
            @Override
            public Player viewer() {
                return viewer;
            }

            @Override
            public ClickType clickType() {
                return null;
            }

            @Override
            public InventoryClickEvent event() {
                return null;
            }

            @Override
            public MenuControl menu() {
                return null;
            }

            @Override
            public MenuSession session() {
                return session;
            }

            @Override
            public List<Slot> symbolSlots() {
                return Collections.emptyList();
            }

            @Override
            public Slot slot() {
                return null;
            }

            @Override
            public int page() {
                return session == null ? 0 : session.page();
            }

            @Override
            public void page(int page) {
                if (session != null) {
                    session.page(page);
                }
            }

            @Override
            public int perPage() {
                return 0;
            }

            @Override
            public int pageCount() {
                return -1;
            }

            @Override
            public int indexInSymbol(Slot slot) {
                return -1;
            }

            @Override
            public Map<String, String> args() {
                return args == null ? Collections.<String, String>emptyMap() : args;
            }

            @Override
            public int layoutIndex() {
                return session == null ? 0 : session.layoutIndex();
            }

            @Override
            public int layoutCount() {
                return 3;
            }

            @Override
            public Plugin plugin() {
                return plugin;
            }
        };
    }
}
