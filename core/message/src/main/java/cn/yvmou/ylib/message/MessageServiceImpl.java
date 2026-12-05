package cn.yvmou.ylib.message;

import cn.yvmou.ylib.logger.Logger;
import cn.yvmou.ylib.text.TextRenderer;
import cn.yvmou.ylib.utils.LegacyCodes;
import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.configuration.file.FileConfiguration;
import org.bukkit.configuration.file.YamlConfiguration;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.io.BufferedOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.lang.reflect.Method;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 多语言消息服务实现。
 * <p>
 * 每个语言维护两份配置：jar 内默认文件（回退与补键来源）与用户文件（优先，默认生成在
 * 插件数据文件夹的 {@code lang/} 子目录，可通过 {@link MessageSettings.Builder#languageFolder(String)} 自定义）。
 * 用户文件缺失键会从 jar 默认补齐（含注释），仅在需要时保存。
 * </p>
 */
public class MessageServiceImpl implements MessageService {

    private static final boolean ADVENTURE_AVAILABLE = detectAdventure();

    private final Plugin plugin;
    private final Logger logger;
    private final MessageSettings settings;

    /** 当前全局语言（已规范为 settings 中声明的写法） */
    private volatile String currentLanguage;

    /** 用户文件（数据文件夹语言目录），按语言代码缓存 */
    private final Map<String, FileConfiguration> userConfigs = new ConcurrentHashMap<String, FileConfiguration>();
    /** jar 内默认文件，按语言代码缓存 */
    private final Map<String, FileConfiguration> defaultConfigs = new ConcurrentHashMap<String, FileConfiguration>();

    public MessageServiceImpl(@NotNull Plugin plugin, @NotNull Logger logger, @NotNull MessageSettings settings) {
        this.plugin = plugin;
        this.logger = logger;
        this.settings = settings;
        this.currentLanguage = settings.getDefaultLanguage();

        for (String code : settings.getAvailableLanguages()) {
            loadLanguage(code);
        }
    }

    @Override
    @NotNull
    public String getLanguage() {
        return currentLanguage;
    }

    @Override
    public boolean setLanguage(@NotNull String languageCode) {
        String canonical = canonicalize(languageCode);
        if (canonical == null) {
            logger.warn("不支持的语言: {}，可用语言: {}", languageCode, settings.getAvailableLanguages());
            return false;
        }
        loadLanguage(canonical);
        this.currentLanguage = canonical;
        return true;
    }

    @Override
    @NotNull
    public List<String> getAvailableLanguages() {
        return settings.getAvailableLanguages();
    }

    @Override
    public boolean has(@NotNull String key) {
        return lookup(currentLanguage, key) != null || lookup(settings.getDefaultLanguage(), key) != null;
    }

    @Override
    @NotNull
    public String raw(@NotNull String key, @NotNull Object... args) {
        return resolveMessage(currentLanguage, key, args);
    }

    @Override
    @NotNull
    public String raw(@NotNull CommandSender sender, @NotNull String key, @NotNull Object... args) {
        return resolveMessage(resolveLanguage(sender), key, args);
    }

    @Override
    @NotNull
    public Component component(@NotNull String key, @NotNull Object... args) {
        return resolveComponent(currentLanguage, key, args);
    }

    @Override
    @NotNull
    public Component component(@NotNull CommandSender sender, @NotNull String key, @NotNull Object... args) {
        return resolveComponent(resolveLanguage(sender), key, args);
    }

    @Override
    public void sendComponent(@NotNull CommandSender sender, @NotNull Component component) {
        if (ADVENTURE_AVAILABLE && AdventureSupport.trySendComponent(sender, component)) {
            return;
        }
        sender.sendMessage(AdventureSupport.serializeLegacy(component));
    }

    @Override
    public void sendActionBar(@NotNull Player player, @NotNull String key, @NotNull Object... args) {
        String lang = resolveLanguage(player);
        String rawTemplate = lookupRaw(lang, key);
        if (rawTemplate != null && isBlank(rawTemplate)) {
            return;
        }
        if (ADVENTURE_AVAILABLE && rawTemplate != null) {
            if (AdventureSupport.sendActionBar(player, rawTemplate, args)) {
                return;
            }
            sendLegacyActionBar(player, AdventureSupport.renderTemplateLegacy(rawTemplate, args));
            return;
        }
        String message = rawTemplate != null ? MessageFormatter.format(colorize(rawTemplate), args) : missingMessage(key);
        sendLegacyActionBar(player, message);
    }

    @Override
    public void sendActionBarRaw(@NotNull Player player, @NotNull String message) {
        if (isBlank(message)) {
            return;
        }
        if (ADVENTURE_AVAILABLE) {
            if (AdventureSupport.sendActionBar(player, message)) {
                return;
            }
            sendLegacyActionBar(player, AdventureSupport.renderTemplateLegacy(message));
            return;
        }
        sendLegacyActionBar(player, colorize(message));
    }

    @Override
    public void sendTitle(
            @NotNull Player player,
            @Nullable String titleKey,
            @Nullable String subtitleKey,
            int fadeInTicks,
            int stayTicks,
            int fadeOutTicks,
            @NotNull Object... args
    ) {
        String lang = resolveLanguage(player);
        String titleRaw = isBlank(titleKey) ? null : resolveRawOrMissing(lang, titleKey);
        String subRaw = isBlank(subtitleKey) ? null : resolveRawOrMissing(lang, subtitleKey);

        boolean hasTitle = !isBlank(titleRaw);
        boolean hasSubtitle = !isBlank(subRaw);
        if (!hasTitle && !hasSubtitle) {
            return;
        }

        if (ADVENTURE_AVAILABLE) {
            if (AdventureSupport.sendTitle(player, hasTitle ? titleRaw : null, hasSubtitle ? subRaw : null,
                    fadeInTicks, stayTicks, fadeOutTicks, args)) {
                return;
            }
            String legacyTitle = hasTitle ? AdventureSupport.renderTemplateLegacy(titleRaw, args) : "";
            String legacySub = hasSubtitle ? AdventureSupport.renderTemplateLegacy(subRaw, args) : "";
            player.sendTitle(legacyTitle, legacySub, fadeInTicks, stayTicks, fadeOutTicks);
            return;
        }
        String legacyTitle = hasTitle ? MessageFormatter.format(colorize(titleRaw), args) : "";
        String legacySub = hasSubtitle ? MessageFormatter.format(colorize(subRaw), args) : "";
        player.sendTitle(legacyTitle, legacySub, fadeInTicks, stayTicks, fadeOutTicks);
    }

    @Override
    public void sendTitleRaw(
            @NotNull Player player,
            @Nullable String title,
            @Nullable String subtitle,
            int fadeInTicks,
            int stayTicks,
            int fadeOutTicks
    ) {
        boolean hasTitle = !isBlank(title);
        boolean hasSubtitle = !isBlank(subtitle);
        if (!hasTitle && !hasSubtitle) {
            return;
        }
        if (ADVENTURE_AVAILABLE) {
            if (AdventureSupport.sendTitle(player, hasTitle ? title : null, hasSubtitle ? subtitle : null,
                    fadeInTicks, stayTicks, fadeOutTicks)) {
                return;
            }
            String legacyTitle = hasTitle ? AdventureSupport.renderTemplateLegacy(title) : "";
            String legacySub = hasSubtitle ? AdventureSupport.renderTemplateLegacy(subtitle) : "";
            player.sendTitle(legacyTitle, legacySub, fadeInTicks, stayTicks, fadeOutTicks);
            return;
        }
        String legacyTitle = hasTitle ? colorize(title) : "";
        String legacySub = hasSubtitle ? colorize(subtitle) : "";
        player.sendTitle(legacyTitle, legacySub, fadeInTicks, stayTicks, fadeOutTicks);
    }

    @Override
    public void send(@NotNull CommandSender sender, @NotNull String key, @NotNull Object... args) {
        String lang = resolveLanguage(sender);
        String bodyRaw = lookupRaw(lang, key);
        if (bodyRaw != null && isBlank(bodyRaw)) {
            return;
        }
        String resolvedRaw = bodyRaw != null ? bodyRaw : missingMessage(key);
        if (ADVENTURE_AVAILABLE && AdventureSupport.supportsSendComponent(sender)) {
            String prefixRaw = settings.getPrefixKey() == null ? null : lookupRaw(lang, settings.getPrefixKey());
            if (AdventureSupport.sendPrefixed(sender, prefixRaw, resolvedRaw, args)) {
                return;
            }
        }
        String message = bodyRaw != null ? MessageFormatter.format(colorize(bodyRaw), args) : resolvedRaw;
        String prefix = settings.getPrefixKey() == null ? "" : lookupOrEmpty(lang, settings.getPrefixKey());
        sender.sendMessage(prefix + message);
    }

    @Override
    public void sendRaw(@NotNull CommandSender sender, @NotNull String message) {
        if (isBlank(message)) {
            return;
        }
        String lang = resolveLanguage(sender);
        if (ADVENTURE_AVAILABLE && AdventureSupport.supportsSendComponent(sender)) {
            String prefixRaw = settings.getPrefixKey() == null ? null : lookupRaw(lang, settings.getPrefixKey());
            if (AdventureSupport.sendPrefixed(sender, prefixRaw, message)) {
                return;
            }
        }
        String prefix = settings.getPrefixKey() == null ? "" : lookupOrEmpty(lang, settings.getPrefixKey());
        sender.sendMessage(prefix + colorize(message));
    }

    @Override
    @NotNull
    public String prefix() {
        return settings.getPrefixKey() == null ? "" : lookupOrEmpty(currentLanguage, settings.getPrefixKey());
    }

    @Override
    @NotNull
    public String getMinecraftLanguageCode(@NotNull String languageCode) {
        String mapped = settings.getMinecraftLanguageCodes().get(languageCode);
        if (mapped != null) {
            return mapped;
        }
        return languageCode.toLowerCase().replace('-', '_');
    }

    @Override
    public void reload() {
        userConfigs.clear();
        defaultConfigs.clear();
        for (String code : settings.getAvailableLanguages()) {
            loadLanguage(code);
        }
    }

    /*
       ┌─────────────────────────────────────────────────────────────────┐
       │  私有方法 | Private Methods
       └─────────────────────────────────────────────────────────────────┘
     */

    private void loadLanguage(@NotNull String code) {
        if (userConfigs.containsKey(code)) {
            return;
        }
        String fileName = String.format(settings.getFilePattern(), code);
        File directory = languageDirectory();
        File file = new File(directory, fileName);

        FileConfiguration defaultConfig = loadJarDefault(fileName);
        defaultConfigs.put(code, defaultConfig);

        if (!file.exists()) {
            try (InputStream resource = openJarDefault(fileName)) {
                if (resource == null) {
                    logger.warn("语言文件 {} 在 jar 内不存在，跳过加载语言 {}", fileName, code);
                    return;
                }
                writeTo(resource, file);
                logger.info("已生成语言文件: {}", file.getPath());
            } catch (IOException e) {
                logger.warn("生成语言文件失败 {}: {}", file.getPath(), e.getMessage());
            }
        }

        FileConfiguration userConfig = YamlConfiguration.loadConfiguration(file);
        boolean needsSave = false;
        for (String key : defaultConfig.getKeys(true)) {
            if (defaultConfig.isConfigurationSection(key)) {
                continue;
            }
            if (!userConfig.contains(key)) {
                userConfig.set(key, defaultConfig.get(key));
                copyComment(defaultConfig, userConfig, key);
                needsSave = true;
            }
        }
        if (needsSave) {
            try {
                userConfig.save(file);
                logger.info("已补齐语言文件缺失键: {}", file.getPath());
            } catch (IOException e) {
                logger.warn("保存语言文件失败 {}: {}", file.getPath(), e.getMessage());
            }
        }
        userConfigs.put(code, userConfig);
    }

    @NotNull
    private File languageDirectory() {
        String folder = settings.getLanguageFolder();
        if (folder == null || folder.isEmpty()) {
            return plugin.getDataFolder();
        }
        File dir = new File(folder);
        return dir.isAbsolute() ? dir : new File(plugin.getDataFolder(), folder);
    }

    @NotNull
    private FileConfiguration loadJarDefault(@NotNull String fileName) {
        try (InputStream resource = openJarDefault(fileName)) {
            if (resource == null) {
                return new YamlConfiguration();
            }
            return YamlConfiguration.loadConfiguration(new InputStreamReader(resource, StandardCharsets.UTF_8));
        } catch (IOException e) {
            logger.warn("读取 jar 默认语言文件失败 {}: {}", fileName, e.getMessage());
            return new YamlConfiguration();
        }
    }

    @Nullable
    private InputStream openJarDefault(@NotNull String fileName) {
        String folder = settings.getLanguageFolder();
        if (folder != null && !folder.isEmpty()) {
            File dir = new File(folder);
            if (!dir.isAbsolute()) {
                String mirror = folder.replace('\\', '/') + "/" + fileName;
                InputStream resource = plugin.getResource(mirror);
                if (resource != null) {
                    return resource;
                }
            }
        }
        return plugin.getResource(fileName);
    }

    private void writeTo(@NotNull InputStream in, @NotNull File target) throws IOException {
        File parent = target.getParentFile();
        if (parent != null && !parent.isDirectory() && !parent.mkdirs()) {
            throw new IOException("无法创建目录: " + parent);
        }
        try (BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
            byte[] buffer = new byte[8192];
            int read;
            while ((read = in.read(buffer)) != -1) {
                out.write(buffer, 0, read);
            }
        }
    }

    @Nullable
    private String canonicalize(@NotNull String languageCode) {
        for (String code : settings.getAvailableLanguages()) {
            if (code.equalsIgnoreCase(languageCode)) {
                return code;
            }
        }
        return null;
    }

    @NotNull
    private String resolveLanguage(@NotNull CommandSender sender) {
        if (!settings.isUseClientLocale() || !(sender instanceof Player)) {
            return currentLanguage;
        }
        String locale = ((Player) sender).getLocale();
        if (locale == null || locale.isEmpty()) {
            return currentLanguage;
        }
        String normalized = locale.replace('-', '_');

        String exact = canonicalize(normalized);
        if (exact != null) {
            return exact;
        }
        int underscore = normalized.indexOf('_');
        if (underscore > 0) {
            String languagePart = canonicalize(normalized.substring(0, underscore));
            if (languagePart != null) {
                return languagePart;
            }
        }
        return currentLanguage;
    }

    @Nullable
    private String lookup(@NotNull String lang, @NotNull String key) {
        FileConfiguration user = userConfigs.get(lang);
        if (user != null && user.contains(key)) {
            return user.getString(key);
        }
        FileConfiguration def = defaultConfigs.get(lang);
        if (def != null && def.contains(key)) {
            return def.getString(key);
        }
        return null;
    }

    @Nullable
    private String lookupRaw(@NotNull String lang, @NotNull String key) {
        String message = lookup(lang, key);
        if (message == null && !lang.equals(settings.getDefaultLanguage())) {
            message = lookup(settings.getDefaultLanguage(), key);
        }
        return message;
    }

    @NotNull
    private String resolveMessage(@NotNull String lang, @NotNull String key, @NotNull Object... args) {
        String message = lookupRaw(lang, key);
        if (message == null) {
            return missingMessage(key);
        }
        return MessageFormatter.format(colorize(message), args);
    }

    @NotNull
    private String resolveRawOrMissing(@NotNull String lang, @NotNull String key) {
        String message = lookupRaw(lang, key);
        return message != null ? message : missingMessage(key);
    }

    @NotNull
    private Component resolveComponent(@NotNull String lang, @NotNull String key, @NotNull Object... args) {
        String message = lookupRaw(lang, key);
        if (message == null) {
            return AdventureSupport.plain(missingMessage(key));
        }
        return AdventureSupport.parseTemplate(message, args);
    }

    @NotNull
    private String missingMessage(@NotNull String key) {
        logger.warn("缺少语言键: {}", key);
        return "Missing message: " + key;
    }

    private static boolean isBlank(@Nullable String text) {
        return text == null || text.trim().isEmpty();
    }

    @NotNull
    private String lookupOrEmpty(@NotNull String lang, @NotNull String key) {
        String message = lookupRaw(lang, key);
        return message != null ? colorize(message) : "";
    }

    @NotNull
    private String colorize(@NotNull String message) {
        try {
            return TextRenderer.render(message);
        } catch (NoClassDefFoundError noAdventure) {
            String rendered = LegacyCodes.toSection(message);
            return rendered == null ? "" : rendered;
        }
    }

    private static void sendLegacyActionBar(@NotNull Player player, @NotNull String legacy) {
        try {
            Player.Spigot spigot = player.spigot();
            if (spigot != null) {
                spigot.sendMessage(
                        net.md_5.bungee.api.ChatMessageType.ACTION_BAR,
                        net.md_5.bungee.api.chat.TextComponent.fromLegacyText(legacy)
                );
                return;
            }
        } catch (Throwable ignored) {
        }
        player.sendMessage(legacy);
    }

    private void copyComment(@NotNull FileConfiguration from, @NotNull FileConfiguration to, @NotNull String key) {
        try {
            Object comments = from.getClass().getMethod("getComments", String.class).invoke(from, key);
            if (comments instanceof List && !((List<?>) comments).isEmpty()) {
                to.getClass().getMethod("setComments", String.class, List.class).invoke(to, key, comments);
            }
        } catch (Exception ignored) {
        }
    }

    private static boolean detectAdventure() {
        try {
            Class.forName("net.kyori.adventure.text.Component");
            Class.forName("net.kyori.adventure.text.minimessage.MiniMessage");
            return true;
        } catch (Throwable missing) {
            return false;
        }
    }

    /**
     * 懒加载的 Adventure 富文本与 Paper Audience 反射桥接（纯 Spigot 无 Adventure 时永不加载）。
     */
    static final class AdventureSupport {

        private static final net.kyori.adventure.text.minimessage.MiniMessage MINI =
                net.kyori.adventure.text.minimessage.MiniMessage.miniMessage();
        private static final net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer LEGACY =
                net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.builder()
                        .character(net.kyori.adventure.text.serializer.legacy.LegacyComponentSerializer.SECTION_CHAR)
                        .hexColors()
                        .useUnusualXRepeatedCharacterHexFormat()
                        .build();
        private static final net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer PLAIN =
                net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer.plainText();

        private static final Map<Class<?>, Object> SEND_COMPONENT_CACHE = new ConcurrentHashMap<Class<?>, Object>();
        private static final Map<Class<?>, Object> ACTION_BAR_CACHE = new ConcurrentHashMap<Class<?>, Object>();
        private static final Map<Class<?>, Object> SHOW_TITLE_CACHE = new ConcurrentHashMap<Class<?>, Object>();
        private static final Object MISSING_METHOD = new Object();

        private AdventureSupport() {
        }

        @NotNull
        static Component plain(@NotNull String text) {
            return Component.text(text).decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
        }

        @NotNull
        static String renderTemplateLegacy(@NotNull String rawTemplate, @NotNull Object... args) {
            return serializeLegacy(parseTemplate(rawTemplate, args));
        }

        static boolean sendPrefixed(
                @NotNull CommandSender sender,
                @Nullable String prefixRaw,
                @NotNull String bodyRaw,
                @NotNull Object... args
        ) {
            Component body = parseTemplate(bodyRaw, args);
            Component full = (prefixRaw == null || prefixRaw.isEmpty())
                    ? body
                    : Component.empty().append(parseTemplate(prefixRaw)).append(body);
            return trySendComponent(sender, full);
        }

        static boolean sendActionBar(@NotNull Player player, @NotNull String rawTemplate, @NotNull Object... args) {
            return trySendActionBar(player, parseTemplate(rawTemplate, args));
        }

        static boolean sendTitle(
                @NotNull Player player,
                @Nullable String titleRaw,
                @Nullable String subtitleRaw,
                int fadeInTicks,
                int stayTicks,
                int fadeOutTicks,
                @NotNull Object... args
        ) {
            Component titleComp = titleRaw == null ? Component.empty() : parseTemplate(titleRaw, args);
            Component subComp = subtitleRaw == null ? Component.empty() : parseTemplate(subtitleRaw, args);
            return trySendTitle(player, titleComp, subComp, fadeInTicks, stayTicks, fadeOutTicks);
        }

        @NotNull
        static Component parseTemplate(@NotNull String rawTemplate, @NotNull Object... args) {
            if (rawTemplate.isEmpty()) {
                return Component.empty();
            }
            if (args == null || args.length == 0) {
                return TextRenderer.parse(rawTemplate);
            }
            String normalized = TextRenderer.normalize(rawTemplate);
            net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.Builder resolverBuilder =
                    net.kyori.adventure.text.minimessage.tag.resolver.TagResolver.builder();
            boolean[] bound = new boolean[args.length];
            StringBuilder processed = new StringBuilder(normalized.length() + 32);

            boolean inTag = false;
            char quoteChar = 0;
            int len = normalized.length();
            int i = 0;

            while (i < len) {
                char c = normalized.charAt(i);
                if (inTag && quoteChar != 0 && c == '\\' && i + 1 < len) {
                    processed.append(c).append(normalized.charAt(i + 1));
                    i += 2;
                    continue;
                }
                if (c == '{') {
                    int end = i + 1;
                    while (end < len && isDigit(normalized.charAt(end))) {
                        end++;
                    }
                    if (end > i + 1 && end < len && normalized.charAt(end) == '}') {
                        int argIndex = parseIndex(normalized, i + 1, end);
                        if (argIndex >= 0 && argIndex < args.length) {
                            Object arg = args[argIndex];
                            if (inTag) {
                                String literal = arg instanceof Component
                                        ? PLAIN.serialize((Component) arg)
                                        : String.valueOf(arg);
                                processed.append(escapeTagValue(literal, quoteChar));
                            } else {
                                String tagName = "ylib_arg_" + argIndex;
                                processed.append('<').append(tagName).append('>');
                                if (!bound[argIndex]) {
                                    bound[argIndex] = true;
                                    if (arg instanceof Component) {
                                        resolverBuilder.resolver(
                                                net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component(tagName, (Component) arg));
                                    } else {
                                        String text = String.valueOf(arg);
                                        if (text.indexOf('\u00A7') >= 0) {
                                            resolverBuilder.resolver(
                                                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.component(tagName, LEGACY.deserialize(text)));
                                        } else {
                                            resolverBuilder.resolver(
                                                    net.kyori.adventure.text.minimessage.tag.resolver.Placeholder.unparsed(tagName, text));
                                        }
                                    }
                                }
                            }
                        }
                        i = end + 1;
                        continue;
                    }
                }
                if (inTag) {
                    if (quoteChar != 0) {
                        if (c == quoteChar) {
                            quoteChar = 0;
                        }
                    } else if (c == '\'' || c == '"') {
                        quoteChar = c;
                    } else if (c == '>') {
                        inTag = false;
                    }
                } else if (c == '<' && i + 1 < len && normalized.charAt(i + 1) != ' ') {
                    inTag = true;
                }
                processed.append(c);
                i++;
            }

            try {
                return MINI.deserialize(processed.toString(), resolverBuilder.build())
                        .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
            } catch (Exception ignored) {
                return Component.text(MessageFormatter.format(rawTemplate, args))
                        .decoration(net.kyori.adventure.text.format.TextDecoration.ITALIC, false);
            }
        }

        @NotNull
        static String serializeLegacy(@NotNull Component component) {
            return LEGACY.serialize(component);
        }

        static boolean supportsSendComponent(@NotNull CommandSender sender) {
            return resolveMethod(SEND_COMPONENT_CACHE, sender.getClass(), "sendMessage", Component.class) != null;
        }

        static boolean trySendComponent(@NotNull CommandSender sender, @NotNull Component component) {
            Method method = resolveMethod(SEND_COMPONENT_CACHE, sender.getClass(), "sendMessage", Component.class);
            if (method == null) {
                return false;
            }
            try {
                method.invoke(sender, component);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        static boolean trySendActionBar(@NotNull Player player, @NotNull Component component) {
            Method method = resolveMethod(ACTION_BAR_CACHE, player.getClass(), "sendActionBar", Component.class);
            if (method == null) {
                return false;
            }
            try {
                method.invoke(player, component);
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        static boolean trySendTitle(
                @NotNull Player player,
                @NotNull Component title,
                @NotNull Component subtitle,
                int fadeInTicks,
                int stayTicks,
                int fadeOutTicks
        ) {
            Method method = resolveMethod(SHOW_TITLE_CACHE, player.getClass(), "showTitle", net.kyori.adventure.title.Title.class);
            if (method == null) {
                return false;
            }
            try {
                net.kyori.adventure.title.Title.Times times = net.kyori.adventure.title.Title.Times.times(
                        Duration.ofMillis(Math.max(0L, fadeInTicks) * 50L),
                        Duration.ofMillis(Math.max(0L, stayTicks) * 50L),
                        Duration.ofMillis(Math.max(0L, fadeOutTicks) * 50L)
                );
                method.invoke(player, net.kyori.adventure.title.Title.title(title, subtitle, times));
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        @Nullable
        private static Method resolveMethod(
                @NotNull Map<Class<?>, Object> cache,
                @NotNull Class<?> targetClass,
                @NotNull String name,
                @NotNull Class<?> paramType
        ) {
            Object cached = cache.get(targetClass);
            if (cached != null) {
                return cached == MISSING_METHOD ? null : (Method) cached;
            }
            try {
                Method method = targetClass.getMethod(name, paramType);
                cache.put(targetClass, method);
                return method;
            } catch (NoSuchMethodException ignored) {
                cache.put(targetClass, MISSING_METHOD);
                return null;
            }
        }

        private static String escapeTagValue(@NotNull String raw, char quoteChar) {
            StringBuilder out = new StringBuilder(raw.length() + 4);
            for (int i = 0; i < raw.length(); i++) {
                char c = raw.charAt(i);
                if (c == '\\') {
                    out.append("\\\\");
                } else if (quoteChar != 0 && c == quoteChar) {
                    out.append('\\').append(c);
                } else if (quoteChar == 0 && (c == '>' || c == ':')) {
                    out.append('\\').append(c);
                } else {
                    out.append(c);
                }
            }
            return out.toString();
        }

        private static int parseIndex(@NotNull String message, int from, int to) {
            if (to - from > 9) {
                return -1;
            }
            int value = 0;
            for (int i = from; i < to; i++) {
                value = value * 10 + (message.charAt(i) - '0');
            }
            return value;
        }

        private static boolean isDigit(char c) {
            return c >= '0' && c <= '9';
        }
    }
}
