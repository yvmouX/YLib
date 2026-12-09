package cn.yvmou.ylib.dialog;

import cn.yvmou.ylib.dialog.DialogYamlConfig.BodySpec;
import cn.yvmou.ylib.dialog.DialogYamlConfig.ButtonSpec;
import cn.yvmou.ylib.dialog.DialogYamlConfig.CustomDialogSpec;
import cn.yvmou.ylib.dialog.DialogYamlConfig.InputSpec;
import cn.yvmou.ylib.dialog.DialogYamlConfig.MenuSpec;
import cn.yvmou.ylib.dialog.DialogYamlConfig.OptionSpec;
import cn.yvmou.ylib.menu.MenuDefinition;
import cn.yvmou.ylib.menu.Menus;
import org.bukkit.Server;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * {@link DialogRegistry} 默认实现（严格 Java 8，零 Paper 硬依赖）。
 */
final class DialogRegistryImpl implements DialogRegistry {

    private static final boolean ADVENTURE_AVAILABLE = detectAdventure();

    private final DialogServiceImpl service;
    private final Plugin ownerPlugin;
    private final File file;
    @Nullable
    private final String defaultResourcePath;

    private volatile DialogYamlConfig config = DialogYamlConfig.empty();
    private volatile boolean closed;

    private final Object pagesLock = new Object();
    private final Map<String, BoundPage> boundPages = new LinkedHashMap<String, BoundPage>();
    private final Map<String, String> pageAliases = new ConcurrentHashMap<String, String>();
    private final Map<String, DialogActionHandler> customActions = new ConcurrentHashMap<String, DialogActionHandler>();
    private final Map<String, DialogCondition> conditions = new ConcurrentHashMap<String, DialogCondition>();

    private volatile BiFunction<Player, String, String> placeholderHook;
    private volatile Supplier<String> defaultClickSound;
    private volatile Function<Player, Map<String, String>> baseVariablesProvider;
    private volatile BiConsumer<Player, String> deniedHandler;
    private volatile BiConsumer<Player, String> notFoundHandler;

    DialogRegistryImpl(
            @NotNull DialogServiceImpl service,
            @NotNull Plugin ownerPlugin,
            @NotNull File file,
            @Nullable String defaultResourcePath
    ) {
        this.service = Objects.requireNonNull(service, "service");
        this.ownerPlugin = Objects.requireNonNull(ownerPlugin, "ownerPlugin");
        this.file = Objects.requireNonNull(file, "file");
        this.defaultResourcePath = normalizeNullable(defaultResourcePath);
    }

    @Override
    public void reload() {
        if (closed) {
            return;
        }
        if (!file.exists() && defaultResourcePath != null) {
            extractDefaultResource(defaultResourcePath, file);
        }

        YamlConfiguration userYaml = loadYamlFileUtf8(file);
        YamlConfiguration bundledYaml = defaultResourcePath != null ? loadBundledYamlUtf8(defaultResourcePath) : null;
        this.config = DialogYamlConfig.parse(userYaml, bundledYaml);
    }

    @Override
    public boolean open(@NotNull Player player, @NotNull String dialogId) {
        return open(player, dialogId, 1, null);
    }

    @Override
    public boolean open(@NotNull Player player, @NotNull String dialogId, int page) {
        return open(player, dialogId, page, null);
    }

    @Override
    public boolean open(@NotNull Player player, @NotNull String dialogId, int page, @Nullable Runnable fallback) {
        Objects.requireNonNull(player, "player");
        Objects.requireNonNull(dialogId, "dialogId");
        if (closed) {
            return false;
        }
        if (!service.isSupportedFor(player)) {
            if (fallback != null) {
                fallback.run();
            }
            return false;
        }

        String norm = dialogId.trim().toLowerCase(Locale.ROOT);
        int safePage = Math.max(1, page);
        String canonical = pageAliases.get(norm);
        if (canonical == null) {
            canonical = norm;
        }

        BoundPage bound;
        synchronized (pagesLock) {
            bound = boundPages.get(canonical);
        }
        if (bound != null) {
            bound.handler.open(player, safePage, template(canonical), this);
            return true;
        }

        DialogYamlConfig snapshot = this.config;
        CustomDialogSpec custom = snapshot.custom(norm);
        if (custom == null && !canonical.equals(norm)) {
            custom = snapshot.custom(canonical);
        }
        if (custom != null) {
            if (!checkAccess(player, custom.permission, custom.attributes)) {
                BiConsumer<Player, String> denied = this.deniedHandler;
                if (denied != null) {
                    denied.accept(player, custom.id);
                }
                return false;
            }
            DialogSpec spec = buildCustomDialogSpec(player, custom);
            return service.showOrFallback(player, spec, fallback);
        }

        BiConsumer<Player, String> notFound = this.notFoundHandler;
        if (notFound != null) {
            notFound.accept(player, dialogId);
        }
        return false;
    }

    @Override
    @NotNull
    public List<String> availableIds(@NotNull Player player) {
        Objects.requireNonNull(player, "player");
        Set<String> ids = new LinkedHashSet<String>();
        List<BoundPage> pageSnapshot;
        synchronized (pagesLock) {
            pageSnapshot = new ArrayList<BoundPage>(boundPages.values());
        }
        for (BoundPage page : pageSnapshot) {
            if (page.visibility == null || safeTest(page.visibility, player)) {
                ids.add(page.id);
            }
        }
        for (CustomDialogSpec custom : this.config.customDialogs().values()) {
            if (checkAccess(player, custom.permission, custom.attributes)) {
                ids.add(custom.id);
            }
        }
        return Collections.unmodifiableList(new ArrayList<String>(ids));
    }

    @Override
    @NotNull
    public DialogPageTemplate template(@NotNull String id) {
        Objects.requireNonNull(id, "id");
        DialogYamlConfig snapshot = this.config;
        MenuSpec spec = snapshot.menu(id);
        if (spec == null) {
            spec = snapshot.fallbackMenu(id);
        }
        return new DialogPageTemplateImpl(this, spec);
    }

    @Override
    public boolean hasTemplate(@NotNull String id) {
        Objects.requireNonNull(id, "id");
        return this.config.hasMenu(id);
    }

    @Override
    public boolean hasCustom(@NotNull String id) {
        Objects.requireNonNull(id, "id");
        return this.config.custom(id) != null;
    }

    @Override
    @NotNull
    public Set<String> customIds() {
        return this.config.customIds();
    }

    @Override
    @NotNull
    public DialogRegistry bindPage(
            @NotNull String id,
            @NotNull DialogPageHandler handler,
            @NotNull String... aliases
    ) {
        return bindPage(id, null, handler, aliases);
    }

    @Override
    @NotNull
    public DialogRegistry bindPage(
            @NotNull String id,
            @Nullable Predicate<Player> visibility,
            @NotNull DialogPageHandler handler,
            @NotNull String... aliases
    ) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("Page id must not be blank");
        }
        Objects.requireNonNull(handler, "handler");
        String normId = id.trim().toLowerCase(Locale.ROOT);
        synchronized (pagesLock) {
            boundPages.put(normId, new BoundPage(normId, visibility, handler));
        }
        if (aliases != null) {
            for (String alias : aliases) {
                if (alias != null && !alias.trim().isEmpty()) {
                    pageAliases.put(alias.trim().toLowerCase(Locale.ROOT), normId);
                }
            }
        }
        return this;
    }

    @Override
    @NotNull
    public DialogRegistry registerAction(@NotNull String key, @NotNull DialogActionHandler handler) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("Action key must not be blank");
        }
        Objects.requireNonNull(handler, "handler");
        customActions.put(key.trim().toLowerCase(Locale.ROOT), handler);
        return this;
    }

    @Override
    @NotNull
    public DialogRegistry registerCondition(@NotNull String key, @NotNull DialogCondition condition) {
        if (key == null || key.trim().isEmpty()) {
            throw new IllegalArgumentException("Condition key must not be blank");
        }
        Objects.requireNonNull(condition, "condition");
        conditions.put(key.trim().toLowerCase(Locale.ROOT), condition);
        return this;
    }

    @Override
    @NotNull
    public DialogRegistry placeholderHook(@Nullable BiFunction<Player, String, String> hook) {
        this.placeholderHook = hook;
        return this;
    }

    @Override
    @NotNull
    public DialogRegistry defaultClickSound(@Nullable Supplier<String> soundSupplier) {
        this.defaultClickSound = soundSupplier;
        return this;
    }

    @Override
    @NotNull
    public DialogRegistry baseVariablesProvider(@Nullable Function<Player, Map<String, String>> provider) {
        this.baseVariablesProvider = provider;
        return this;
    }

    @Override
    @NotNull
    public DialogRegistry onDenied(@Nullable BiConsumer<Player, String> deniedHandler) {
        this.deniedHandler = deniedHandler;
        return this;
    }

    @Override
    @NotNull
    public DialogRegistry onNotFound(@Nullable BiConsumer<Player, String> notFoundHandler) {
        this.notFoundHandler = notFoundHandler;
        return this;
    }

    @Override
    @NotNull
    public String format(@NotNull Player player, @Nullable String text, @Nullable Map<String, String> vars) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        Map<String, String> effectiveVars = collectVariables(player, vars);
        String result = replaceVarsSinglePass(text, effectiveVars);
        BiFunction<Player, String, String> hook = this.placeholderHook;
        if (hook != null && player != null) {
            try {
                String hooked = hook.apply(player, result);
                if (hooked != null) {
                    result = hooked;
                }
            } catch (Throwable ex) {
                service.logWarn("Dialog placeholderHook failed: " + ex.getMessage());
            }
        }
        return result;
    }

    @Override
    @NotNull
    public DialogService service() {
        return service;
    }

    @Override
    public void close() {
        if (closed) {
            return;
        }
        closed = true;
        synchronized (pagesLock) {
            boundPages.clear();
        }
        pageAliases.clear();
        customActions.clear();
        conditions.clear();
        placeholderHook = null;
        defaultClickSound = null;
        baseVariablesProvider = null;
        deniedHandler = null;
        notFoundHandler = null;
        service.untrackRegistry(this);
    }

    // ==================== 内部构建与动作执行 ====================

    @NotNull
    DialogSpec buildCustomDialogSpec(@NotNull Player player, @NotNull CustomDialogSpec spec) {
        Map<String, String> vars = collectVariables(player, null);
        DialogSpec.Builder builder = DialogSpec.builder(spec.kind, formatWithPreparedVars(player, spec.title, vars))
                .columns(spec.columns)
                .bodyWidth(spec.bodyWidth)
                .buttonWidth(spec.buttonWidth)
                .canCloseWithEscape(spec.canCloseWithEscape)
                .pause(spec.pause)
                .afterAction(spec.afterAction)
                .callbackTimeoutSeconds(spec.callbackTimeoutSeconds);

        if (spec.externalTitle != null && !spec.externalTitle.trim().isEmpty()) {
            builder.externalTitle(formatWithPreparedVars(player, spec.externalTitle, vars));
        }

        builder.bodies(buildBodies(spec.bodies, player, vars));
        builder.inputs(buildInputs(spec.inputs, player, vars));

        switch (spec.kind) {
            case NOTICE: {
                ButtonSpec actSpec = spec.actionButton != null
                        ? spec.actionButton
                        : defaultButton("<#9CA3AF>确定</#9CA3AF>", 120, "close");
                builder.actionButton(buildButton(actSpec, player, vars, spec.inputs));
                break;
            }
            case CONFIRMATION: {
                ButtonSpec yesSpec = spec.yesButton != null
                        ? spec.yesButton
                        : defaultButton("<#52E585>确认</#52E585>", 120, "close");
                ButtonSpec noSpec = spec.noButton != null
                        ? spec.noButton
                        : defaultButton("<#9CA3AF>取消</#9CA3AF>", 120, "close");
                builder.yesButton(buildButton(yesSpec, player, vars, spec.inputs));
                builder.noButton(buildButton(noSpec, player, vars, spec.inputs));
                break;
            }
            case MULTI_ACTION:
            default: {
                builder.buttons(buildFilteredButtons(spec.buttons, player, vars, spec.inputs));
                ButtonSpec exitSpec = spec.exitButton != null
                        ? spec.exitButton
                        : defaultButton("<#9CA3AF>关闭</#9CA3AF>", 120, "close");
                builder.exitButton(buildButton(exitSpec, player, vars, spec.inputs));
                break;
            }
        }

        return builder.build();
    }

    List<DialogBody> buildBodies(
            @NotNull List<BodySpec> specs,
            @NotNull Player player,
            @NotNull Map<String, String> vars
    ) {
        if (specs.isEmpty()) {
            return Collections.emptyList();
        }
        List<DialogBody> out = new ArrayList<DialogBody>(specs.size());
        for (BodySpec spec : specs) {
            if (spec.type == DialogBody.Type.ITEM) {
                DialogBody.ItemBuilder ib = DialogBody.item(spec.material)
                        .amount(spec.amount)
                        .showDecorations(spec.showDecorations)
                        .showTooltip(spec.showTooltip)
                        .width(spec.width)
                        .height(spec.height);
                if (spec.name != null) {
                    ib.name(formatWithPreparedVars(player, spec.name, vars));
                }
                if (!spec.lore.isEmpty()) {
                    List<String> formattedLore = new ArrayList<String>(spec.lore.size());
                    for (String line : spec.lore) {
                        formattedLore.add(formatWithPreparedVars(player, line, vars));
                    }
                    ib.lore(formattedLore);
                }
                if (spec.customModelData != null) {
                    ib.customModelData(spec.customModelData);
                }
                if (spec.description != null && !spec.description.isEmpty()) {
                    String desc = formatWithPreparedVars(player, spec.description, vars);
                    if (spec.descriptionWidth > 0) {
                        ib.description(desc, spec.descriptionWidth);
                    } else {
                        ib.description(desc);
                    }
                }
                out.add(ib.build());
            } else {
                String rendered = formatWithPreparedVars(player, spec.text, vars);
                if (!rendered.isEmpty()) {
                    if (spec.width > 0) {
                        out.add(DialogBody.text(rendered, spec.width));
                    } else {
                        out.add(DialogBody.text(rendered));
                    }
                }
            }
        }
        return out;
    }

    List<DialogInput> buildInputs(
            @NotNull List<InputSpec> specs,
            @NotNull Player player,
            @NotNull Map<String, String> vars
    ) {
        if (specs.isEmpty()) {
            return Collections.emptyList();
        }
        List<DialogInput> out = new ArrayList<DialogInput>(specs.size());
        for (InputSpec spec : specs) {
            String label = formatWithPreparedVars(player, spec.label, vars);
            switch (spec.type) {
                case BOOLEAN:
                    out.add(DialogInput.bool(spec.key, label)
                            .initial(spec.initialBool)
                            .onTrue(spec.onTrue)
                            .onFalse(spec.onFalse)
                            .build());
                    break;
                case NUMBER_RANGE: {
                    DialogInput.NumberRangeBuilder b = DialogInput.numberRange(spec.key, label, spec.min, spec.max)
                            .width(spec.width);
                    if (spec.initialFloat != null) {
                        b.initial(spec.initialFloat);
                    }
                    if (spec.step != null) {
                        b.step(spec.step);
                    }
                    if (spec.labelFormat != null) {
                        b.labelFormat(spec.labelFormat);
                    }
                    out.add(b.build());
                    break;
                }
                case SINGLE_OPTION: {
                    if (!spec.options.isEmpty()) {
                        DialogInput.SingleOptionBuilder b = DialogInput.singleOption(spec.key, label)
                                .width(spec.width)
                                .labelVisible(spec.labelVisible);
                        for (OptionSpec opt : spec.options) {
                            b.option(opt.id, formatWithPreparedVars(player, opt.display, vars), opt.initial);
                        }
                        out.add(b.build());
                    }
                    break;
                }
                case TEXT:
                default: {
                    DialogInput.TextBuilder b = DialogInput.text(spec.key, label)
                            .width(spec.width)
                            .labelVisible(spec.labelVisible)
                            .maxLength(spec.maxLength);
                    if (spec.initialText != null) {
                        b.initial(formatWithPreparedVars(player, spec.initialText, vars));
                    }
                    if (spec.multilineMaxLines != null || spec.multilineHeight != null) {
                        b.multiline(spec.multilineMaxLines, spec.multilineHeight);
                    }
                    out.add(b.build());
                    break;
                }
            }
        }
        return out;
    }

    List<DialogButton> buildFilteredButtons(
            @NotNull List<ButtonSpec> specs,
            @NotNull Player player,
            @NotNull Map<String, String> vars,
            @NotNull List<InputSpec> inputSpecs
    ) {
        if (specs.isEmpty()) {
            return Collections.emptyList();
        }
        List<DialogButton> out = new ArrayList<DialogButton>(specs.size());
        for (ButtonSpec spec : specs) {
            if (!checkAccess(player, spec.permission, spec.attributes)) {
                continue;
            }
            out.add(buildButton(spec, player, vars, inputSpecs));
        }
        return out;
    }

    @NotNull
    DialogButton buildButton(
            @NotNull final ButtonSpec spec,
            @NotNull Player player,
            @NotNull final Map<String, String> vars,
            @NotNull final List<InputSpec> inputSpecs
    ) {
        DialogButton.Builder builder = DialogButton.of(formatWithPreparedVars(player, spec.label, vars));
        if (spec.tooltip != null && !spec.tooltip.trim().isEmpty()) {
            builder.tooltip(formatWithPreparedVars(player, spec.tooltip, vars));
        }
        if (spec.width != null) {
            builder.width(spec.width);
        }

        final List<String> actions = spec.actions;
        if (actions.isEmpty()) {
            return builder.staticNoOp().build();
        }

        String effectiveSound = resolveEffectiveSound(spec.sound);

        if (actions.size() == 1) {
            String single = actions.get(0);
            String lower = single.toLowerCase(Locale.ROOT);
            if ("none".equals(lower) && !customActions.containsKey("none")) {
                return builder.staticNoOp().build();
            }
            if ("close".equals(lower) && !customActions.containsKey("close")) {
                if (effectiveSound != null) {
                    builder.sound(effectiveSound);
                }
                return builder.close().build();
            }
            if (lower.startsWith("url:") && !customActions.containsKey("url")) {
                String url = formatWithPreparedVars(player, single.substring(4).trim(), vars).trim();
                if (!url.isEmpty()) {
                    return builder.openUrl(url).build();
                }
            }
            if (lower.startsWith("copy:") && !customActions.containsKey("copy")) {
                String copyText = formatWithPreparedVars(player, single.substring(5).trim(), vars);
                return builder.copyToClipboard(copyText).build();
            }
        }

        if (effectiveSound != null) {
            builder.sound(effectiveSound);
        }

        final Map<String, String> capturedVars = Collections.unmodifiableMap(new LinkedHashMap<String, String>(vars));
        builder.onClick(new DialogClickHandler() {
            @Override
            public void onClick(@NotNull Player clicker, @NotNull DialogResponse response) {
                Map<String, String> actionVars = new LinkedHashMap<String, String>(capturedVars);
                enrichInputVars(actionVars, response, inputSpecs);
                executeActions(clicker, actions, response, actionVars);
            }
        });
        return builder.build();
    }

    @Nullable
    String resolveEffectiveSound(@Nullable String configuredSound) {
        if (configuredSound != null) {
            String trimmed = configuredSound.trim();
            if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed) || "off".equalsIgnoreCase(trimmed)) {
                return null;
            }
            return trimmed;
        }
        Supplier<String> supplier = this.defaultClickSound;
        if (supplier == null) {
            return null;
        }
        try {
            String def = supplier.get();
            if (def == null) {
                return null;
            }
            String trimmed = def.trim();
            if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed) || "off".equalsIgnoreCase(trimmed)) {
                return null;
            }
            return trimmed;
        } catch (Throwable ignored) {
            return null;
        }
    }

    private void executeActions(
            @NotNull Player player,
            @NotNull List<String> actions,
            @NotNull DialogResponse response,
            @NotNull Map<String, String> vars
    ) {
        for (String raw : actions) {
            String resolved = formatWithPreparedVars(player, raw, vars).trim();
            if (resolved.isEmpty()) {
                continue;
            }
            int colon = resolved.indexOf(':');
            String actionKey;
            String argument;
            if (colon >= 0) {
                actionKey = resolved.substring(0, colon).trim().toLowerCase(Locale.ROOT);
                argument = resolved.substring(colon + 1).trim();
            } else {
                actionKey = resolved.toLowerCase(Locale.ROOT);
                argument = "";
            }

            DialogActionHandler custom = customActions.get(actionKey);
            if (custom != null) {
                DialogActionContext ctx = new DialogActionContext(
                        player, actionKey, argument, resolved, response, vars, this, service
                );
                custom.execute(ctx);
                continue;
            }

            if ("close".equals(actionKey)) {
                service.close(player);
            } else if ("none".equals(actionKey)) {
                // no-op
            } else if ("open_dialog".equals(actionKey)) {
                if (!argument.isEmpty()) {
                    String[] parts = argument.split("\\s+");
                    String targetId = parts[0];
                    int page = parts.length > 1 ? parsePositiveInt(parts[1], 1) : 1;
                    // 不提前调用 closeDialog，避免 Dialog->Dialog 切换触发光标重置
                    open(player, targetId, page, null);
                }
            } else if ("open_menu".equals(actionKey)) {
                if (!argument.isEmpty()) {
                    String menuId = argument.split("\\s+")[0];
                    MenuDefinition def = Menus.definitionOf(menuId);
                    if (def != null) {
                        // 先打开新箱子菜单（设为 Dialog 底层 previousScreen），紧接着关闭顶层 Dialog 直接露出新箱子，
                        // 全程不经过 setScreen(null)，同时杜绝叠屏与鼠标回中
                        Menus.open(def, player);
                        service.close(player);
                    } else {
                        service.logWarn("Dialog action open_menu could not find registered menu: " + menuId);
                    }
                }
            } else if ("command".equals(actionKey)) {
                String cmd = stripLeadingSlash(argument);
                if (!cmd.isEmpty()) {
                    player.performCommand(cmd);
                }
            } else if ("console_command".equals(actionKey)) {
                final String cmd = stripLeadingSlash(argument);
                if (!cmd.isEmpty()) {
                    final Server server = service.resolveServer(player);
                    service.runOnGlobalThread(new Runnable() {
                        @Override
                        public void run() {
                            if (server != null) {
                                CommandSender console = server.getConsoleSender();
                                if (console != null) {
                                    server.dispatchCommand(console, cmd);
                                }
                            }
                        }
                    });
                }
            } else if ("message".equals(actionKey)) {
                if (!argument.isEmpty()) {
                    sendFormattedMessage(player, argument);
                }
            } else if ("url".equals(actionKey) || "copy".equals(actionKey)) {
                service.logWarn("Dialog action '" + actionKey + "' is only supported as a standalone button action.");
            } else {
                service.logWarn("Unknown Dialog action key: " + actionKey);
            }
        }
    }

    private void enrichInputVars(
            @NotNull Map<String, String> target,
            @NotNull DialogResponse response,
            @NotNull List<InputSpec> inputSpecs
    ) {
        if (!response.isEmpty()) {
            for (Map.Entry<String, String> entry : response.asStringMap().entrySet()) {
                target.put("input:" + entry.getKey(), entry.getValue());
            }
        }
        if (inputSpecs.isEmpty()) {
            return;
        }
        for (InputSpec spec : inputSpecs) {
            if (spec.type == DialogInput.Type.BOOLEAN) {
                boolean b = response.getBoolean(spec.key, spec.initialBool);
                target.put("input:" + spec.key, b ? spec.onTrue : spec.onFalse);
            } else if (!target.containsKey("input:" + spec.key)) {
                if (spec.type == DialogInput.Type.NUMBER_RANGE) {
                    target.put("input:" + spec.key, spec.initialFloat != null ? formatNumber(spec.initialFloat.floatValue()) : "0");
                } else {
                    target.put("input:" + spec.key, spec.initialText != null ? spec.initialText : "");
                }
            }
        }
    }

    boolean checkAccess(
            @NotNull Player player,
            @Nullable String permission,
            @NotNull Map<String, Object> attributes
    ) {
        if (permission != null && !permission.trim().isEmpty()) {
            if (!player.hasPermission(permission.trim())) {
                return false;
            }
        }
        if (!attributes.isEmpty() && !conditions.isEmpty()) {
            for (Map.Entry<String, Object> entry : attributes.entrySet()) {
                DialogCondition condition = conditions.get(entry.getKey());
                if (condition != null) {
                    try {
                        if (!condition.test(player, entry.getValue())) {
                            return false;
                        }
                    } catch (Throwable ex) {
                        service.logWarn("Dialog condition '" + entry.getKey() + "' threw exception: " + ex.getMessage());
                        return false;
                    }
                }
            }
        }
        return true;
    }

    @NotNull
    Map<String, String> collectVariables(@Nullable Player player, @Nullable Map<String, String> extraVars) {
        Map<String, String> map = new LinkedHashMap<String, String>();
        if (player != null) {
            String name = player.getName();
            if (name != null) {
                map.put("player", name);
            }
            Function<Player, Map<String, String>> baseProvider = this.baseVariablesProvider;
            if (baseProvider != null) {
                try {
                    Map<String, String> base = baseProvider.apply(player);
                    if (base != null && !base.isEmpty()) {
                        map.putAll(base);
                    }
                } catch (Throwable ex) {
                    service.logWarn("Dialog baseVariablesProvider failed: " + ex.getMessage());
                }
            }
        }
        if (extraVars != null && !extraVars.isEmpty()) {
            map.putAll(extraVars);
        }
        return map;
    }

    @NotNull
    String formatWithPreparedVars(@Nullable Player player, @Nullable String text, @NotNull Map<String, String> vars) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String result = replaceVarsSinglePass(text, vars);
        BiFunction<Player, String, String> hook = this.placeholderHook;
        if (hook != null && player != null) {
            try {
                String hooked = hook.apply(player, result);
                if (hooked != null) {
                    result = hooked;
                }
            } catch (Throwable ex) {
                service.logWarn("Dialog placeholderHook failed: " + ex.getMessage());
            }
        }
        return result;
    }

    @NotNull
    static String replaceVarsSinglePass(@NotNull String template, @NotNull Map<String, String> vars) {
        if (vars.isEmpty() || template.indexOf('{') < 0) {
            return template;
        }
        int len = template.length();
        StringBuilder sb = new StringBuilder(len + 16);
        int i = 0;
        while (i < len) {
            char c = template.charAt(i);
            if (c == '{') {
                int close = template.indexOf('}', i + 1);
                if (close > i + 1) {
                    int nestedOpen = template.indexOf('{', i + 1);
                    if (nestedOpen >= 0 && nestedOpen < close) {
                        sb.append(template, i, nestedOpen);
                        i = nestedOpen;
                        continue;
                    }
                    String key = template.substring(i + 1, close);
                    if (vars.containsKey(key)) {
                        String val = vars.get(key);
                        if (val != null) {
                            sb.append(val);
                        }
                        i = close + 1;
                        continue;
                    }
                }
            }
            sb.append(c);
            i++;
        }
        return sb.toString();
    }

    @NotNull
    static ButtonSpec defaultButton(@NotNull String label, @Nullable Integer width, @NotNull String action) {
        List<String> actions = action.trim().isEmpty()
                ? Collections.<String>emptyList()
                : Collections.singletonList(action.trim());
        return new ButtonSpec(label, null, width, null, null, actions, Collections.<String, Object>emptyMap());
    }

    private void sendFormattedMessage(@NotNull Player player, @NotNull String rawMessage) {
        if (ADVENTURE_AVAILABLE && AdventureMessageSender.trySend(player, rawMessage)) {
            return;
        }
        player.sendMessage(DialogTextNormalizer.toLegacy(rawMessage));
    }

    private void extractDefaultResource(@NotNull String resourcePath, @NotNull File target) {
        try (InputStream is = ownerPlugin.getResource(resourcePath)) {
            if (is == null) {
                return;
            }
            File parent = target.getParentFile();
            if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
                service.logWarn("Failed to create parent directory for Dialog config: " + parent.getPath());
                return;
            }
            try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
                byte[] buffer = new byte[8192];
                int read;
                while ((read = is.read(buffer)) != -1) {
                    out.write(buffer, 0, read);
                }
            }
        } catch (IOException ex) {
            service.logWarn("Failed to extract default Dialog resource '" + resourcePath + "': " + ex.getMessage());
        }
    }

    @NotNull
    private YamlConfiguration loadYamlFileUtf8(@NotNull File target) {
        if (!target.isFile()) {
            return new YamlConfiguration();
        }
        try (InputStreamReader reader = new InputStreamReader(new FileInputStream(target), StandardCharsets.UTF_8)) {
            return YamlConfiguration.loadConfiguration(reader);
        } catch (Exception ex) {
            service.logWarn("Failed to load Dialog YAML file '" + target.getPath() + "': " + ex.getMessage());
            return new YamlConfiguration();
        }
    }

    @Nullable
    private YamlConfiguration loadBundledYamlUtf8(@NotNull String resourcePath) {
        try (InputStream is = ownerPlugin.getResource(resourcePath)) {
            if (is == null) {
                return null;
            }
            try (InputStreamReader reader = new InputStreamReader(is, StandardCharsets.UTF_8)) {
                return YamlConfiguration.loadConfiguration(reader);
            }
        } catch (Exception ex) {
            service.logWarn("Failed to load bundled Dialog YAML resource '" + resourcePath + "': " + ex.getMessage());
            return null;
        }
    }

    private static boolean safeTest(Predicate<Player> predicate, Player player) {
        try {
            return predicate.test(player);
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String stripLeadingSlash(String cmd) {
        String trimmed = cmd.trim();
        while (trimmed.startsWith("/")) {
            trimmed = trimmed.substring(1).trim();
        }
        return trimmed;
    }

    private static int parsePositiveInt(String raw, int fallback) {
        try {
            return Math.max(1, Integer.parseInt(raw.trim()));
        } catch (NumberFormatException ignored) {
            return fallback;
        }
    }

    private static String formatNumber(float f) {
        if (!Float.isNaN(f) && !Float.isInfinite(f) && f == Math.rint(f)) {
            return Long.toString((long) f);
        }
        return Float.toString(f);
    }

    @Nullable
    private static String normalizeNullable(@Nullable String s) {
        if (s == null) {
            return null;
        }
        String trimmed = s.trim();
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static boolean detectAdventure() {
        try {
            Class.forName("net.kyori.adventure.text.Component", false, DialogRegistryImpl.class.getClassLoader());
            Class.forName("net.kyori.adventure.text.minimessage.MiniMessage", false, DialogRegistryImpl.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static final class BoundPage {
        final String id;
        @Nullable
        final Predicate<Player> visibility;
        final DialogPageHandler handler;

        BoundPage(@NotNull String id, @Nullable Predicate<Player> visibility, @NotNull DialogPageHandler handler) {
            this.id = id;
            this.visibility = visibility;
            this.handler = handler;
        }
    }

    /**
     * 隔离 Adventure 引用，确保纯 Spigot 环境零 {@link NoClassDefFoundError}。
     */
    private static final class AdventureMessageSender {
        private static final net.kyori.adventure.text.minimessage.MiniMessage MINI =
                net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
        private static final Map<Class<?>, Object> SEND_CACHE = new ConcurrentHashMap<Class<?>, Object>();
        private static final Object MISSING = new Object();

        static boolean trySend(@NotNull Player player, @NotNull String raw) {
            Method method = resolveSendMethod(player.getClass());
            if (method == null) {
                return false;
            }
            net.kyori.adventure.text.Component component;
            try {
                component = MINI.deserialize(DialogTextNormalizer.normalizeToMiniMessage(raw));
            } catch (Exception ignored) {
                component = net.kyori.adventure.text.Component.text(raw);
            }
            try {
                method.invoke(player, component);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Nullable
        private static Method resolveSendMethod(@NotNull Class<?> clazz) {
            Object cached = SEND_CACHE.get(clazz);
            if (cached != null) {
                return cached == MISSING ? null : (Method) cached;
            }
            try {
                Method m = clazz.getMethod("sendMessage", net.kyori.adventure.text.Component.class);
                SEND_CACHE.put(clazz, m);
                return m;
            } catch (NoSuchMethodException ignored) {
                SEND_CACHE.put(clazz, MISSING);
                return null;
            }
        }
    }

    /**
     * {@link DialogPageTemplate} 默认实现。
     */
    private static final class DialogPageTemplateImpl implements DialogPageTemplate {

        private final DialogRegistryImpl registry;
        private final MenuSpec spec;

        DialogPageTemplateImpl(@NotNull DialogRegistryImpl registry, @NotNull MenuSpec spec) {
            this.registry = registry;
            this.spec = spec;
        }

        @Override
        @NotNull
        public String id() {
            return spec.id;
        }

        @Override
        @NotNull
        public String title() {
            return spec.title;
        }

        @Override
        @Nullable
        public String externalTitle() {
            return spec.externalTitle;
        }

        @Override
        public int columns() {
            return spec.columns;
        }

        @Override
        public int pageSize() {
            return spec.pageSize;
        }

        @Override
        public int buttonWidth() {
            return spec.buttonWidth;
        }

        @Override
        public int bodyWidth() {
            return spec.bodyWidth;
        }

        @Override
        public boolean canCloseWithEscape() {
            return spec.canCloseWithEscape;
        }

        @Override
        public boolean pause() {
            return spec.pause;
        }

        @Override
        @NotNull
        public DialogAfterAction afterAction() {
            return spec.afterAction;
        }

        @Override
        public int callbackTimeoutSeconds() {
            return spec.callbackTimeoutSeconds;
        }

        @Override
        @NotNull
        public String emptyText() {
            return spec.emptyText;
        }

        @Override
        @NotNull
        public String itemFormat(@NotNull String key, @NotNull String fallback) {
            String v = spec.itemFormat.get(key);
            return v != null ? v : fallback;
        }

        @Override
        @NotNull
        public String nav(@NotNull String key, @NotNull String fallback) {
            String v = spec.nav.get(key);
            return v != null ? v : fallback;
        }

        @Override
        @NotNull
        public String label(@NotNull String key, @NotNull String fallback) {
            String v = spec.labels.get(key);
            return v != null ? v : fallback;
        }

        @Override
        @NotNull
        public Map<String, String> itemFormats() {
            return spec.itemFormat;
        }

        @Override
        @NotNull
        public Map<String, String> navLabels() {
            return spec.nav;
        }

        @Override
        @NotNull
        public Map<String, String> labels() {
            return spec.labels;
        }

        @Override
        public boolean hasExitButton() {
            return spec.exitButton != null;
        }

        @Override
        @Nullable
        public String exitButtonLabel() {
            return spec.exitButton != null ? spec.exitButton.label : null;
        }

        @Override
        @Nullable
        public Integer exitButtonWidth() {
            return spec.exitButton != null ? spec.exitButton.width : null;
        }

        @Override
        @NotNull
        public String format(@NotNull Player player, @Nullable String text, @Nullable Map<String, String> vars) {
            return registry.format(player, text, vars);
        }

        @Override
        @NotNull
        public DialogSpec.Builder toBuilder(@NotNull Player player, @Nullable Map<String, String> vars) {
            Objects.requireNonNull(player, "player");
            Map<String, String> effectiveVars = registry.collectVariables(player, vars);
            DialogSpec.Builder builder = DialogSpec.multiAction(registry.formatWithPreparedVars(player, spec.title, effectiveVars))
                    .columns(spec.columns)
                    .bodyWidth(spec.bodyWidth)
                    .buttonWidth(spec.buttonWidth)
                    .canCloseWithEscape(spec.canCloseWithEscape)
                    .pause(spec.pause)
                    .afterAction(spec.afterAction)
                    .callbackTimeoutSeconds(spec.callbackTimeoutSeconds);
            if (spec.externalTitle != null && !spec.externalTitle.trim().isEmpty()) {
                builder.externalTitle(registry.formatWithPreparedVars(player, spec.externalTitle, effectiveVars));
            }
            builder.bodies(registry.buildBodies(spec.bodies, player, effectiveVars));
            return builder;
        }

        @Override
        @NotNull
        public DialogSpec.Builder applyConfiguredButtons(
                @NotNull DialogSpec.Builder builder,
                @NotNull Player player,
                @Nullable Map<String, String> vars
        ) {
            Objects.requireNonNull(builder, "builder");
            Objects.requireNonNull(player, "player");
            Map<String, String> effectiveVars = registry.collectVariables(player, vars);
            builder.buttons(registry.buildFilteredButtons(spec.buttons, player, effectiveVars, Collections.<InputSpec>emptyList()));
            return builder;
        }

        @Override
        @NotNull
        public DialogSpec.Builder applyExitButton(
                @NotNull DialogSpec.Builder builder,
                @NotNull Player player,
                @Nullable Map<String, String> vars,
                @NotNull String defaultLabel,
                @NotNull String defaultAction
        ) {
            Objects.requireNonNull(builder, "builder");
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(defaultLabel, "defaultLabel");
            Objects.requireNonNull(defaultAction, "defaultAction");
            Map<String, String> effectiveVars = registry.collectVariables(player, vars);
            ButtonSpec chosen = spec.exitButton != null
                    ? spec.exitButton
                    : defaultButton(defaultLabel, Integer.valueOf(120), defaultAction);
            builder.exitButton(registry.buildButton(chosen, player, effectiveVars, Collections.<InputSpec>emptyList()));
            return builder;
        }

        @Override
        @NotNull
        public DialogSpec render(@NotNull Player player, @Nullable Map<String, String> vars) {
            DialogSpec.Builder builder = toBuilder(player, vars);
            applyConfiguredButtons(builder, player, vars);
            applyExitButton(builder, player, vars, "<#9CA3AF>关闭</#9CA3AF>", "close");
            return builder.build();
        }

        @Override
        @NotNull
        public <T> PagedDialogBuilder<T> toPagedBuilder(
                @NotNull Player player,
                @NotNull List<T> items,
                int page,
                @Nullable Map<String, String> vars
        ) {
            Objects.requireNonNull(player, "player");
            Objects.requireNonNull(items, "items");

            int safePageSize = Math.max(1, spec.pageSize);
            int maxPage = Math.max(1, (int) Math.ceil((double) items.size() / safePageSize));
            int currentPage = Math.max(1, Math.min(page, maxPage));

            Map<String, String> pageExtra = new HashMap<String, String>();
            if (vars != null && !vars.isEmpty()) {
                pageExtra.putAll(vars);
            }
            pageExtra.put("page", Integer.toString(currentPage));
            pageExtra.put("max_page", Integer.toString(maxPage));
            pageExtra.put("total", Integer.toString(items.size()));

            Map<String, String> effectiveVars = registry.collectVariables(player, pageExtra);

            PagedDialogBuilder<T> pb = DialogSpec.paged(
                            registry.formatWithPreparedVars(player, spec.title, effectiveVars),
                            items
                    )
                    .page(currentPage)
                    .pageSize(safePageSize)
                    .columns(spec.columns)
                    .bodyWidth(spec.bodyWidth)
                    .buttonWidth(spec.buttonWidth)
                    .canCloseWithEscape(spec.canCloseWithEscape)
                    .pause(spec.pause)
                    .afterAction(spec.afterAction)
                    .callbackTimeoutSeconds(spec.callbackTimeoutSeconds)
                    .emptyText(registry.formatWithPreparedVars(player, spec.emptyText, effectiveVars))
                    .prevLabel(registry.formatWithPreparedVars(player, nav("prev-label", "<#F3F4F6>◀ 上一页</#F3F4F6>"), effectiveVars))
                    .nextLabel(registry.formatWithPreparedVars(player, nav("next-label", "<#F3F4F6>下一页 ▶</#F3F4F6>"), effectiveVars));

            if (spec.externalTitle != null && !spec.externalTitle.trim().isEmpty()) {
                pb.externalTitle(registry.formatWithPreparedVars(player, spec.externalTitle, effectiveVars));
            }

            String navSound = registry.resolveEffectiveSound(null);
            if (navSound != null) {
                pb.navSound(navSound);
            }

            pb.bodies(registry.buildBodies(spec.bodies, player, effectiveVars));
            pb.extraButtons(registry.buildFilteredButtons(spec.buttons, player, effectiveVars, Collections.<InputSpec>emptyList()));

            if (spec.exitButton != null) {
                pb.exitButton(registry.buildButton(spec.exitButton, player, effectiveVars, Collections.<InputSpec>emptyList()));
            }
            return pb;
        }
    }
}
