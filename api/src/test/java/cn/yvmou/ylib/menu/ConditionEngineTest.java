package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.bedrock.BedrockClients;
import cn.yvmou.ylib.menu.condition.ConditionEval;
import cn.yvmou.ylib.menu.condition.ConditionFactory;
import cn.yvmou.ylib.menu.condition.MenuCondition;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import cn.yvmou.ylib.menu.spi.MenuEconomyProvider;
import cn.yvmou.ylib.menu.spi.MenuItemProvider;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import org.bukkit.GameMode;
import org.bukkit.Material;
import org.bukkit.World;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * Menu v2 M2 条件引擎全量单测：布尔组合、简写取反、数值/字符串/正则比较、
 * 全部内置条件（level/exp/world/gamemode/item/meta/arg/bedrock/money/chance）与自定义 ConditionFactory。
 */
final class ConditionEngineTest {

    @BeforeAll
    static void installServer() {
        TestServer.install();
    }

    @AfterEach
    void tearDown() {
        Menus.shutdownAll();
        MenuConditions.clearAll();
        MenuSpiRegistry.clearAll();
        BedrockClients.clearDetectors();
    }

    // ---------- 1. 布尔组合 all / any / not / 隐式 AND / 简写 !perm ----------

    @Test
    @DisplayName("布尔组合：all / any / not / 列表默认 AND / 隐式多键 AND / negate 取反")
    void booleanCombinatorsAndShorthandNegation() throws Exception {
        Plugin plugin = mock(Plugin.class);
        Player player = mockPlayer("Alice");
        when(player.hasPermission("shop.open")).thenReturn(true);
        when(player.hasPermission("shop.vip")).thenReturn(true);
        when(player.hasPermission("shop.banned")).thenReturn(false);
        when(player.getLevel()).thenReturn(25);
        MenuContext ctx = contextOf(plugin, player, MenuSession.of("cond:bool", player, 1800L),
                Collections.singletonMap("tier", "vip"));

        // 简写字符串与 !perm 取反
        assertTrue(MenuConditions.parse(plugin, "perm:shop.open").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "!perm:shop.banned").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "!perm:shop.open").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "permission:shop.{arg.tier}").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "true").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "false").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "!true").test(ctx));

        // YAML 嵌套 all / any / not
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "cond:\n"
                        + "  all:\n"
                        + "    - 'perm:shop.open'\n"
                        + "    - any:\n"
                        + "        - 'perm:shop.admin'\n"
                        + "        - 'level:>=20'\n"
                        + "    - not:\n"
                        + "        perm: 'shop.banned'\n"
        );
        MenuCondition nested = MenuConditions.parse(plugin, yaml.get("cond"));
        assertTrue(nested.test(ctx));

        // 将等级降到 5 后 any 分支失败
        when(player.getLevel()).thenReturn(5);
        assertFalse(nested.test(ctx));

        // 列表默认 AND
        YamlConfiguration listYaml = new YamlConfiguration();
        listYaml.loadFromString(
                "cond:\n"
                        + "  - 'perm:shop.open'\n"
                        + "  - '!perm:shop.banned'\n"
        );
        assertTrue(MenuConditions.parse(plugin, listYaml.get("cond")).test(ctx));

        // 多键 Map 隐式 AND + negate
        Map<String, Object> multi = new LinkedHashMap<String, Object>();
        multi.put("perm", "shop.open");
        multi.put("level", ">=1");
        assertTrue(MenuConditions.parse(plugin, multi).test(ctx));

        multi.put("negate", Boolean.TRUE);
        assertFalse(MenuConditions.parse(plugin, multi).test(ctx));

        // 编程式组合
        MenuCondition prog = MenuConditions.permission("shop.open")
                .and(MenuConditions.permission("shop.admin").or(MenuCondition.ALWAYS_TRUE))
                .and(MenuConditions.permission("shop.banned").negate());
        assertTrue(prog.test(ctx));
    }

    // ---------- 2. 数值 / 字符串 / 正则比较（ConditionEval + compare） ----------

    @Test
    @DisplayName("ConditionEval：数值比较（含 -0.0 == 0.0）、字符串比较、正则匹配与顶层冒号查找")
    void conditionEvalNumericStringRegexAndTopLevelColon() {
        // 数值比较
        assertTrue(ConditionEval.compare("10", "==", "10.0"));
        assertTrue(ConditionEval.compare("-0.0", "==", "0.0"));
        assertFalse(ConditionEval.compare("-0.0", "!=", "0.0"));
        assertTrue(ConditionEval.compareNumeric(-0.0D, "==", 0.0D));
        assertTrue(ConditionEval.compare("12.5", ">", "9.9"));
        assertTrue(ConditionEval.compare("10", ">=", "10"));
        assertTrue(ConditionEval.compare("-5", "<", "0"));
        assertTrue(ConditionEval.compare("3", "<=", "3.0"));
        assertTrue(ConditionEval.compare("10", "gte", "10"));
        assertTrue(ConditionEval.compare("5", "ne", "6"));

        // 字符串比较
        assertTrue(ConditionEval.compare("VipRank", "equals_ignore_case", "viprank"));
        assertTrue(ConditionEval.compare("VipRank", "==~", "viprank"));
        assertTrue(ConditionEval.compare("hello_world", "contains", "world"));
        assertTrue(ConditionEval.compare("pt:sword_1", "starts_with", "pt:"));
        assertTrue(ConditionEval.compare("menu.yml", "ends_with", ".yml"));

        // 正则比较（合法与非法正则均安全）
        assertTrue(ConditionEval.compare("tier_03", "regex", "^tier_\\d{2}$"));
        assertTrue(ConditionEval.compare("tier_03", "=~", "^tier_\\d{2}$"));
        assertFalse(ConditionEval.compare("tier_x", "regex", "^tier_\\d{2}$"));
        assertFalse(ConditionEval.compare("abc", "regex", "[invalid(regex"));

        // 表达式拆解与顶层冒号
        ConditionEval.ParsedExpression expr = ConditionEval.parseExpression("{arg.name} contains 'vip'");
        assertNotNull(expr);
        assertEquals("{arg.name}", expr.left());
        assertEquals("contains", expr.operator());
        assertEquals("vip", expr.right());
        assertNull(ConditionEval.parseExpression("no_operator_here"));

        assertEquals(5, ConditionEval.findTopLevelColon("coins:>=100"));
        assertEquals(-1, ConditionEval.findTopLevelColon("{meta.a:b}"));
        assertEquals(-1, ConditionEval.findTopLevelColon("%papi_a:b%"));
        assertEquals(4, ConditionEval.findTopLevelColon("gems:{arg.cost:default}"));

        // 概率解析
        assertEquals(0.25D, ConditionEval.parseProbability(Double.valueOf(0.25D)), 1e-9);
        assertEquals(0.25D, ConditionEval.parseProbability("25%"), 1e-9);
        assertEquals(0.50D, ConditionEval.parseProbability(Integer.valueOf(50)), 1e-9);
        assertEquals(1.0D, ConditionEval.parseProbability("200%"), 1e-9);
        assertEquals(0.0D, ConditionEval.parseProbability("-5"), 1e-9);
        assertEquals(0.0D, ConditionEval.parseProbability("invalid"), 1e-9);
    }

    @Test
    @DisplayName("compare / placeholder 条件：Map 结构、字符串简写与外部 PAPI 占位符协同")
    void compareAndPlaceholderCondition() throws Exception {
        Plugin plugin = mock(Plugin.class);
        Menus.placeholderResolver(plugin, (p, text, ctx) -> text
                .replace("%rank%", "Gold")
                .replace("%kills%", "42"));

        Player player = mockPlayer("Bob");
        MenuContext ctx = contextOf(plugin, player, MenuSession.of("cond:cmp", player, 1800L),
                Collections.singletonMap("target", "gold"));

        // 字符串比较表达式
        assertTrue(MenuConditions.parse(plugin, "%kills% >= 40").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "%kills% < 10").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "%rank% equals_ignore_case {arg.target}").test(ctx));

        // Map 显式 left / op / right
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "c1:\n"
                        + "  type: compare\n"
                        + "  left: '%rank%'\n"
                        + "  op: regex\n"
                        + "  right: '^[A-Z][a-z]+$'\n"
                        + "c2:\n"
                        + "  left: '%kills%'\n"
                        + "  operator: '=='\n"
                        + "  right: '42'\n"
        );
        assertTrue(MenuConditions.parse(plugin, yaml.get("c1")).test(ctx));
        assertTrue(MenuConditions.parse(plugin, yaml.get("c2")).test(ctx));
    }

    // ---------- 3. 内置玩家状态条件（level/exp/world/gamemode/bedrock/chance） ----------

    @Test
    @DisplayName("内置条件：level / exp / world / gamemode / bedrock / chance")
    void builtinPlayerConditions() throws Exception {
        Plugin plugin = mock(Plugin.class);
        Player player = mockPlayer("Charlie");
        World world = mock(World.class);
        when(world.getName()).thenReturn("world_nether");
        when(player.getLevel()).thenReturn(15);
        when(player.getTotalExperience()).thenReturn(500);
        when(player.getWorld()).thenReturn(world);
        when(player.getGameMode()).thenReturn(GameMode.SURVIVAL);

        MenuContext ctx = contextOf(plugin, player, MenuSession.of("cond:player", player, 1800L),
                Collections.singletonMap("reqLv", "15"));

        // level 与 exp（阈值、min/max 区间、占位符）
        assertTrue(MenuConditions.parse(plugin, "level:>=15").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "level:{arg.reqLv}").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "level:>15").test(ctx));
        Map<String, Object> levelRange = new LinkedHashMap<String, Object>();
        levelRange.put("level", null);
        levelRange.put("type", "level");
        levelRange.put("min", Integer.valueOf(10));
        levelRange.put("max", Integer.valueOf(20));
        assertTrue(MenuConditions.parse(plugin, levelRange).test(ctx));
        assertTrue(MenuConditions.parse(plugin, "exp:>=500").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "exp:>500").test(ctx));

        // world（单值、逗号多值、列表、忽略大小写）
        assertTrue(MenuConditions.parse(plugin, "world:WORLD_NETHER").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "world:world, world_nether").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "world:world_the_end").test(ctx));
        Map<String, Object> worldList = new LinkedHashMap<String, Object>();
        worldList.put("world", Arrays.asList("spawn", "world_nether"));
        assertTrue(MenuConditions.parse(plugin, worldList).test(ctx));

        // gamemode（枚举名与数字/字母简写）
        assertTrue(MenuConditions.parse(plugin, "gamemode:SURVIVAL").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "gm:0").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "gm:S").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "gamemode:CREATIVE").test(ctx));

        // bedrock（默认 Java -> false，注入基岩判定器后 -> true）
        assertFalse(MenuConditions.parse(plugin, "bedrock").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "!bedrock").test(ctx));
        BedrockClients.registerDetector("test-be", p -> "Charlie".equals(p.getName()));
        assertTrue(MenuConditions.parse(plugin, "bedrock").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "!bedrock").test(ctx));
        Map<String, Object> bedrockFalse = Collections.<String, Object>singletonMap("bedrock", Boolean.FALSE);
        assertFalse(MenuConditions.parse(plugin, bedrockFalse).test(ctx));

        // chance（0% 恒假、100% 恒真、占位符动态概率）
        assertFalse(MenuConditions.parse(plugin, "chance:0").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "chance:0%").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "chance:1").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "chance:100%").test(ctx));
        MenuContext zeroRateCtx = contextOf(plugin, player, MenuSession.of("cond:ch", player, 1800L),
                Collections.singletonMap("rate", "0%"));
        assertFalse(MenuConditions.parse(plugin, "chance:{arg.rate}").test(zeroRateCtx));
    }

    // ---------- 4. item / has_item、meta、arg 与 money 条件 ----------

    @Test
    @DisplayName("内置条件：item / has_item（跨槽累加与 ce: 自定义物品匹配）、meta 与 arg")
    void itemMetaAndArgConditions() throws Exception {
        Plugin plugin = mock(Plugin.class);
        Menus.itemProvider(plugin, "ce", new MenuItemProvider() {
            @Override
            public ItemStack resolve(String id, MenuContext ctx) {
                return "pt:token".equals(id) ? new ItemStack(Material.SUNFLOWER) : null;
            }

            @Override
            public boolean matches(ItemStack stack, String id, MenuContext ctx) {
                return "pt:token".equals(id) && stack != null && stack.getType() == Material.SUNFLOWER;
            }
        });

        Player player = mockPlayer("Dave");
        PlayerInventory inv = mock(PlayerInventory.class);
        when(player.getInventory()).thenReturn(inv);
        when(inv.getStorageContents()).thenReturn(new ItemStack[]{
                new ItemStack(Material.DIAMOND, 3),
                null,
                new ItemStack(Material.DIAMOND, 4),
                new ItemStack(Material.SUNFLOWER, 2)
        });

        MenuSession session = MenuSession.of("cond:item", player, 1800L);
        session.put("unlocked", Boolean.TRUE);
        session.put("stage", Integer.valueOf(3));
        session.put("emptyFlag", "0");

        Map<String, String> args = new LinkedHashMap<String, String>();
        args.put("tab", "vip");
        args.put("need", "2");
        MenuContext ctx = contextOf(plugin, player, session, args);

        // item / has_item 跨槽位累加与自定义前缀
        assertTrue(MenuConditions.parse(plugin, "item:DIAMOND 7").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "item:DIAMOND 8").test(ctx));
        Map<String, Object> customItemCond = new LinkedHashMap<String, Object>();
        customItemCond.put("has_item", "ce:pt:token");
        customItemCond.put("amount", "{arg.need}");
        assertTrue(MenuConditions.parse(plugin, customItemCond).test(ctx));

        // meta 真值与比较
        assertTrue(MenuConditions.parse(plugin, "meta:unlocked").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "meta:emptyFlag").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "meta:missing").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "meta:stage >= 3").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "meta:stage > 3").test(ctx));

        // arg 真值与比较
        assertTrue(MenuConditions.parse(plugin, "arg:tab").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "arg:tab == vip").test(ctx));
        Map<String, Object> argMap = new LinkedHashMap<String, Object>();
        argMap.put("type", "arg");
        argMap.put("key", "tab");
        argMap.put("equals", "vip");
        assertTrue(MenuConditions.parse(plugin, argMap).test(ctx));
        assertFalse(MenuConditions.parse(plugin, "arg:tab == normal").test(ctx));
    }

    @Test
    @DisplayName("money / economy 条件：默认币种、多币种简写、占位符内冒号安全与缺失 SPI 回退 false")
    void moneyConditionCurrenciesAndMissingSpi() {
        Plugin plugin = mock(Plugin.class);
        Player player = mockPlayer("Eve");
        Map<String, String> args = new LinkedHashMap<String, String>();
        args.put("price:vip", "50");
        MenuContext ctx = contextOf(plugin, player, MenuSession.of("cond:eco", player, 1800L), args);

        // 未注册经济 SPI 时安全返回 false
        assertFalse(MenuConditions.parse(plugin, "money:>=100").test(ctx));

        // 注册多币种经济 SPI
        Menus.economyProvider(plugin, new MenuEconomyProvider() {
            @Override
            public double balance(Player p, String currency) {
                if ("gems".equals(currency)) {
                    return 60.0D;
                }
                return currency == null ? 200.0D : 0.0D;
            }

            @Override
            public boolean withdraw(Player p, String currency, double amount) {
                return true;
            }

            @Override
            public boolean deposit(Player p, String currency, double amount) {
                return true;
            }
        });

        assertTrue(MenuConditions.parse(plugin, "money:>=200").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "money:>200").test(ctx));
        assertTrue(MenuConditions.parse(plugin, "money:gems:>=60").test(ctx));
        assertFalse(MenuConditions.parse(plugin, "money:gems:>=61").test(ctx));

        // 占位符内部含冒号时，不能被误拆为币种
        assertTrue(MenuConditions.parse(plugin, "money:{arg.price:vip}").test(ctx));
        Map<String, Object> explicitCurrency = new LinkedHashMap<String, Object>();
        explicitCurrency.put("money", "{arg.price:vip}");
        explicitCurrency.put("currency", "gems");
        assertTrue(MenuConditions.parse(plugin, explicitCurrency).test(ctx));
    }

    // ---------- 5. 自定义 ConditionFactory（含简写带附加参数与插件隔离） ----------

    @Test
    @DisplayName("自定义 ConditionFactory：支持显式 type、字符串简写、带额外参数 Map 简写与插件隔离")
    void customConditionFactoryWithShorthandParameters() throws Exception {
        Plugin pluginA = mock(Plugin.class);
        Plugin pluginB = mock(Plugin.class);

        ConditionFactory questFactory = new ConditionFactory() {
            @Override
            public MenuCondition parse(Plugin plugin, final Map<String, Object> raw) {
                final String questId = String.valueOf(raw.get("quest_done"));
                final int requiredStage = raw.containsKey("stage")
                        ? Integer.parseInt(String.valueOf(raw.get("stage"))) : 1;
                return new MenuCondition() {
                    @Override
                    public boolean test(MenuContext ctx) {
                        Object actual = ctx.session().get("quest:" + questId);
                        return actual instanceof Number && ((Number) actual).intValue() >= requiredStage;
                    }
                };
            }
        };

        Menus.registerCondition(pluginA, "quest_done", questFactory);
        Menus.registerCondition(null, "global_flag", (p, raw) -> {
            final String key = String.valueOf(raw.get("global_flag"));
            return ctx -> Boolean.TRUE.equals(ctx.session().get(key));
        });

        Player player = mockPlayer("Frank");
        MenuSession session = MenuSession.of("cond:custom", player, 1800L);
        session.put("quest:main_01", Integer.valueOf(3));
        session.put("ready", Boolean.TRUE);
        MenuContext ctxA = contextOf(pluginA, player, session, Collections.<String, String>emptyMap());
        MenuContext ctxB = contextOf(pluginB, player, session, Collections.<String, String>emptyMap());

        // 1) 带附加参数的自定义 Map 简写：{ quest_done: main_01, stage: 3 }
        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(
                "pass:\n"
                        + "  quest_done: main_01\n"
                        + "  stage: 3\n"
                        + "fail:\n"
                        + "  quest_done: main_01\n"
                        + "  stage: 4\n"
        );
        assertTrue(MenuConditions.parse(pluginA, yaml.get("pass")).test(ctxA));
        assertFalse(MenuConditions.parse(pluginA, yaml.get("fail")).test(ctxA));

        // 2) 字符串简写与取反
        assertTrue(MenuConditions.parse(pluginA, "quest_done:main_01").test(ctxA));
        assertFalse(MenuConditions.parse(pluginA, "!quest_done:main_01").test(ctxA));

        // 3) 显式 type
        Map<String, Object> explicit = new LinkedHashMap<String, Object>();
        explicit.put("type", "quest_done");
        explicit.put("quest_done", "main_01");
        explicit.put("stage", Integer.valueOf(2));
        assertTrue(MenuConditions.parse(pluginA, explicit).test(ctxA));

        // 4) 插件隔离：pluginB 看不到 pluginA 注册的 quest_done，但能回退到全局 global_flag
        assertFalse(MenuConditions.parse(pluginB, "quest_done:main_01").test(ctxB));
        assertTrue(MenuConditions.parse(pluginB, "global_flag:ready").test(ctxB));

        // 5) clear(pluginA) 仅清理 pluginA
        MenuConditions.clear(pluginA);
        assertNull(MenuConditions.factory(pluginA, "quest_done"));
        assertNotNull(MenuConditions.factory(pluginB, "global_flag"));
    }

    // ---------- 辅助 ----------

    private static Player mockPlayer(String name) {
        Player p = mock(Player.class);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.getName()).thenReturn(name);
        return p;
    }

    private static MenuContext contextOf(final Plugin plugin, final Player viewer,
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
            public Plugin plugin() {
                return plugin;
            }
        };
    }
}
