package cn.yvmou.ylib.dialog;

import org.bukkit.configuration.file.YamlConfiguration;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DialogYamlConfigTest {

    @Test
    void parsesDefaultsMenusAndCustomDialogsWithAllControlsAndExtraAttributes() throws Exception {
        String raw = ""
                + "defaults:\n"
                + "  callback-timeout-seconds: 180\n"
                + "  body-width: 360\n"
                + "  button-width: 150\n"
                + "  can-close-with-escape: true\n"
                + "  pause: false\n"
                + "  after-action: none\n"
                + "menus:\n"
                + "  main_menu:\n"
                + "    title: \"<bold>主菜单</bold>\"\n"
                + "    external-title: \"主菜单外标题\"\n"
                + "    columns: 3\n"
                + "    page-size: 12\n"
                + "    body:\n"
                + "      - type: text\n"
                + "        text: \"欢迎 {player}\"\n"
                + "      - type: item\n"
                + "        material: NAME_TAG\n"
                + "        amount: 2\n"
                + "        name: \"<gold>徽章\"\n"
                + "        lore:\n"
                + "          - \"第一行\"\n"
                + "        custom-model-data: 1001\n"
                + "        description: \"右侧说明\"\n"
                + "        description-width: 260\n"
                + "        show-decorations: false\n"
                + "        show-tooltip: true\n"
                + "        width: 20\n"
                + "        height: 20\n"
                + "    buttons:\n"
                + "      - label: \"商店\"\n"
                + "        tooltip: \"打开商店\"\n"
                + "        permission: \"demo.shop\"\n"
                + "        require-module: \"shop\"\n"
                + "        min-level: 5\n"
                + "        sound: \"UI_BUTTON_CLICK\"\n"
                + "        action: \"open_dialog:shop\"\n"
                + "    item-format:\n"
                + "      label: \"{name}\"\n"
                + "    nav:\n"
                + "      prev-label: \"上一页\"\n"
                + "    labels:\n"
                + "      buy: \"购买\"\n"
                + "    exit-button:\n"
                + "      label: \"关闭\"\n"
                + "      width: 120\n"
                + "      action: \"close\"\n"
                + "custom-dialogs:\n"
                + "  survey:\n"
                + "    type: multi_action\n"
                + "    permission: \"demo.survey\"\n"
                + "    require-module: \"survey\"\n"
                + "    title: \"调查问卷\"\n"
                + "    inputs:\n"
                + "      - type: text\n"
                + "        key: \"nick-name\"\n"
                + "        label: \"昵称\"\n"
                + "        initial: \"{player}\"\n"
                + "        max-length: 32\n"
                + "        multiline-max-lines: 3\n"
                + "        multiline-height: 60\n"
                + "      - type: boolean\n"
                + "        key: agree\n"
                + "        label: \"同意\"\n"
                + "        initial: true\n"
                + "        on-true: \"YES\"\n"
                + "        on-false: \"NO\"\n"
                + "      - type: number_range\n"
                + "        key: count\n"
                + "        label: \"数量\"\n"
                + "        min: 1\n"
                + "        max: 10\n"
                + "        initial: 5\n"
                + "        step: 1\n"
                + "        label-format: \"%s: %s\"\n"
                + "      - type: single_option\n"
                + "        key: theme\n"
                + "        label: \"主题\"\n"
                + "        options:\n"
                + "          - id: gold\n"
                + "            display: \"金色\"\n"
                + "            initial: true\n"
                + "          - id: aqua\n"
                + "            display: \"天蓝\"\n"
                + "            initial: true\n"
                + "      - type: single_option\n"
                + "        key: empty_opts\n"
                + "        label: \"空选项将被跳过\"\n"
                + "        options: []\n"
                + "    buttons:\n"
                + "      - label: \"提交\"\n"
                + "        actions:\n"
                + "          - \"command:say {input:nick_name}\"\n"
                + "          - \"close\"\n";

        YamlConfiguration yaml = new YamlConfiguration();
        yaml.loadFromString(raw);
        DialogYamlConfig cfg = DialogYamlConfig.parse(yaml, null);

        assertEquals(180, cfg.defaults().callbackTimeoutSeconds);
        assertEquals(360, cfg.defaults().bodyWidth);
        assertEquals(150, cfg.defaults().buttonWidth);
        assertEquals(DialogAfterAction.NONE, cfg.defaults().afterAction);

        DialogYamlConfig.MenuSpec main = cfg.menu("main_menu");
        assertNotNull(main);
        assertEquals(3, main.columns);
        assertEquals(12, main.pageSize);
        assertEquals(2, main.bodies.size());
        assertEquals(DialogBody.Type.TEXT, main.bodies.get(0).type);
        assertEquals(DialogBody.Type.ITEM, main.bodies.get(1).type);
        assertEquals("NAME_TAG", main.bodies.get(1).material);
        assertEquals(Integer.valueOf(1001), main.bodies.get(1).customModelData);
        assertEquals(1, main.buttons.size());
        assertEquals("shop", main.buttons.get(0).attributes.get("require-module"));
        assertEquals(Integer.valueOf(5), main.buttons.get(0).attributes.get("min-level"));

        DialogYamlConfig.CustomDialogSpec survey = cfg.custom("survey");
        assertNotNull(survey);
        assertEquals(DialogKind.MULTI_ACTION, survey.kind);
        assertEquals("demo.survey", survey.permission);
        assertEquals("survey", survey.attributes.get("require-module"));
        // 空 single_option 被过滤，剩 4 个输入控件
        assertEquals(4, survey.inputs.size());
        assertEquals("nick_name", survey.inputs.get(0).key);
        assertEquals(DialogInput.Type.BOOLEAN, survey.inputs.get(1).type);
        assertEquals("YES", survey.inputs.get(1).onTrue);
        assertEquals(DialogInput.Type.NUMBER_RANGE, survey.inputs.get(2).type);
        assertEquals(DialogInput.Type.SINGLE_OPTION, survey.inputs.get(3).type);
        // 重复 initial: true 被安全规整为仅首个为 true
        assertTrue(survey.inputs.get(3).options.get(0).initial);
        assertFalse(survey.inputs.get(3).options.get(1).initial);
    }

    @Test
    void fallsBackDefaultsAndMissingMenusWithoutResurrectingDeletedCustomDialogs() throws Exception {
        YamlConfiguration bundled = new YamlConfiguration();
        bundled.loadFromString(""
                + "defaults:\n"
                + "  callback-timeout-seconds: 240\n"
                + "  body-width: 380\n"
                + "  button-width: 160\n"
                + "menus:\n"
                + "  main_menu:\n"
                + "    title: \"默认主菜单\"\n"
                + "  shop:\n"
                + "    title: \"默认商店\"\n"
                + "    labels:\n"
                + "      buy: \"默认购买\"\n"
                + "custom-dialogs:\n"
                + "  color_guide:\n"
                + "    type: notice\n"
                + "    title: \"配色指南\"\n"
                + "  welcome:\n"
                + "    type: confirmation\n"
                + "    title: \"欢迎弹窗\"\n");

        YamlConfiguration user = new YamlConfiguration();
        user.loadFromString(""
                + "defaults:\n"
                + "  callback-timeout-seconds: 120\n"
                + "menus:\n"
                + "  main_menu:\n"
                + "    title: \"用户主菜单\"\n"
                + "custom-dialogs:\n"
                + "  welcome:\n"
                + "    type: notice\n"
                + "    title: \"仅保留欢迎弹窗\"\n");

        DialogYamlConfig parsed = DialogYamlConfig.parse(user, bundled);

        // defaults：用户覆盖项生效，缺失项安全回退 bundled
        assertEquals(120, parsed.defaults().callbackTimeoutSeconds);
        assertEquals(380, parsed.defaults().bodyWidth);
        assertEquals(160, parsed.defaults().buttonWidth);

        // menus：用户覆盖 main_menu，缺失的 shop 从 bundled 回退
        assertNotNull(parsed.menu("main_menu"));
        assertEquals("用户主菜单", parsed.menu("main_menu").title);
        assertNotNull(parsed.menu("shop"));
        assertEquals("默认商店", parsed.menu("shop").title);
        assertEquals("默认购买", parsed.menu("shop").labels.get("buy"));

        // custom-dialogs：用户删除的 color_guide 绝不被 bundled 复活
        assertNull(parsed.custom("color_guide"));
        assertNotNull(parsed.custom("welcome"));
        assertEquals(1, parsed.customIds().size());
        assertTrue(parsed.customIds().contains("welcome"));
    }

    @Test
    void backendLoaderParsesJvmVersionsAndReturnsNullOnSpigotClasspath() {
        assertEquals(8, DialogBackendLoader.parseFeatureVersion("1.8"));
        assertEquals(8, DialogBackendLoader.parseFeatureVersion("1.8.0_412"));
        assertEquals(17, DialogBackendLoader.parseFeatureVersion("17.0.10"));
        assertEquals(21, DialogBackendLoader.parseFeatureVersion("21"));
        assertEquals(21, DialogBackendLoader.parseFeatureVersion("21-ea"));
        assertEquals(25, DialogBackendLoader.parseFeatureVersion("25.0.1"));
        assertEquals(-1, DialogBackendLoader.parseFeatureVersion(""));
        assertEquals(-1, DialogBackendLoader.parseFeatureVersion(null));

        // core:dialog 测试类路径仅含 spigot-api 1.19.4，不含 io.papermc.paper.dialog.Dialog
        assertFalse(DialogBackendLoader.isPaperDialogApiPresent(DialogBackendLoader.class.getClassLoader()));
        assertNull(DialogBackendLoader.discover(null));
    }
}
