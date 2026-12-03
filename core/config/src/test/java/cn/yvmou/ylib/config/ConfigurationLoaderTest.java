package cn.yvmou.ylib.config;

import cn.yvmou.ylib.logger.Logger;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

/**
 * 字段类型绑定的「集合」一档：文件里所有集合都只能写成 YAML 列表，装不装得进字段由目标类型决定。
 * 数组曾经是漏网的一档——声明成 {@code String[]} 时加载器把 ArrayList 直接塞进字段，抛的是
 * 「Can not set [Ljava.lang.String; field … to java.util.ArrayList」，而且只在启动读配置那一刻出现
 * （第一次启动只写默认文件、不赋值，所以看不出来）。这里把「列表 ↔ 数组」两个方向都钉住：
 * 读进来要变成数组，写出去要是列表而不是 {@code [Ljava.lang.String;@…}。
 */
class ConfigurationLoaderTest {

    /** 测试用配置：数组与 List 各一份，默认值用来验证写出去的是什么形状。 */
    @AutoConfiguration(configFile = "array.yml", version = "1.0.0")
    static class ArrayConfig {

        @ConfigValue("rows")
        private String[] rows = {"default-a", "default-b"};

        @ConfigValue("numbers")
        private int[] numbers = {1, 2};

        @ConfigValue("names")
        private List<String> names = Arrays.asList("x");
    }

    /** 用来验证 description 里的 {@code \n} 会真的写成多行注释。 */
    @AutoConfiguration(configFile = "multi-line-comment.yml", version = "1.0.0")
    static class CommentedConfig {

        @ConfigValue(value = "plain", description = "单行说明")
        private String plain = "p";

        @ConfigValue(value = "multi", description = "第一行\n第二行\n第三行")
        private String multi = "m";
    }

    @Test
    @DisplayName("description 里的 \\n 写成多行注释，每行都有 # 前缀")
    void descriptionNewlinesBecomeSeparateCommentLines(@TempDir Path dataFolder) throws Exception {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        CommentedConfig instance = new CommentedConfig();
        new ConfigurationLoader(plugin, mock(Logger.class))
                .generateDefault(instance, new ConfigurationParser().parse(CommentedConfig.class));

        List<String> lines = Files.readAllLines(
                new File(dataFolder.toFile(), "multi-line-comment.yml").toPath());

        // Bukkit 的 setComments 只给第一个元素加前缀，所以这里必须逐行核对——
        // 整段塞进去的话只有第一行是注释，其余会变成裸文本。
        assertEquals(List.of("# 第一行", "# 第二行", "# 第三行"), beforeKey(lines, "multi"));
        assertEquals(List.of("# 单行说明"), beforeKey(lines, "plain"));
    }

    /** 取某个键上方紧邻的连续注释行。 */
    private static List<String> beforeKey(List<String> lines, String key) {
        int index = -1;
        for (int i = 0; i < lines.size(); i++) {
            if (lines.get(i).startsWith(key + ":")) {
                index = i;
                break;
            }
        }
        if (index < 0) {
            throw new AssertionError("生成的文件里找不到键: " + key + " → " + lines);
        }
        List<String> comments = new ArrayList<>();
        for (int i = index - 1; i >= 0 && lines.get(i).startsWith("#"); i--) {
            comments.add(0, lines.get(i));
        }
        return comments;
    }

    @Test
    @DisplayName("YAML 列表能装进 String[] 与 int[]（按组件类型转换），List 字段照旧")
    void listLoadsIntoArrays(@TempDir Path dataFolder) throws Exception {
        FileConfiguration file = new YamlConfiguration();
        file.set("rows", Arrays.asList("#########", "####`quests`####"));
        file.set("numbers", Arrays.asList(3, 4, 5));
        file.set("names", Arrays.asList("a", "b"));
        file.save(configFile(dataFolder));

        ArrayConfig config = load(dataFolder);

        assertArrayEquals(new String[]{"#########", "####`quests`####"}, config.rows);
        assertArrayEquals(new int[]{3, 4, 5}, config.numbers);
        assertEquals(Arrays.asList("a", "b"), config.names);
    }

    @Test
    @DisplayName("生成默认文件时数组写成 YAML 列表，而不是数组的 toString")
    void defaultsAreWrittenAsList(@TempDir Path dataFolder) {
        loader(dataFolder).generateDefault(new ArrayConfig(), metadata());

        FileConfiguration written = YamlConfiguration.loadConfiguration(configFile(dataFolder));
        assertEquals(Arrays.asList("default-a", "default-b"), written.get("rows"));
        assertEquals(Arrays.asList(1, 2), written.get("numbers"));
    }

    @Test
    @DisplayName("save() 同样把数组写成列表（配置版本变化重建文件时走这条路）")
    void saveWritesArraysAsList(@TempDir Path dataFolder) throws Exception {
        ArrayConfig config = new ArrayConfig();
        config.rows = new String[]{"changed"};
        loader(dataFolder).save(config, metadata());

        FileConfiguration written = YamlConfiguration.loadConfiguration(configFile(dataFolder));
        assertEquals(Arrays.asList("changed"), written.get("rows"));
    }

    // ---------------------------------------------------------------- List<POJO> / POJO 绑定

    static class RulePojo {
        @ConfigValue("match")
        String match = "#default";

        @ConfigValue("slots")
        int slots = 1;

        @ConfigValue("meta.priority")
        int priority = 10;

        RulePojo() {
        }

        RulePojo(String match, int slots, int priority) {
            this.match = match;
            this.slots = slots;
            this.priority = priority;
        }
    }

    static class ModifierPojo {
        @ConfigValue("attribute")
        String attribute = "";

        @ConfigValue("amount")
        double amount = 0.0;

        ModifierPojo() {
        }

        ModifierPojo(String attribute, double amount) {
            this.attribute = attribute;
            this.amount = amount;
        }
    }

    static class GemPojo {
        @ConfigValue("name")
        String name = "";

        @ConfigValue("modifiers")
        List<ModifierPojo> modifiers = new ArrayList<>();
    }

    static class DrillPojo {
        @ConfigValue("item")
        String item = "ECHO_SHARD";

        @ConfigValue("cost")
        double cost = 500.0;
    }

    @AutoConfiguration(configFile = "pojo-list.yml", version = "1.0.0")
    static class PojoListConfig {
        @ConfigValue("slot-rules")
        List<RulePojo> slotRules = new ArrayList<>(Arrays.asList(
                new RulePojo("#tier_1", 1, 5),
                new RulePojo("#tier_2", 2, 10)
        ));

        @ConfigValue("rule-array")
        RulePojo[] ruleArray = new RulePojo[]{new RulePojo("#arr", 3, 20)};

        @ConfigValue("drill")
        DrillPojo drill = new DrillPojo();

        @ConfigValue("gems")
        Map<String, GemPojo> gems = new LinkedHashMap<>();

        @ConfigValue("grouped-rules")
        Map<String, List<RulePojo>> groupedRules = new LinkedHashMap<>();
    }

    @Test
    @DisplayName("List<POJO>、POJO[]、顶层 POJO 及其默认生成与回读往返一致")
    void pojoListAndArrayRoundTrip(@TempDir Path dataFolder) throws Exception {
        ConfigurationLoader ldr = loader(dataFolder);
        ConfigurationMetadata meta = new ConfigurationParser().parse(PojoListConfig.class);

        PojoListConfig defaults = new PojoListConfig();
        GemPojo ruby = new GemPojo();
        ruby.name = "炽炎宝石";
        ruby.modifiers = Arrays.asList(new ModifierPojo("rpg:damage", 4.5), new ModifierPojo("rpg:crit", 0.05));
        defaults.gems.put("ruby_1", ruby);
        defaults.groupedRules.put("weapons", Arrays.asList(new RulePojo("#sword", 2, 1)));

        ldr.generateDefault(defaults, meta);
        ldr.save(defaults, meta);

        PojoListConfig loaded = new PojoListConfig();
        loaded.slotRules = new ArrayList<>();
        loaded.ruleArray = new RulePojo[0];
        loaded.gems = new LinkedHashMap<>();
        loaded.groupedRules = new LinkedHashMap<>();

        ldr.load(loaded, meta);

        assertEquals(2, loaded.slotRules.size());
        assertEquals("#tier_1", loaded.slotRules.get(0).match);
        assertEquals(1, loaded.slotRules.get(0).slots);
        assertEquals(5, loaded.slotRules.get(0).priority);
        assertEquals("#tier_2", loaded.slotRules.get(1).match);
        assertEquals(2, loaded.slotRules.get(1).slots);

        assertEquals(1, loaded.ruleArray.length);
        assertEquals("#arr", loaded.ruleArray[0].match);
        assertEquals(3, loaded.ruleArray[0].slots);

        assertNotNull(loaded.drill);
        assertEquals("ECHO_SHARD", loaded.drill.item);
        assertEquals(500.0, loaded.drill.cost);

        GemPojo loadedRuby = loaded.gems.get("ruby_1");
        assertNotNull(loadedRuby);
        assertEquals("炽炎宝石", loadedRuby.name);
        assertEquals(2, loadedRuby.modifiers.size());
        assertEquals("rpg:damage", loadedRuby.modifiers.get(0).attribute);
        assertEquals(4.5, loadedRuby.modifiers.get(0).amount);
        assertEquals("rpg:crit", loadedRuby.modifiers.get(1).attribute);
        assertEquals(0.05, loadedRuby.modifiers.get(1).amount);

        List<RulePojo> weaponRules = loaded.groupedRules.get("weapons");
        assertNotNull(weaponRules);
        assertEquals(1, weaponRules.size());
        assertEquals("#sword", weaponRules.get(0).match);
        assertEquals(2, weaponRules.get(0).slots);
    }

    @Test
    @DisplayName("List<POJO> 省略可选字段时保留 POJO 默认值，且跳过非法非映射条目")
    void pojoListPreservesDefaultsAndSkipsMalformedEntries(@TempDir Path dataFolder) throws Exception {
        String yaml = ""
                + "slot-rules:\n"
                + "  - match: '#custom'\n"
                + "  - 'not-a-map'\n"
                + "  - match: '#full'\n"
                + "    slots: 4\n"
                + "    meta:\n"
                + "      priority: 99\n";
        Files.write(new File(dataFolder.toFile(), "pojo-list.yml").toPath(), yaml.getBytes(StandardCharsets.UTF_8));

        PojoListConfig loaded = new PojoListConfig();
        ConfigurationMetadata meta = new ConfigurationParser().parse(PojoListConfig.class);
        loader(dataFolder).load(loaded, meta);

        assertEquals(2, loaded.slotRules.size());
        assertEquals("#custom", loaded.slotRules.get(0).match);
        assertEquals(1, loaded.slotRules.get(0).slots);       // 省略时保留 POJO 默认值
        assertEquals(10, loaded.slotRules.get(0).priority);   // 省略点分字段时保留默认值
        assertEquals("#full", loaded.slotRules.get(1).match);
        assertEquals(4, loaded.slotRules.get(1).slots);
        assertEquals(99, loaded.slotRules.get(1).priority);
    }

    // ---------------------------------------------------------------- 辅助

    /** 加载器只用到 {@code getDataFolder()}，其余靠 mock 兜住。 */
    private static ConfigurationLoader loader(Path dataFolder) {
        Plugin plugin = mock(Plugin.class);
        when(plugin.getDataFolder()).thenReturn(dataFolder.toFile());
        return new ConfigurationLoader(plugin, mock(Logger.class));
    }

    private static ArrayConfig load(Path dataFolder) throws Exception {
        ArrayConfig config = new ArrayConfig();
        loader(dataFolder).load(config, metadata());
        return config;
    }

    private static ConfigurationMetadata metadata() {
        try {
            return new ConfigurationParser().parse(ArrayConfig.class);
        } catch (ConfigurationException e) {
            throw new AssertionError("解析测试用配置失败: " + e.getMessage(), e);
        }
    }

    private static File configFile(Path dataFolder) {
        return new File(dataFolder.toFile(), "array.yml");
    }
}
