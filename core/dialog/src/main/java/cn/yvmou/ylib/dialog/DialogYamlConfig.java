package cn.yvmou.ylib.dialog;

import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.configuration.file.YamlConfiguration;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * 不可变 YAML Dialog 配置快照与解析器（严格 Java 8，仅依赖 Bukkit {@link YamlConfiguration}）。
 * <p>
 * 合并语义：
 * </p>
 * <ul>
 *     <li>{@code defaults} 与缺失的内置 {@code menus.<id>} 可安全回退至 jar 内置默认资源；</li>
 *     <li>{@code custom-dialogs} 严格仅读取用户文件自身定义，用户删除任意自定义弹窗后永不被默认资源复活。</li>
 * </ul>
 */
final class DialogYamlConfig {

    private static final Set<String> RESERVED_BUTTON_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "label", "tooltip", "width", "permission", "sound", "action", "actions"
    )));

    private static final Set<String> RESERVED_CUSTOM_DIALOG_KEYS = Collections.unmodifiableSet(new HashSet<String>(Arrays.asList(
            "type", "permission", "title", "external-title", "can-close-with-escape", "pause",
            "after-action", "callback-timeout-seconds", "columns", "button-width", "body-width",
            "body", "inputs", "buttons", "action-button", "yes-button", "no-button", "exit-button"
    )));

    static final class Defaults {
        final int callbackTimeoutSeconds;
        final int bodyWidth;
        final int buttonWidth;
        final boolean canCloseWithEscape;
        final boolean pause;
        final DialogAfterAction afterAction;

        Defaults(
                int callbackTimeoutSeconds,
                int bodyWidth,
                int buttonWidth,
                boolean canCloseWithEscape,
                boolean pause,
                @NotNull DialogAfterAction afterAction
        ) {
            this.callbackTimeoutSeconds = callbackTimeoutSeconds;
            this.bodyWidth = bodyWidth;
            this.buttonWidth = buttonWidth;
            this.canCloseWithEscape = canCloseWithEscape;
            this.pause = pause;
            this.afterAction = afterAction;
        }
    }

    static final class BodySpec {
        final DialogBody.Type type;
        final String text;
        final int width;
        final String material;
        final int amount;
        @Nullable
        final String name;
        final List<String> lore;
        @Nullable
        final Integer customModelData;
        @Nullable
        final String description;
        final int descriptionWidth;
        final boolean showDecorations;
        final boolean showTooltip;
        final int height;

        BodySpec(
                @NotNull DialogBody.Type type,
                @NotNull String text,
                int width,
                @NotNull String material,
                int amount,
                @Nullable String name,
                @NotNull List<String> lore,
                @Nullable Integer customModelData,
                @Nullable String description,
                int descriptionWidth,
                boolean showDecorations,
                boolean showTooltip,
                int height
        ) {
            this.type = type;
            this.text = text;
            this.width = width;
            this.material = material;
            this.amount = amount;
            this.name = name;
            this.lore = lore;
            this.customModelData = customModelData;
            this.description = description;
            this.descriptionWidth = descriptionWidth;
            this.showDecorations = showDecorations;
            this.showTooltip = showTooltip;
            this.height = height;
        }
    }

    static final class OptionSpec {
        final String id;
        final String display;
        final boolean initial;

        OptionSpec(@NotNull String id, @NotNull String display, boolean initial) {
            this.id = id;
            this.display = display;
            this.initial = initial;
        }
    }

    static final class InputSpec {
        final DialogInput.Type type;
        final String key;
        final String label;
        final int width;
        final boolean labelVisible;
        @Nullable
        final String initialText;
        final int maxLength;
        @Nullable
        final Integer multilineMaxLines;
        @Nullable
        final Integer multilineHeight;
        final boolean initialBool;
        final String onTrue;
        final String onFalse;
        final float min;
        final float max;
        @Nullable
        final Float initialFloat;
        @Nullable
        final Float step;
        @Nullable
        final String labelFormat;
        final List<OptionSpec> options;

        InputSpec(
                @NotNull DialogInput.Type type,
                @NotNull String key,
                @NotNull String label,
                int width,
                boolean labelVisible,
                @Nullable String initialText,
                int maxLength,
                @Nullable Integer multilineMaxLines,
                @Nullable Integer multilineHeight,
                boolean initialBool,
                @NotNull String onTrue,
                @NotNull String onFalse,
                float min,
                float max,
                @Nullable Float initialFloat,
                @Nullable Float step,
                @Nullable String labelFormat,
                @NotNull List<OptionSpec> options
        ) {
            this.type = type;
            this.key = key;
            this.label = label;
            this.width = width;
            this.labelVisible = labelVisible;
            this.initialText = initialText;
            this.maxLength = maxLength;
            this.multilineMaxLines = multilineMaxLines;
            this.multilineHeight = multilineHeight;
            this.initialBool = initialBool;
            this.onTrue = onTrue;
            this.onFalse = onFalse;
            this.min = min;
            this.max = max;
            this.initialFloat = initialFloat;
            this.step = step;
            this.labelFormat = labelFormat;
            this.options = options;
        }
    }

    static final class ButtonSpec {
        final String label;
        @Nullable
        final String tooltip;
        @Nullable
        final Integer width;
        @Nullable
        final String permission;
        @Nullable
        final String sound;
        final List<String> actions;
        final Map<String, Object> attributes;

        ButtonSpec(
                @NotNull String label,
                @Nullable String tooltip,
                @Nullable Integer width,
                @Nullable String permission,
                @Nullable String sound,
                @NotNull List<String> actions,
                @NotNull Map<String, Object> attributes
        ) {
            this.label = label;
            this.tooltip = tooltip;
            this.width = width;
            this.permission = permission;
            this.sound = sound;
            this.actions = actions;
            this.attributes = attributes;
        }
    }

    static final class MenuSpec {
        final String id;
        final String title;
        @Nullable
        final String externalTitle;
        final int columns;
        final int pageSize;
        final int buttonWidth;
        final int bodyWidth;
        final boolean canCloseWithEscape;
        final boolean pause;
        final DialogAfterAction afterAction;
        final int callbackTimeoutSeconds;
        final List<BodySpec> bodies;
        final String emptyText;
        final List<ButtonSpec> buttons;
        final Map<String, String> itemFormat;
        final Map<String, String> nav;
        final Map<String, String> labels;
        @Nullable
        final ButtonSpec exitButton;

        MenuSpec(
                @NotNull String id,
                @NotNull String title,
                @Nullable String externalTitle,
                int columns,
                int pageSize,
                int buttonWidth,
                int bodyWidth,
                boolean canCloseWithEscape,
                boolean pause,
                @NotNull DialogAfterAction afterAction,
                int callbackTimeoutSeconds,
                @NotNull List<BodySpec> bodies,
                @NotNull String emptyText,
                @NotNull List<ButtonSpec> buttons,
                @NotNull Map<String, String> itemFormat,
                @NotNull Map<String, String> nav,
                @NotNull Map<String, String> labels,
                @Nullable ButtonSpec exitButton
        ) {
            this.id = id;
            this.title = title;
            this.externalTitle = externalTitle;
            this.columns = columns;
            this.pageSize = pageSize;
            this.buttonWidth = buttonWidth;
            this.bodyWidth = bodyWidth;
            this.canCloseWithEscape = canCloseWithEscape;
            this.pause = pause;
            this.afterAction = afterAction;
            this.callbackTimeoutSeconds = callbackTimeoutSeconds;
            this.bodies = bodies;
            this.emptyText = emptyText;
            this.buttons = buttons;
            this.itemFormat = itemFormat;
            this.nav = nav;
            this.labels = labels;
            this.exitButton = exitButton;
        }
    }

    static final class CustomDialogSpec {
        final String id;
        final DialogKind kind;
        @Nullable
        final String permission;
        final Map<String, Object> attributes;
        final String title;
        @Nullable
        final String externalTitle;
        final boolean canCloseWithEscape;
        final boolean pause;
        final DialogAfterAction afterAction;
        final int callbackTimeoutSeconds;
        final int columns;
        final int buttonWidth;
        final int bodyWidth;
        final List<BodySpec> bodies;
        final List<InputSpec> inputs;
        final List<ButtonSpec> buttons;
        @Nullable
        final ButtonSpec actionButton;
        @Nullable
        final ButtonSpec yesButton;
        @Nullable
        final ButtonSpec noButton;
        @Nullable
        final ButtonSpec exitButton;

        CustomDialogSpec(
                @NotNull String id,
                @NotNull DialogKind kind,
                @Nullable String permission,
                @NotNull Map<String, Object> attributes,
                @NotNull String title,
                @Nullable String externalTitle,
                boolean canCloseWithEscape,
                boolean pause,
                @NotNull DialogAfterAction afterAction,
                int callbackTimeoutSeconds,
                int columns,
                int buttonWidth,
                int bodyWidth,
                @NotNull List<BodySpec> bodies,
                @NotNull List<InputSpec> inputs,
                @NotNull List<ButtonSpec> buttons,
                @Nullable ButtonSpec actionButton,
                @Nullable ButtonSpec yesButton,
                @Nullable ButtonSpec noButton,
                @Nullable ButtonSpec exitButton
        ) {
            this.id = id;
            this.kind = kind;
            this.permission = permission;
            this.attributes = attributes;
            this.title = title;
            this.externalTitle = externalTitle;
            this.canCloseWithEscape = canCloseWithEscape;
            this.pause = pause;
            this.afterAction = afterAction;
            this.callbackTimeoutSeconds = callbackTimeoutSeconds;
            this.columns = columns;
            this.buttonWidth = buttonWidth;
            this.bodyWidth = bodyWidth;
            this.bodies = bodies;
            this.inputs = inputs;
            this.buttons = buttons;
            this.actionButton = actionButton;
            this.yesButton = yesButton;
            this.noButton = noButton;
            this.exitButton = exitButton;
        }
    }

    private final Defaults defaults;
    private final Map<String, MenuSpec> menus;
    private final Map<String, CustomDialogSpec> customDialogs;

    private DialogYamlConfig(
            @NotNull Defaults defaults,
            @NotNull Map<String, MenuSpec> menus,
            @NotNull Map<String, CustomDialogSpec> customDialogs
    ) {
        this.defaults = defaults;
        this.menus = Collections.unmodifiableMap(menus);
        this.customDialogs = Collections.unmodifiableMap(customDialogs);
    }

    @NotNull
    static DialogYamlConfig empty() {
        return new DialogYamlConfig(
                new Defaults(
                        DialogSpec.DEFAULT_CALLBACK_TIMEOUT_SECONDS,
                        DialogSpec.DEFAULT_BODY_WIDTH,
                        DialogSpec.DEFAULT_BUTTON_WIDTH,
                        DialogSpec.DEFAULT_CAN_CLOSE_WITH_ESCAPE,
                        DialogSpec.DEFAULT_PAUSE,
                        DialogSpec.DEFAULT_AFTER_ACTION
                ),
                Collections.<String, MenuSpec>emptyMap(),
                Collections.<String, CustomDialogSpec>emptyMap()
        );
    }

    @NotNull
    static DialogYamlConfig parse(@NotNull YamlConfiguration userYaml, @Nullable YamlConfiguration defaultYaml) {
        ConfigurationSection userDef = userYaml.getConfigurationSection("defaults");
        ConfigurationSection bundledDef = defaultYaml == null ? null : defaultYaml.getConfigurationSection("defaults");

        Defaults defaults = new Defaults(
                clamp(readInt(userDef, bundledDef, "callback-timeout-seconds", DialogSpec.DEFAULT_CALLBACK_TIMEOUT_SECONDS), 1, 3600),
                clamp(readInt(userDef, bundledDef, "body-width", DialogSpec.DEFAULT_BODY_WIDTH), 40, 1024),
                clamp(readInt(userDef, bundledDef, "button-width", DialogSpec.DEFAULT_BUTTON_WIDTH), 40, 1024),
                readBoolean(userDef, bundledDef, "can-close-with-escape", DialogSpec.DEFAULT_CAN_CLOSE_WITH_ESCAPE),
                readBoolean(userDef, bundledDef, "pause", DialogSpec.DEFAULT_PAUSE),
                DialogAfterAction.parse(readString(userDef, bundledDef, "after-action", null), DialogSpec.DEFAULT_AFTER_ACTION)
        );

        Map<String, MenuSpec> menus = new LinkedHashMap<String, MenuSpec>();
        if (defaultYaml != null) {
            ConfigurationSection defaultMenus = defaultYaml.getConfigurationSection("menus");
            if (defaultMenus != null) {
                for (String key : defaultMenus.getKeys(false)) {
                    ConfigurationSection sec = defaultMenus.getConfigurationSection(key);
                    if (sec != null) {
                        String norm = normalizeId(key);
                        if (!norm.isEmpty()) {
                            menus.put(norm, parseMenu(norm, sec, defaults));
                        }
                    }
                }
            }
        }
        ConfigurationSection userMenus = userYaml.getConfigurationSection("menus");
        if (userMenus != null) {
            for (String key : userMenus.getKeys(false)) {
                ConfigurationSection sec = userMenus.getConfigurationSection(key);
                if (sec != null) {
                    String norm = normalizeId(key);
                    if (!norm.isEmpty()) {
                        menus.put(norm, parseMenu(norm, sec, defaults));
                    }
                }
            }
        }

        // 严格只读 userYaml 的 custom-dialogs，用户删除的自定义弹窗绝不从 defaultYaml 复活
        Map<String, CustomDialogSpec> customs = new LinkedHashMap<String, CustomDialogSpec>();
        ConfigurationSection customSec = userYaml.getConfigurationSection("custom-dialogs");
        if (customSec != null) {
            for (String key : customSec.getKeys(false)) {
                ConfigurationSection sec = customSec.getConfigurationSection(key);
                if (sec != null) {
                    String norm = normalizeId(key);
                    if (!norm.isEmpty()) {
                        customs.put(norm, parseCustomDialog(norm, sec, defaults));
                    }
                }
            }
        }

        return new DialogYamlConfig(defaults, menus, customs);
    }

    @NotNull
    Defaults defaults() {
        return defaults;
    }

    @Nullable
    MenuSpec menu(@Nullable String id) {
        if (id == null) {
            return null;
        }
        return menus.get(normalizeId(id));
    }

    boolean hasMenu(@Nullable String id) {
        return menu(id) != null;
    }

    @NotNull
    MenuSpec fallbackMenu(@NotNull String id) {
        String norm = normalizeId(id);
        return new MenuSpec(
                norm,
                "<bold><#FFD166>" + id + "</#FFD166></bold>",
                null,
                DialogSpec.DEFAULT_COLUMNS,
                10,
                defaults.buttonWidth,
                defaults.bodyWidth,
                defaults.canCloseWithEscape,
                defaults.pause,
                defaults.afterAction,
                defaults.callbackTimeoutSeconds,
                Collections.<BodySpec>emptyList(),
                "<#9CA3AF>暂无内容</#9CA3AF>",
                Collections.<ButtonSpec>emptyList(),
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(),
                Collections.<String, String>emptyMap(),
                null
        );
    }

    @Nullable
    CustomDialogSpec custom(@Nullable String id) {
        if (id == null) {
            return null;
        }
        return customDialogs.get(normalizeId(id));
    }

    @NotNull
    Map<String, CustomDialogSpec> customDialogs() {
        return customDialogs;
    }

    @NotNull
    Set<String> customIds() {
        return customDialogs.keySet();
    }

    private static MenuSpec parseMenu(String id, ConfigurationSection sec, Defaults def) {
        int bodyWidth = clamp(sec.getInt("body-width", def.bodyWidth), 40, 1024);
        int buttonWidth = clamp(sec.getInt("button-width", def.buttonWidth), 40, 1024);
        int timeout = clamp(sec.getInt("callback-timeout-seconds", def.callbackTimeoutSeconds), 1, 3600);
        DialogAfterAction afterAction = DialogAfterAction.parse(sec.getString("after-action"), def.afterAction);
        return new MenuSpec(
                id,
                sec.getString("title", id),
                sec.getString("external-title"),
                clamp(sec.getInt("columns", DialogSpec.DEFAULT_COLUMNS), 1, 8),
                clamp(sec.getInt("page-size", 10), 1, 100),
                buttonWidth,
                bodyWidth,
                sec.getBoolean("can-close-with-escape", def.canCloseWithEscape),
                sec.getBoolean("pause", def.pause),
                afterAction,
                timeout,
                parseBodies(sec.getMapList("body")),
                sec.getString("empty-text", "<#9CA3AF>暂无内容</#9CA3AF>"),
                parseButtons(sec.getMapList("buttons")),
                readStringMap(sec.getConfigurationSection("item-format")),
                readStringMap(sec.getConfigurationSection("nav")),
                readStringMap(sec.getConfigurationSection("labels")),
                parseButtonSection(sec.getConfigurationSection("exit-button"))
        );
    }

    private static CustomDialogSpec parseCustomDialog(String id, ConfigurationSection sec, Defaults def) {
        int bodyWidth = clamp(sec.getInt("body-width", def.bodyWidth), 40, 1024);
        int buttonWidth = clamp(sec.getInt("button-width", def.buttonWidth), 40, 1024);
        int timeout = clamp(sec.getInt("callback-timeout-seconds", def.callbackTimeoutSeconds), 1, 3600);
        DialogKind kind = DialogKind.parse(sec.getString("type"), DialogKind.MULTI_ACTION);
        DialogAfterAction afterAction = DialogAfterAction.parse(sec.getString("after-action"), def.afterAction);
        Map<String, Object> attrs = extractExtraAttributes(sec, RESERVED_CUSTOM_DIALOG_KEYS);
        return new CustomDialogSpec(
                id,
                kind,
                strNullable(sec.getString("permission")),
                attrs,
                sec.getString("title", id),
                sec.getString("external-title"),
                sec.getBoolean("can-close-with-escape", def.canCloseWithEscape),
                sec.getBoolean("pause", def.pause),
                afterAction,
                timeout,
                clamp(sec.getInt("columns", DialogSpec.DEFAULT_COLUMNS), 1, 8),
                buttonWidth,
                bodyWidth,
                parseBodies(sec.getMapList("body")),
                parseInputs(sec.getMapList("inputs")),
                parseButtons(sec.getMapList("buttons")),
                parseButtonSection(sec.getConfigurationSection("action-button")),
                parseButtonSection(sec.getConfigurationSection("yes-button")),
                parseButtonSection(sec.getConfigurationSection("no-button")),
                parseButtonSection(sec.getConfigurationSection("exit-button"))
        );
    }

    private static List<BodySpec> parseBodies(@Nullable List<Map<?, ?>> list) {
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        List<BodySpec> out = new ArrayList<BodySpec>(list.size());
        for (Map<?, ?> map : list) {
            if (map == null) {
                continue;
            }
            String type = str(map.get("type"), "text").trim().toLowerCase(Locale.ROOT);
            if ("item".equals(type)) {
                Integer descWidth = intNullable(map.get("description-width"));
                out.add(new BodySpec(
                        DialogBody.Type.ITEM,
                        "",
                        clamp(intVal(map.get("width"), 16), 1, 256),
                        str(map.get("material"), "NAME_TAG"),
                        clamp(intVal(map.get("amount"), 1), 1, 99),
                        strNullable(map.get("name")),
                        strList(map.get("lore")),
                        intNullable(map.get("custom-model-data")),
                        strNullable(map.get("description")),
                        descWidth != null ? clamp(descWidth.intValue(), 40, 1024) : -1,
                        boolVal(map.get("show-decorations"), true),
                        boolVal(map.get("show-tooltip"), true),
                        clamp(intVal(map.get("height"), 16), 1, 256)
                ));
            } else {
                String text = str(map.get("text"), "");
                Integer width = intNullable(map.get("width"));
                out.add(new BodySpec(
                        DialogBody.Type.TEXT,
                        text,
                        width != null ? clamp(width.intValue(), 40, 1024) : -1,
                        "STONE",
                        1,
                        null,
                        Collections.<String>emptyList(),
                        null,
                        null,
                        -1,
                        true,
                        true,
                        16
                ));
            }
        }
        return Collections.unmodifiableList(out);
    }

    private static List<InputSpec> parseInputs(@Nullable List<Map<?, ?>> list) {
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        List<InputSpec> out = new ArrayList<InputSpec>(list.size());
        for (Map<?, ?> map : list) {
            if (map == null) {
                continue;
            }
            String rawKey = sanitizeKey(str(map.get("key"), ""));
            if (rawKey.isEmpty()) {
                continue;
            }
            String rawType = str(map.get("type"), "text").trim().toLowerCase(Locale.ROOT).replace('-', '_');
            DialogInput.Type type = parseInputType(rawType);
            String label = str(map.get("label"), rawKey);
            int width = clamp(intVal(map.get("width"), 220), 40, 1024);
            boolean labelVisible = boolVal(map.get("label-visible"), true);

            List<OptionSpec> options = parseOptions(map.get("options"));
            if (type == DialogInput.Type.SINGLE_OPTION && options.isEmpty()) {
                // DialogInput.singleOption 要求至少一个候选项；跳过空配置避免崩溃
                continue;
            }

            float min = floatVal(map.get("min"), 0f);
            float max = floatVal(map.get("max"), 100f);
            if (Float.isNaN(min) || Float.isInfinite(min)) {
                min = 0f;
            }
            if (Float.isNaN(max) || Float.isInfinite(max) || max <= min) {
                max = min + 1f;
            }
            Float initialFloat = floatNullable(map.get("initial"));
            if (initialFloat != null && (Float.isNaN(initialFloat.floatValue()) || Float.isInfinite(initialFloat.floatValue()))) {
                initialFloat = null;
            }
            Float step = floatNullable(map.get("step"));
            if (step != null && (Float.isNaN(step.floatValue()) || Float.isInfinite(step.floatValue()) || step.floatValue() <= 0f)) {
                step = null;
            }

            out.add(new InputSpec(
                    type,
                    rawKey,
                    label,
                    width,
                    labelVisible,
                    strNullable(map.get("initial")),
                    clamp(intVal(map.get("max-length"), 64), 1, 1024),
                    positiveIntNullable(map.get("multiline-max-lines")),
                    positiveIntNullable(map.get("multiline-height")),
                    boolVal(map.get("initial"), false),
                    str(map.get("on-true"), "true"),
                    str(map.get("on-false"), "false"),
                    min,
                    max,
                    initialFloat,
                    step,
                    strNullable(map.get("label-format")),
                    options
            ));
        }
        return Collections.unmodifiableList(out);
    }

    private static DialogInput.Type parseInputType(String rawType) {
        if ("boolean".equals(rawType) || "bool".equals(rawType)) {
            return DialogInput.Type.BOOLEAN;
        }
        if ("number_range".equals(rawType) || "numberrange".equals(rawType) || "range".equals(rawType)) {
            return DialogInput.Type.NUMBER_RANGE;
        }
        if ("single_option".equals(rawType) || "singleoption".equals(rawType) || "option".equals(rawType)) {
            return DialogInput.Type.SINGLE_OPTION;
        }
        return DialogInput.Type.TEXT;
    }

    private static List<OptionSpec> parseOptions(@Nullable Object rawOpts) {
        if (!(rawOpts instanceof List<?>)) {
            return Collections.emptyList();
        }
        List<?> optList = (List<?>) rawOpts;
        List<OptionSpec> options = new ArrayList<OptionSpec>(optList.size());
        boolean hasInitial = false;
        for (Object item : optList) {
            if (item instanceof Map<?, ?>) {
                Map<?, ?> om = (Map<?, ?>) item;
                String oid = str(om.get("id"), "").trim();
                if (oid.isEmpty()) {
                    continue;
                }
                boolean requestedInitial = boolVal(om.get("initial"), false);
                boolean effectiveInitial = requestedInitial && !hasInitial;
                if (effectiveInitial) {
                    hasInitial = true;
                }
                options.add(new OptionSpec(oid, str(om.get("display"), oid), effectiveInitial));
            } else if (item != null) {
                String s = item.toString().trim();
                if (!s.isEmpty()) {
                    boolean effectiveInitial = !hasInitial && options.isEmpty();
                    if (effectiveInitial) {
                        hasInitial = true;
                    }
                    options.add(new OptionSpec(s, s, effectiveInitial));
                }
            }
        }
        return Collections.unmodifiableList(options);
    }

    private static List<ButtonSpec> parseButtons(@Nullable List<Map<?, ?>> list) {
        if (list == null || list.isEmpty()) {
            return Collections.emptyList();
        }
        List<ButtonSpec> out = new ArrayList<ButtonSpec>(list.size());
        for (Map<?, ?> map : list) {
            if (map == null) {
                continue;
            }
            String label = str(map.get("label"), "");
            if (label.isEmpty()) {
                continue;
            }
            List<String> actions = parseActionList(strNullable(map.get("action")), strList(map.get("actions")));
            Integer width = intNullable(map.get("width"));
            if (width != null) {
                width = Integer.valueOf(clamp(width.intValue(), 40, 1024));
            }
            Map<String, Object> attrs = extractExtraAttributes(map, RESERVED_BUTTON_KEYS);
            out.add(new ButtonSpec(
                    label,
                    strNullable(map.get("tooltip")),
                    width,
                    strNullable(map.get("permission")),
                    strNullable(map.get("sound")),
                    actions,
                    attrs
            ));
        }
        return Collections.unmodifiableList(out);
    }

    @Nullable
    private static ButtonSpec parseButtonSection(@Nullable ConfigurationSection sec) {
        if (sec == null) {
            return null;
        }
        String label = sec.getString("label", "");
        if (label == null || label.isEmpty()) {
            return null;
        }
        List<String> actions = parseActionList(sec.getString("action"), sec.getStringList("actions"));
        Integer width = sec.isInt("width") ? Integer.valueOf(clamp(sec.getInt("width"), 40, 1024)) : null;
        Map<String, Object> attrs = extractExtraAttributes(sec, RESERVED_BUTTON_KEYS);
        return new ButtonSpec(
                label,
                strNullable(sec.getString("tooltip")),
                width,
                strNullable(sec.getString("permission")),
                strNullable(sec.getString("sound")),
                actions,
                attrs
        );
    }

    private static List<String> parseActionList(@Nullable String single, @Nullable List<String> multi) {
        List<String> actions = new ArrayList<String>();
        if (single != null && !single.trim().isEmpty()) {
            actions.add(single.trim());
        }
        if (multi != null) {
            for (String act : multi) {
                if (act != null && !act.trim().isEmpty()) {
                    actions.add(act.trim());
                }
            }
        }
        return Collections.unmodifiableList(actions);
    }

    private static Map<String, Object> extractExtraAttributes(ConfigurationSection sec, Set<String> reserved) {
        Map<String, Object> attrs = new LinkedHashMap<String, Object>();
        for (String key : sec.getKeys(false)) {
            if (key == null) {
                continue;
            }
            String norm = key.trim().toLowerCase(Locale.ROOT);
            if (norm.isEmpty() || reserved.contains(norm)) {
                continue;
            }
            Object val = sec.get(key);
            if (val != null) {
                attrs.put(norm, val);
            }
        }
        return attrs.isEmpty() ? Collections.<String, Object>emptyMap() : Collections.unmodifiableMap(attrs);
    }

    private static Map<String, Object> extractExtraAttributes(Map<?, ?> map, Set<String> reserved) {
        Map<String, Object> attrs = new LinkedHashMap<String, Object>();
        for (Map.Entry<?, ?> entry : map.entrySet()) {
            if (entry.getKey() == null || entry.getValue() == null) {
                continue;
            }
            String norm = entry.getKey().toString().trim().toLowerCase(Locale.ROOT);
            if (norm.isEmpty() || reserved.contains(norm)) {
                continue;
            }
            attrs.put(norm, entry.getValue());
        }
        return attrs.isEmpty() ? Collections.<String, Object>emptyMap() : Collections.unmodifiableMap(attrs);
    }

    private static Map<String, String> readStringMap(@Nullable ConfigurationSection sec) {
        if (sec == null) {
            return Collections.emptyMap();
        }
        Map<String, String> map = new LinkedHashMap<String, String>();
        for (String key : sec.getKeys(false)) {
            String v = sec.getString(key);
            if (v != null) {
                map.put(key, v);
            }
        }
        return map.isEmpty() ? Collections.<String, String>emptyMap() : Collections.unmodifiableMap(map);
    }

    private static int readInt(
            @Nullable ConfigurationSection primary,
            @Nullable ConfigurationSection fallback,
            String key,
            int defaultValue
    ) {
        if (primary != null && primary.contains(key)) {
            return primary.getInt(key, defaultValue);
        }
        if (fallback != null && fallback.contains(key)) {
            return fallback.getInt(key, defaultValue);
        }
        return defaultValue;
    }

    private static boolean readBoolean(
            @Nullable ConfigurationSection primary,
            @Nullable ConfigurationSection fallback,
            String key,
            boolean defaultValue
    ) {
        if (primary != null && primary.contains(key)) {
            return primary.getBoolean(key, defaultValue);
        }
        if (fallback != null && fallback.contains(key)) {
            return fallback.getBoolean(key, defaultValue);
        }
        return defaultValue;
    }

    @Nullable
    private static String readString(
            @Nullable ConfigurationSection primary,
            @Nullable ConfigurationSection fallback,
            String key,
            @Nullable String defaultValue
    ) {
        if (primary != null && primary.contains(key)) {
            return primary.getString(key, defaultValue);
        }
        if (fallback != null && fallback.contains(key)) {
            return fallback.getString(key, defaultValue);
        }
        return defaultValue;
    }

    private static String sanitizeKey(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            boolean ok = (c >= 'a' && c <= 'z')
                    || (c >= 'A' && c <= 'Z')
                    || (c >= '0' && c <= '9')
                    || c == '_';
            sb.append(ok ? c : '_');
        }
        return sb.toString();
    }

    private static String normalizeId(@Nullable String raw) {
        return raw == null ? "" : raw.trim().toLowerCase(Locale.ROOT);
    }

    private static int clamp(int val, int min, int max) {
        return Math.max(min, Math.min(max, val));
    }

    private static String str(@Nullable Object obj, String fallback) {
        return obj == null ? fallback : obj.toString();
    }

    @Nullable
    private static String strNullable(@Nullable Object obj) {
        if (obj == null) {
            return null;
        }
        String s = obj.toString();
        return s.isEmpty() ? null : s;
    }

    private static int intVal(@Nullable Object obj, int fallback) {
        Integer parsed = intNullable(obj);
        return parsed != null ? parsed.intValue() : fallback;
    }

    @Nullable
    private static Integer intNullable(@Nullable Object obj) {
        if (obj instanceof Number) {
            return Integer.valueOf(((Number) obj).intValue());
        }
        if (obj instanceof String) {
            try {
                return Integer.valueOf(Integer.parseInt(((String) obj).trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    @Nullable
    private static Integer positiveIntNullable(@Nullable Object obj) {
        Integer parsed = intNullable(obj);
        return (parsed != null && parsed.intValue() > 0) ? parsed : null;
    }

    private static float floatVal(@Nullable Object obj, float fallback) {
        Float parsed = floatNullable(obj);
        return parsed != null ? parsed.floatValue() : fallback;
    }

    @Nullable
    private static Float floatNullable(@Nullable Object obj) {
        if (obj instanceof Number) {
            return Float.valueOf(((Number) obj).floatValue());
        }
        if (obj instanceof String) {
            try {
                return Float.valueOf(Float.parseFloat(((String) obj).trim()));
            } catch (NumberFormatException ignored) {
            }
        }
        return null;
    }

    private static boolean boolVal(@Nullable Object obj, boolean fallback) {
        if (obj instanceof Boolean) {
            return ((Boolean) obj).booleanValue();
        }
        if (obj instanceof String) {
            return Boolean.parseBoolean(((String) obj).trim());
        }
        return fallback;
    }

    private static List<String> strList(@Nullable Object obj) {
        if (!(obj instanceof List<?>)) {
            return Collections.emptyList();
        }
        List<?> raw = (List<?>) obj;
        List<String> out = new ArrayList<String>(raw.size());
        for (Object o : raw) {
            if (o != null) {
                out.add(o.toString());
            }
        }
        return Collections.unmodifiableList(out);
    }
}
