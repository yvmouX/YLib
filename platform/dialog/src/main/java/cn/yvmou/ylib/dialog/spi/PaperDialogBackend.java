package cn.yvmou.ylib.dialog.spi;

import cn.yvmou.ylib.dialog.DialogAfterAction;
import cn.yvmou.ylib.dialog.DialogBody;
import cn.yvmou.ylib.dialog.DialogButton;
import cn.yvmou.ylib.dialog.DialogClickHandler;
import cn.yvmou.ylib.dialog.DialogInput;
import cn.yvmou.ylib.dialog.DialogResponse;
import cn.yvmou.ylib.dialog.DialogSpec;
import io.papermc.paper.datacomponent.DataComponentTypes;
import io.papermc.paper.datacomponent.item.CustomModelData;
import io.papermc.paper.dialog.Dialog;
import io.papermc.paper.dialog.DialogResponseView;
import io.papermc.paper.registry.data.dialog.ActionButton;
import io.papermc.paper.registry.data.dialog.DialogBase;
import io.papermc.paper.registry.data.dialog.action.DialogAction;
import io.papermc.paper.registry.data.dialog.action.DialogActionCallback;
import io.papermc.paper.registry.data.dialog.body.ItemDialogBody;
import io.papermc.paper.registry.data.dialog.input.NumberRangeDialogInput;
import io.papermc.paper.registry.data.dialog.input.SingleOptionDialogInput;
import io.papermc.paper.registry.data.dialog.input.TextDialogInput;
import io.papermc.paper.registry.data.dialog.type.DialogType;
import net.kyori.adventure.text.Component;
import net.kyori.adventure.text.event.ClickCallback;
import net.kyori.adventure.text.event.ClickEvent;
import net.kyori.adventure.text.format.TextDecoration;
import net.kyori.adventure.text.minimessage.MiniMessage;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.Location;
import org.bukkit.Material;
import org.bukkit.Sound;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemStack;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

/**
 * Paper / Folia / Canvas 1.21.6–26.3 原生 Dialog 后端实现（Java 21）。
 * <p>
 * 位于 {@code cn.yvmou.ylib.dialog.spi} 同包下，支持 {@link java.util.ServiceLoader} 与 Shadow 重定位后包内类名兜底加载。
 * 切换 Dialog 时绝不提前调用 {@code closeDialog()}，配合 {@code pause=false} + {@code afterAction=NONE} 彻底规避光标重置。
 * </p>
 */
@SuppressWarnings("UnstableApiUsage")
public final class PaperDialogBackend implements DialogBackend {

    private static final MiniMessage MINI_MESSAGE = MiniMessage.miniMessage();
    private static final PlainTextComponentSerializer PLAIN_TEXT = PlainTextComponentSerializer.plainText();
    private static final int ITEM_DESC_MIN_WIDTH = 50;
    private static final int ITEM_DESC_MAX_AUTO_WIDTH = 260;
    private static final int ITEM_DESC_LINE_PADDING = 6;
    private static final Pattern BUKKIT_HEX_PATTERN = Pattern.compile("[&\u00A7][xX](?:[&\u00A7][0-9a-fA-F]){6}");
    private static final Pattern LEGACY_HEX_PATTERN = Pattern.compile("&?\\{#[0-9a-fA-F]{6}\\}|&#[0-9a-fA-F]{6}");
    private static final Pattern LEGACY_COLOR_PATTERN = Pattern.compile("[&\u00A7][0-9a-fA-Fk-oK-OrR]");
    private static final Pattern LINE_BREAK_TAG_PATTERN = Pattern.compile("<(?:br|newline)\\s*/?>", Pattern.CASE_INSENSITIVE);
    private static final Pattern RESIDUAL_TAG_PATTERN = Pattern.compile("</?[a-zA-Z_!#][^>]*>");

    public PaperDialogBackend() {
    }

    @Override
    public boolean isAvailable() {
        try {
            Class.forName("io.papermc.paper.dialog.Dialog", false, PaperDialogBackend.class.getClassLoader());
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    @Override
    public void show(
            @NotNull Player player,
            @NotNull DialogSpec spec,
            @NotNull DialogTextRenderer textRenderer,
            @NotNull Executor callbackRunner
    ) {
        Dialog dialog = buildDialog(spec, textRenderer, callbackRunner);
        // 直接发送新 Dialog，不调用 closeDialog() 避免触发光标回中
        player.showDialog(dialog);
    }

    @Override
    public void close(@NotNull Player player) {
        player.closeDialog();
    }

    @NotNull
    Dialog buildDialog(
            @NotNull DialogSpec spec,
            @NotNull DialogTextRenderer textRenderer,
            @NotNull Executor callbackRunner
    ) {
        DialogBase base = buildBase(spec, textRenderer);
        DialogType type = buildDialogType(spec, textRenderer, callbackRunner);
        return Dialog.create(b -> b.empty().base(base).type(type));
    }

    @NotNull
    DialogBase buildBase(@NotNull DialogSpec spec, @NotNull DialogTextRenderer textRenderer) {
        List<io.papermc.paper.registry.data.dialog.body.DialogBody> bodies =
                buildBodies(spec.bodies(), spec.bodyWidth(), textRenderer);
        List<io.papermc.paper.registry.data.dialog.input.DialogInput> inputs =
                buildInputs(spec.inputs(), textRenderer);

        DialogBase.Builder builder = DialogBase.builder(renderComponent(spec.title(), textRenderer))
                .canCloseWithEscape(spec.canCloseWithEscape())
                .pause(spec.pause())
                .afterAction(toPaperAfterAction(spec.afterAction()))
                .body(bodies)
                .inputs(inputs);

        if (spec.externalTitle() != null && !spec.externalTitle().trim().isEmpty()) {
            builder.externalTitle(renderComponent(spec.externalTitle(), textRenderer));
        }
        return builder.build();
    }

    @NotNull
    DialogType buildDialogType(
            @NotNull DialogSpec spec,
            @NotNull DialogTextRenderer textRenderer,
            @NotNull Executor callbackRunner
    ) {
        ClickCallback.Options opts = callbackOptions(spec.callbackTimeoutSeconds());
        List<DialogInput> inputs = spec.inputs();
        int defaultWidth = spec.buttonWidth();

        return switch (spec.kind()) {
            case NOTICE -> {
                DialogButton act = spec.actionButton() != null
                        ? spec.actionButton()
                        : DialogButton.closeButton("<#9CA3AF>确定</#9CA3AF>", 120);
                yield DialogType.notice(buildButton(act, defaultWidth, inputs, textRenderer, callbackRunner, opts));
            }
            case CONFIRMATION -> {
                DialogButton yes = spec.yesButton() != null
                        ? spec.yesButton()
                        : DialogButton.closeButton("<#52E585>确认</#52E585>", 120);
                DialogButton no = spec.noButton() != null
                        ? spec.noButton()
                        : DialogButton.closeButton("<#9CA3AF>取消</#9CA3AF>", 120);
                yield DialogType.confirmation(
                        buildButton(yes, defaultWidth, inputs, textRenderer, callbackRunner, opts),
                        buildButton(no, defaultWidth, inputs, textRenderer, callbackRunner, opts)
                );
            }
            case MULTI_ACTION -> {
                List<ActionButton> buttons = new ArrayList<>(spec.buttons().size());
                for (DialogButton b : spec.buttons()) {
                    buttons.add(buildButton(b, defaultWidth, inputs, textRenderer, callbackRunner, opts));
                }
                ActionButton exitBtn = spec.exitButton() != null
                        ? buildButton(spec.exitButton(), defaultWidth, inputs, textRenderer, callbackRunner, opts)
                        : null;
                if (buttons.isEmpty()) {
                    ActionButton fallbackNotice = exitBtn != null
                            ? exitBtn
                            : buildButton(DialogButton.closeButton("<#9CA3AF>关闭</#9CA3AF>", 120),
                            defaultWidth, inputs, textRenderer, callbackRunner, opts);
                    yield DialogType.notice(fallbackNotice);
                }
                yield DialogType.multiAction(buttons, exitBtn, Math.max(1, spec.columns()));
            }
        };
    }

    @NotNull
    List<io.papermc.paper.registry.data.dialog.body.DialogBody> buildBodies(
            @NotNull List<DialogBody> specs,
            int defaultWidth,
            @NotNull DialogTextRenderer textRenderer
    ) {
        List<io.papermc.paper.registry.data.dialog.body.DialogBody> out = new ArrayList<>(specs.size());
        for (DialogBody body : specs) {
            if (body.type() == DialogBody.Type.ITEM) {
                ItemStack stack = resolveItemStack(body, textRenderer);
                ItemDialogBody.Builder itemBody = io.papermc.paper.registry.data.dialog.body.DialogBody.item(stack)
                        .showDecorations(body.showDecorations())
                        .showTooltip(body.showTooltip())
                        .width(body.width())
                        .height(body.height());
                if (body.description() != null && !body.description().isEmpty()) {
                    Component descriptionComponent = renderComponent(body.description(), textRenderer);
                    int descriptionWidth = resolveItemDescriptionWidth(body, descriptionComponent, defaultWidth);
                    itemBody.description(io.papermc.paper.registry.data.dialog.body.DialogBody.plainMessage(
                            descriptionComponent,
                            descriptionWidth
                    ));
                }
                out.add(itemBody.build());
            } else {
                String text = body.text();
                if (!text.isEmpty()) {
                    out.add(io.papermc.paper.registry.data.dialog.body.DialogBody.plainMessage(
                            renderComponent(text, textRenderer),
                            body.widthOrDefault(defaultWidth)
                    ));
                }
            }
        }
        return out;
    }

    @NotNull
    List<io.papermc.paper.registry.data.dialog.input.DialogInput> buildInputs(
            @NotNull List<DialogInput> specs,
            @NotNull DialogTextRenderer textRenderer
    ) {
        List<io.papermc.paper.registry.data.dialog.input.DialogInput> out = new ArrayList<>(specs.size());
        for (DialogInput in : specs) {
            Component label = renderComponent(in.label(), textRenderer);
            switch (in.type()) {
                case BOOLEAN -> out.add(io.papermc.paper.registry.data.dialog.input.DialogInput.bool(in.key(), label)
                        .initial(in.initialBool())
                        .onTrue(in.onTrue())
                        .onFalse(in.onFalse())
                        .build());
                case NUMBER_RANGE -> {
                    NumberRangeDialogInput.Builder b =
                            io.papermc.paper.registry.data.dialog.input.DialogInput
                                    .numberRange(in.key(), label, in.min(), in.max())
                                    .width(in.width());
                    if (in.initialFloat() != null) {
                        b.initial(in.initialFloat());
                    }
                    if (in.step() != null && in.step() > 0f) {
                        b.step(in.step());
                    }
                    if (in.labelFormat() != null) {
                        b.labelFormat(in.labelFormat());
                    }
                    out.add(b.build());
                }
                case SINGLE_OPTION -> {
                    List<SingleOptionDialogInput.OptionEntry> entries = new ArrayList<>(in.options().size());
                    for (DialogInput.Option opt : in.options()) {
                        entries.add(SingleOptionDialogInput.OptionEntry.create(
                                opt.id(),
                                renderComponent(opt.display(), textRenderer),
                                opt.initial()
                        ));
                    }
                    if (!entries.isEmpty()) {
                        out.add(io.papermc.paper.registry.data.dialog.input.DialogInput
                                .singleOption(in.key(), label, entries)
                                .width(in.width())
                                .labelVisible(in.labelVisible())
                                .build());
                    }
                }
                case TEXT -> {
                    TextDialogInput.Builder b = io.papermc.paper.registry.data.dialog.input.DialogInput
                            .text(in.key(), label)
                            .width(in.width())
                            .labelVisible(in.labelVisible())
                            .maxLength(in.maxLength());
                    if (in.initialText() != null) {
                        b.initial(in.initialText());
                    }
                    if (in.multilineMaxLines() != null || in.multilineHeight() != null) {
                        b.multiline(TextDialogInput.MultilineOptions.create(
                                in.multilineMaxLines(),
                                in.multilineHeight()
                        ));
                    }
                    out.add(b.build());
                }
            }
        }
        return out;
    }

    @NotNull
    ActionButton buildButton(
            @NotNull DialogButton button,
            int defaultWidth,
            @NotNull List<DialogInput> inputs,
            @NotNull DialogTextRenderer textRenderer,
            @NotNull Executor callbackRunner,
            @NotNull ClickCallback.Options callbackOptions
    ) {
        ActionButton.Builder btn = ActionButton.builder(renderComponent(button.label(), textRenderer))
                .width(button.widthOrDefault(defaultWidth));
        if (button.tooltip() != null && !button.tooltip().trim().isEmpty()) {
            btn.tooltip(renderComponent(button.tooltip(), textRenderer));
        }

        switch (button.actionType()) {
            case NONE -> {
                // 纯展示无动作
            }
            case OPEN_URL -> {
                String url = button.actionValue();
                if (url != null && !url.isEmpty()) {
                    btn.action(DialogAction.staticAction(ClickEvent.openUrl(url)));
                }
            }
            case COPY_TO_CLIPBOARD -> {
                String text = button.actionValue();
                if (text != null) {
                    btn.action(DialogAction.staticAction(ClickEvent.copyToClipboard(text)));
                }
            }
            case CLOSE, CALLBACK -> {
                DialogActionCallback callback = createCallback(button, inputs, callbackRunner);
                if (callback != null) {
                    btn.action(DialogAction.customClick(callback, callbackOptions));
                }
            }
        }
        return btn.build();
    }

    @Nullable
    static DialogActionCallback createCallback(
            @NotNull DialogButton button,
            @NotNull List<DialogInput> inputs,
            @NotNull Executor callbackRunner
    ) {
        String sound = button.sound();
        if (button.actionType() == DialogButton.ActionType.CLOSE) {
            return (view, audience) -> {
                if (audience instanceof Player player) {
                    callbackRunner.execute(() -> {
                        if (!player.isOnline()) {
                            return;
                        }
                        playSoundQuietly(player, sound);
                        player.closeDialog();
                    });
                } else {
                    audience.closeDialog();
                }
            };
        }
        if (button.actionType() == DialogButton.ActionType.CALLBACK) {
            DialogClickHandler handler = button.clickHandler();
            if (handler == null) {
                return null;
            }
            return (view, audience) -> {
                if (!(audience instanceof Player player)) {
                    return;
                }
                DialogResponse response = extractResponse(view, inputs);
                callbackRunner.execute(() -> {
                    if (!player.isOnline()) {
                        return;
                    }
                    playSoundQuietly(player, sound);
                    handler.onClick(player, response);
                });
            };
        }
        return null;
    }

    @NotNull
    static DialogResponse extractResponse(@Nullable DialogResponseView view, @NotNull List<DialogInput> inputs) {
        if (view == null || inputs.isEmpty()) {
            return DialogResponse.empty();
        }
        Map<String, Object> values = new LinkedHashMap<>(inputs.size());
        for (DialogInput input : inputs) {
            String key = input.key();
            switch (input.type()) {
                case BOOLEAN -> {
                    Boolean b = view.getBoolean(key);
                    if (b != null) {
                        values.put(key, b);
                    }
                }
                case NUMBER_RANGE -> {
                    Float f = view.getFloat(key);
                    if (f != null) {
                        values.put(key, f);
                    }
                }
                case TEXT, SINGLE_OPTION -> {
                    String s = view.getText(key);
                    if (s != null) {
                        values.put(key, s);
                    }
                }
            }
        }
        return DialogResponse.of(values);
    }

    static int resolveItemDescriptionWidth(
            @NotNull DialogBody body,
            @NotNull Component renderedDescription,
            int defaultWidth
    ) {
        if (body.descriptionWidth() > 0) {
            return body.descriptionWidth();
        }
        String plain = PLAIN_TEXT.serialize(renderedDescription);
        return estimateCompactDescriptionWidth(plain, defaultWidth);
    }

    static int estimateCompactDescriptionWidth(@Nullable String text, int defaultWidth) {
        int maxWidth = Math.max(ITEM_DESC_MIN_WIDTH, Math.min(ITEM_DESC_MAX_AUTO_WIDTH, defaultWidth));
        if (text == null || text.isEmpty()) {
            return ITEM_DESC_MIN_WIDTH;
        }
        String stripped = stripFormatting(text);
        int maxLineWidth = 0;
        for (String line : stripped.split("\\r?\\n", -1)) {
            int lineWidth = 0;
            for (int i = 0; i < line.length(); ) {
                int cp = line.codePointAt(i);
                lineWidth += estimateCodePointWidth(cp);
                i += Character.charCount(cp);
            }
            if (lineWidth > maxLineWidth) {
                maxLineWidth = lineWidth;
            }
        }
        int estimated = maxLineWidth + ITEM_DESC_LINE_PADDING;
        return Math.max(ITEM_DESC_MIN_WIDTH, Math.min(maxWidth, estimated));
    }

    @NotNull
    private static String stripFormatting(@NotNull String raw) {
        String s = BUKKIT_HEX_PATTERN.matcher(raw).replaceAll("");
        s = LEGACY_HEX_PATTERN.matcher(s).replaceAll("");
        s = LEGACY_COLOR_PATTERN.matcher(s).replaceAll("");
        s = LINE_BREAK_TAG_PATTERN.matcher(s).replaceAll("\n");
        s = RESIDUAL_TAG_PATTERN.matcher(s).replaceAll("");
        return s;
    }

    private static int estimateCodePointWidth(int cp) {
        if (cp == ' ' || cp == '\t') {
            return 3;
        }
        if (cp < 0x20) {
            return 0;
        }
        if (cp <= 0x7E) {
            return 5;
        }
        if (isWideCodePoint(cp)) {
            return 8;
        }
        return 7;
    }

    private static boolean isWideCodePoint(int cp) {
        return cp >= 0x1100 && (
                cp <= 0x115F
                        || (cp >= 0x2E80 && cp <= 0xA4CF && cp != 0x303F)
                        || (cp >= 0xAC00 && cp <= 0xD7A3)
                        || (cp >= 0xF900 && cp <= 0xFAFF)
                        || (cp >= 0xFE10 && cp <= 0xFE19)
                        || (cp >= 0xFE30 && cp <= 0xFE6F)
                        || (cp >= 0xFF00 && cp <= 0xFF60)
                        || (cp >= 0xFFE0 && cp <= 0xFFE6)
                        || (cp >= 0x1F000 && cp <= 0x1FAFF)
                        || (cp >= 0x20000 && cp <= 0x3FFFD)
        );
    }

    @NotNull
    static Component renderComponent(@Nullable String raw, @NotNull DialogTextRenderer textRenderer) {
        if (raw == null || raw.isEmpty()) {
            return Component.empty();
        }
        String normalized = textRenderer.toMiniMessage(raw);
        if (normalized.isEmpty()) {
            return Component.empty();
        }
        try {
            return MINI_MESSAGE.deserialize(normalized);
        } catch (Exception ignored) {
            return Component.text(raw);
        }
    }

    @NotNull
    static Component renderItemComponent(@Nullable String raw, @NotNull DialogTextRenderer textRenderer) {
        return renderComponent(raw, textRenderer)
                .decorationIfAbsent(TextDecoration.ITALIC, TextDecoration.State.FALSE);
    }

    @NotNull
    private static ItemStack resolveItemStack(@NotNull DialogBody body, @NotNull DialogTextRenderer textRenderer) {
        ItemStack direct = body.itemStack();
        if (direct != null) {
            return direct;
        }
        Material mat = body.material() != null ? Material.matchMaterial(body.material()) : null;
        if (mat == null || !mat.isItem()) {
            mat = Material.NAME_TAG;
        }
        ItemStack stack = new ItemStack(mat, Math.max(1, body.amount()));
        if (body.name() != null || !body.lore().isEmpty()) {
            stack.editMeta(meta -> {
                if (body.name() != null) {
                    meta.displayName(renderItemComponent(body.name(), textRenderer));
                }
                if (!body.lore().isEmpty()) {
                    List<Component> loreComps = new ArrayList<>(body.lore().size());
                    for (String line : body.lore()) {
                        loreComps.add(renderItemComponent(line, textRenderer));
                    }
                    meta.lore(loreComps);
                }
            });
        }
        if (body.customModelData() != null) {
            stack.setData(
                    DataComponentTypes.CUSTOM_MODEL_DATA,
                    CustomModelData.customModelData().addFloat(body.customModelData().floatValue()).build()
            );
        }
        return stack;
    }

    @NotNull
    static DialogBase.DialogAfterAction toPaperAfterAction(@NotNull DialogAfterAction action) {
        return switch (action) {
            case CLOSE -> DialogBase.DialogAfterAction.CLOSE;
            case WAIT_FOR_RESPONSE -> DialogBase.DialogAfterAction.WAIT_FOR_RESPONSE;
            case NONE -> DialogBase.DialogAfterAction.NONE;
        };
    }

    @NotNull
    static ClickCallback.Options callbackOptions(int timeoutSeconds) {
        return ClickCallback.Options.builder()
                .uses(ClickCallback.UNLIMITED_USES)
                .lifetime(Duration.ofSeconds(Math.max(1, timeoutSeconds)))
                .build();
    }

    static void playSoundQuietly(@NotNull Player player, @Nullable String soundName) {
        if (soundName == null) {
            return;
        }
        String trimmed = soundName.trim();
        if (trimmed.isEmpty() || "none".equalsIgnoreCase(trimmed) || "off".equalsIgnoreCase(trimmed)) {
            return;
        }
        try {
            Location loc = player.getLocation();
            if (loc == null) {
                return;
            }
            if (trimmed.indexOf(':') >= 0 || trimmed.indexOf('.') >= 0) {
                player.playSound(loc, trimmed, 0.8f, 1.0f);
                return;
            }
            Sound matched = resolveSoundConstant(trimmed);
            if (matched != null) {
                player.playSound(loc, matched, 0.8f, 1.0f);
                return;
            }
            String fallbackKey = trimmed.toLowerCase(Locale.ROOT).replace('_', '.');
            player.playSound(loc, fallbackKey, 0.8f, 1.0f);
        } catch (Throwable ignored) {
        }
    }

    @Nullable
    private static Sound resolveSoundConstant(@NotNull String raw) {
        try {
            java.lang.reflect.Field field = Sound.class.getField(raw.toUpperCase(Locale.ROOT));
            if (java.lang.reflect.Modifier.isStatic(field.getModifiers())) {
                Object value = field.get(null);
                if (value instanceof Sound sound) {
                    return sound;
                }
            }
        } catch (Throwable ignored) {
        }
        return null;
    }
}
