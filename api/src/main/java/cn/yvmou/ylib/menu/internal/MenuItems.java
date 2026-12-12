package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.spi.MenuTextRenderer;
import cn.yvmou.ylib.utils.LegacyCodes;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Bukkit;
import org.bukkit.Color;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.OfflinePlayer;
import org.bukkit.enchantments.Enchantment;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.Damageable;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.inventory.meta.LeatherArmorMeta;
import org.bukkit.inventory.meta.MapMeta;
import org.bukkit.inventory.meta.PotionMeta;
import org.bukkit.inventory.meta.SkullMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;
import org.bukkit.potion.PotionData;
import org.bukkit.potion.PotionType;

import java.lang.reflect.Constructor;
import java.lang.reflect.Field;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.Base64;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.UUID;

/**
 * 把「文本 + 成品物品 + 富属性」写进 {@link ItemStack} 的统一实现。
 * <p>
 * 所有高版本 Bukkit / Paper API（Adventure {@code displayName(Component)} / {@code lore(List)}、
 * {@code setItemModel}、{@code setHideTooltip}、{@code setEnchantmentGlintOverride}、
 * {@code SkullMeta#setOwnerProfile} / {@code PlayerTextures}、{@code PotionMeta#setBasePotionType}）
 * 均在类加载期一次性反射探测并平滑降级，零直接 Adventure 字节码依赖，纯 Spigot 零 {@code NoClassDefFoundError}。
 */
public final class MenuItems {

    // ---------- 一次性反射探测（类加载期执行） ----------

    private static final Class<?> COMPONENT_CLASS = findClass("net.kyori.adventure.text.Component");
    private static final Method SET_COMPONENT_NAME = COMPONENT_CLASS == null
            ? null : findMethod(ItemMeta.class, "displayName", COMPONENT_CLASS);
    private static final Method SET_COMPONENT_LORE = COMPONENT_CLASS == null
            ? null : findMethod(ItemMeta.class, "lore", List.class);
    private static final Method SET_STRING_NAME = findMethod(ItemMeta.class, "setDisplayName", String.class);
    private static final Method SET_STRING_LORE = findMethod(ItemMeta.class, "setLore", List.class);

    /** 1.21.4+: {@code ItemMeta#setItemModel(NamespacedKey)} */
    private static final Method SET_ITEM_MODEL = findMethod(ItemMeta.class, "setItemModel", NamespacedKey.class);
    /** 1.20.5+: {@code ItemMeta#setHideTooltip(boolean)} */
    private static final Method SET_HIDE_TOOLTIP = findMethod(ItemMeta.class, "setHideTooltip", boolean.class);
    /** 1.20.5+: {@code ItemMeta#setEnchantmentGlintOverride(Boolean)} */
    private static final Method SET_GLINT_OVERRIDE =
            findMethod(ItemMeta.class, "setEnchantmentGlintOverride", Boolean.class);
    /** 1.20.5+: {@code ItemMeta#getEnchantmentGlintOverride()} */
    private static final Method GET_GLINT_OVERRIDE =
            findMethod(ItemMeta.class, "getEnchantmentGlintOverride");
    /** 1.20.5+: {@code ItemMeta#hasEnchantmentGlintOverride()} */
    private static final Method HAS_GLINT_OVERRIDE =
            findMethod(ItemMeta.class, "hasEnchantmentGlintOverride");

    /** 1.18.1+: {@code org.bukkit.profile.PlayerProfile} / {@code PlayerTextures} */
    private static final Class<?> PLAYER_PROFILE_CLASS = findClass("org.bukkit.profile.PlayerProfile");
    private static final Class<?> PLAYER_TEXTURES_CLASS = findClass("org.bukkit.profile.PlayerTextures");
    private static final Method CREATE_PROFILE_UUID =
            findMethod(Bukkit.class, "createPlayerProfile", UUID.class);
    private static final Method CREATE_PROFILE_UUID_NAME =
            findMethod(Bukkit.class, "createPlayerProfile", UUID.class, String.class);
    private static final Method CREATE_PROFILE_NAME =
            findMethod(Bukkit.class, "createPlayerProfile", String.class);
    private static final Method SET_OWNER_PROFILE = PLAYER_PROFILE_CLASS == null
            ? null : findMethod(SkullMeta.class, "setOwnerProfile", PLAYER_PROFILE_CLASS);
    private static final Method GET_OWNER_PROFILE = findMethod(SkullMeta.class, "getOwnerProfile");
    private static final Method PROFILE_GET_NAME = PLAYER_PROFILE_CLASS == null
            ? null : findMethod(PLAYER_PROFILE_CLASS, "getName");
    private static final Method PROFILE_GET_TEXTURES = PLAYER_PROFILE_CLASS == null
            ? null : findMethod(PLAYER_PROFILE_CLASS, "getTextures");
    private static final Method PROFILE_SET_TEXTURES = (PLAYER_PROFILE_CLASS == null || PLAYER_TEXTURES_CLASS == null)
            ? null : findMethod(PLAYER_PROFILE_CLASS, "setTextures", PLAYER_TEXTURES_CLASS);
    private static final Method TEXTURES_SET_SKIN = PLAYER_TEXTURES_CLASS == null
            ? null : findMethod(PLAYER_TEXTURES_CLASS, "setSkin", URL.class);
    private static final Method TEXTURES_GET_SKIN = PLAYER_TEXTURES_CLASS == null
            ? null : findMethod(PLAYER_TEXTURES_CLASS, "getSkin");

    /** 旧版 Spigot 回退：{@code com.mojang.authlib.GameProfile} / {@code Property} */
    private static final Class<?> GAME_PROFILE_CLASS = findClass("com.mojang.authlib.GameProfile");
    private static final Class<?> AUTH_PROPERTY_CLASS = findClass("com.mojang.authlib.properties.Property");

    /** 1.20.2+: {@code PotionMeta#setBasePotionType(PotionType)} */
    private static final Method SET_BASE_POTION_TYPE =
            findMethod(PotionMeta.class, "setBasePotionType", PotionType.class);

    private MenuItems() {
    }

    // ---------- 保留 3 参公开静态签名（零破坏 + 兼容全部既有静态 mock 单测） ----------

    /**
     * 按名字与 lore 构造一个物品（使用默认文本渲染器）。
     */
    public static ItemStack render(Material material, String name, List<String> lore) {
        return render(material, name, lore, null, null);
    }

    /**
     * 按名字与 lore 构造一个物品（支持指定玩家与自定义 {@link MenuTextRenderer}）。
     */
    public static ItemStack render(Material material, String name, List<String> lore,
                                   Player viewer, MenuTextRenderer renderer) {
        ItemStack stack = new ItemStack(material == null ? Material.PAPER : material);
        ItemMeta meta = safeGetMeta(stack);
        if (meta == null) {
            return stack;
        }
        MenuTextRenderer active = renderer != null ? renderer : MenuSpiRegistry.textRenderer(null);
        if (name != null) {
            applyName(meta, name, viewer, active);
        }
        if (lore != null && !lore.isEmpty()) {
            applyLore(meta, split(lore), viewer, active);
        }
        safeSetMeta(stack, meta);
        return stack;
    }

    /**
     * 在成品物品克隆体上覆盖显示名与 lore（为 {@code null} 的部分保持原样；使用默认文本渲染器）。
     */
    public static ItemStack decorate(ItemStack source, String name, List<String> lore) {
        return decorate(source, name, lore, null, null);
    }

    /**
     * 在成品物品克隆体上覆盖显示名与 lore（支持指定玩家与自定义 {@link MenuTextRenderer}）。
     */
    public static ItemStack decorate(ItemStack source, String name, List<String> lore,
                                     Player viewer, MenuTextRenderer renderer) {
        ItemStack copy = source == null ? new ItemStack(Material.PAPER) : source.clone();
        if (name == null && (lore == null || lore.isEmpty())) {
            return copy;
        }
        ItemMeta meta = safeGetMeta(copy);
        if (meta == null) {
            return copy;
        }
        MenuTextRenderer active = renderer != null ? renderer : MenuSpiRegistry.textRenderer(null);
        if (name != null) {
            applyName(meta, name, viewer, active);
        }
        if (lore != null && !lore.isEmpty()) {
            applyLore(meta, split(lore), viewer, active);
        }
        safeSetMeta(copy, meta);
        return copy;
    }

    /**
     * 给一个成品物品套上附魔光效，返回**克隆**，不改原物品。
     * 1.20.5+ 优先使用 {@code setEnchantmentGlintOverride(true)}，旧版本回退至耐久附魔 + {@link ItemFlag#HIDE_ENCHANTS}。
     */
    public static ItemStack glow(ItemStack source) {
        ItemStack copy = source == null ? new ItemStack(Material.PAPER) : source.clone();
        ItemMeta meta = safeGetMeta(copy);
        if (meta == null) {
            return copy;
        }
        if (SET_GLINT_OVERRIDE != null && invokeQuiet(meta, SET_GLINT_OVERRIDE, Boolean.TRUE)) {
            safeSetMeta(copy, meta);
            return copy;
        }
        Enchantment glint = Enchantment.getByKey(NamespacedKey.minecraft("unbreaking"));
        if (glint == null) {
            return copy;
        }
        meta.addEnchant(glint, 1, true);
        meta.addItemFlags(ItemFlag.HIDE_ENCHANTS);
        safeSetMeta(copy, meta);
        return copy;
    }

    /** 判断物品是否带有附魔光效（兼容 1.20.5+ glint override 与旧版耐久附魔）。 */
    public static boolean isGlowing(ItemStack stack) {
        if (stack == null) {
            return false;
        }
        if (GET_GLINT_OVERRIDE != null && stack.hasItemMeta()) {
            ItemMeta meta = safeGetMeta(stack);
            if (meta != null) {
                try {
                    if (HAS_GLINT_OVERRIDE == null || Boolean.TRUE.equals(HAS_GLINT_OVERRIDE.invoke(meta))) {
                        Object value = GET_GLINT_OVERRIDE.invoke(meta);
                        if (Boolean.TRUE.equals(value)) {
                            return true;
                        }
                    }
                } catch (Throwable ignored) {
                }
            }
        }
        Enchantment glint = Enchantment.getByKey(NamespacedKey.minecraft("unbreaking"));
        return glint != null && stack.getEnchantmentLevel(glint) > 0;
    }

    // ---------- Menu v2 富属性写入与原生头颅解析 ----------

    /**
     * 将 {@link Items} 中声明的富属性原地写入目标 {@link ItemStack} 的 {@link ItemMeta}。
     * 高版本特性（{@code itemModel} / {@code hideTooltip} / 显式关闭 {@code glow}）不可用时平滑跳过。
     */
    public static void applyExtraMeta(ItemStack stack, Items spec, MenuContext ctx, Plugin plugin) {
        applyExtraMeta(stack, spec, ctx, plugin, false);
    }

    /**
     * 将 {@link Items} 中声明的富属性原地写入目标 {@link ItemStack} 的 {@link ItemMeta}。
     *
     * @param skipSkull 为 {@code true} 时跳过头颅皮肤写入（避免头颅已由 {@link #resolveHead} 构造后重复应用）
     */
    public static void applyExtraMeta(ItemStack stack, Items spec, MenuContext ctx, Plugin plugin, boolean skipSkull) {
        if (stack == null || spec == null) {
            return;
        }
        ItemMeta meta = safeGetMeta(stack);
        if (meta == null) {
            return;
        }
        boolean changed = false;

        if (spec.customModelData() != null) {
            meta.setCustomModelData(spec.customModelData());
            changed = true;
        }

        if (!StringUtil.isBlank(spec.itemModel()) && SET_ITEM_MODEL != null) {
            String expandedModel = expandIfNeeded(spec.itemModel(), ctx);
            NamespacedKey modelKey = parseNamespacedKey(expandedModel, plugin);
            if (modelKey != null && invokeQuiet(meta, SET_ITEM_MODEL, modelKey)) {
                changed = true;
            }
        }

        Boolean hideTooltip = spec.hideTooltipFlag();
        if (hideTooltip != null && SET_HIDE_TOOLTIP != null) {
            if (invokeQuiet(meta, SET_HIDE_TOOLTIP, hideTooltip)) {
                changed = true;
            }
        }

        Boolean glowFlag = spec.glowFlag();
        if (Boolean.FALSE.equals(glowFlag) && SET_GLINT_OVERRIDE != null) {
            if (invokeQuiet(meta, SET_GLINT_OVERRIDE, Boolean.FALSE)) {
                changed = true;
            }
        }

        Boolean unbreakable = spec.unbreakableFlag();
        if (unbreakable != null) {
            meta.setUnbreakable(unbreakable.booleanValue());
            changed = true;
        }

        if (spec.damage() != null && meta instanceof Damageable) {
            ((Damageable) meta).setDamage(Math.max(0, spec.damage().intValue()));
            changed = true;
        }

        if (spec.color() != null) {
            Color color = Color.fromRGB(spec.color().intValue() & 0xFFFFFF);
            if (meta instanceof LeatherArmorMeta) {
                ((LeatherArmorMeta) meta).setColor(color);
                changed = true;
            } else if (meta instanceof PotionMeta) {
                ((PotionMeta) meta).setColor(color);
                changed = true;
            } else if (meta instanceof MapMeta) {
                ((MapMeta) meta).setColor(color);
                changed = true;
            }
        }

        if (!StringUtil.isBlank(spec.potion()) && meta instanceof PotionMeta) {
            if (applyPotionType((PotionMeta) meta, spec.potion())) {
                changed = true;
            } else {
                MenuLog.warn(plugin, "无法识别药水类型 '" + spec.potion() + "'，已忽略");
            }
        }

        Map<String, Integer> enchantments = spec.enchantments();
        if (enchantments != null && !enchantments.isEmpty()) {
            for (Map.Entry<String, Integer> entry : enchantments.entrySet()) {
                if (StringUtil.isBlank(entry.getKey()) || entry.getValue() == null) {
                    continue;
                }
                Enchantment ench = resolveEnchantment(entry.getKey());
                if (ench != null) {
                    meta.addEnchant(ench, entry.getValue().intValue(), true);
                    changed = true;
                } else {
                    MenuLog.warn(plugin, "无法识别附魔 '" + entry.getKey() + "'，已忽略");
                }
            }
        }

        ItemFlag[] flags = spec.itemFlags();
        if (flags != null && flags.length > 0) {
            meta.addItemFlags(flags);
            changed = true;
        }

        if (!skipSkull && !StringUtil.isBlank(spec.skull()) && meta instanceof SkullMeta) {
            String expandedSkull = expandIfNeeded(spec.skull(), ctx);
            if (applySkull((SkullMeta) meta, expandedSkull)) {
                changed = true;
            }
        }

        Map<String, String> pdcValues = spec.pdc();
        if (pdcValues != null && !pdcValues.isEmpty()) {
            PersistentDataContainer pdc = meta.getPersistentDataContainer();
            if (pdc != null) {
                for (Map.Entry<String, String> entry : pdcValues.entrySet()) {
                    NamespacedKey key = parseNamespacedKey(entry.getKey(), plugin);
                    if (key != null) {
                        String val = entry.getValue() == null ? "" : expandIfNeeded(entry.getValue(), ctx);
                        pdc.set(key, PersistentDataType.STRING, val);
                        changed = true;
                    }
                }
            }
        }

        if (changed) {
            safeSetMeta(stack, meta);
        }
    }

    /**
     * 解析原生玩家头颅（支持玩家名、UUID、纹理 URL、Base64 皮肤 JSON 与纹理哈希）。
     * 优先使用 1.18.1+ {@code PlayerProfile} / {@code PlayerTextures}，缺失时降级至旧版 {@code GameProfile}。
     */
    public static ItemStack resolveHead(String spec) {
        ItemStack head = new ItemStack(Material.PLAYER_HEAD);
        String normalized = stripHeadPrefix(spec);
        if (normalized == null) {
            return head;
        }
        ItemMeta meta = safeGetMeta(head);
        if (meta instanceof SkullMeta && applySkull((SkullMeta) meta, normalized)) {
            safeSetMeta(head, meta);
        }
        return head;
    }

    /**
     * 判断指定物品是否为匹配给定头颅规格的 {@link Material#PLAYER_HEAD}。
     */
    public static boolean matchesHead(ItemStack stack, String spec) {
        if (stack == null || stack.getType() != Material.PLAYER_HEAD) {
            return false;
        }
        String normalized = stripHeadPrefix(spec);
        if (normalized == null) {
            return true;
        }
        ItemMeta meta = safeGetMeta(stack);
        if (!(meta instanceof SkullMeta)) {
            return false;
        }
        SkullMeta skullMeta = (SkullMeta) meta;
        String targetUrl = extractTextureUrl(normalized);
        if (targetUrl != null) {
            String actualUrl = readSkullTextureUrl(skullMeta);
            if (actualUrl != null) {
                return targetUrl.equals(actualUrl);
            }
        }
        UUID uuid = tryParseUuid(normalized);
        if (uuid != null) {
            try {
                OfflinePlayer owner = skullMeta.getOwningPlayer();
                if (owner != null && uuid.equals(owner.getUniqueId())) {
                    return true;
                }
            } catch (Throwable ignored) {
            }
            return false;
        }
        try {
            OfflinePlayer owner = skullMeta.getOwningPlayer();
            if (owner != null && owner.getName() != null && owner.getName().equalsIgnoreCase(normalized)) {
                return true;
            }
        } catch (Throwable ignored) {
        }
        if (GET_OWNER_PROFILE != null && PROFILE_GET_NAME != null) {
            try {
                Object profile = GET_OWNER_PROFILE.invoke(skullMeta);
                if (profile != null) {
                    Object profileName = PROFILE_GET_NAME.invoke(profile);
                    if (profileName instanceof String && ((String) profileName).equalsIgnoreCase(normalized)) {
                        return true;
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            ItemStack expected = resolveHead(normalized);
            return expected != null && expected.isSimilar(stack);
        } catch (Throwable ignored) {
            return false;
        }
    }

    /** 把头颅规格应用到已有 {@link SkullMeta}。 */
    public static boolean applySkull(SkullMeta meta, String spec) {
        if (meta == null) {
            return false;
        }
        String normalized = stripHeadPrefix(spec);
        if (normalized == null) {
            return false;
        }
        String textureUrl = extractTextureUrl(normalized);
        if (textureUrl != null) {
            if (applySkullTextureViaProfile(meta, textureUrl)) {
                return true;
            }
            String base64 = isLikelyBase64(normalized) ? normalized : encodeTextureUrlBase64(textureUrl);
            return applySkullTextureViaGameProfile(meta, base64);
        }
        if (isLikelyBase64(normalized)) {
            return applySkullTextureViaGameProfile(meta, normalized);
        }
        UUID uuid = tryParseUuid(normalized);
        if (uuid != null) {
            try {
                OfflinePlayer offline = Bukkit.getOfflinePlayer(uuid);
                if (offline != null) {
                    meta.setOwningPlayer(offline);
                    return true;
                }
            } catch (Throwable ignored) {
            }
            return false;
        }
        // 玩家名：优先在线玩家，其次离线玩家 / PlayerProfile
        try {
            Player online = Bukkit.getPlayerExact(normalized);
            if (online != null) {
                meta.setOwningPlayer(online);
                return true;
            }
        } catch (Throwable ignored) {
        }
        if (SET_OWNER_PROFILE != null && CREATE_PROFILE_NAME != null && normalized.length() <= 16) {
            try {
                Object profile = CREATE_PROFILE_NAME.invoke(null, normalized);
                if (profile != null) {
                    SET_OWNER_PROFILE.invoke(meta, profile);
                    return true;
                }
            } catch (Throwable ignored) {
            }
        }
        try {
            @SuppressWarnings("deprecation")
            OfflinePlayer offline = Bukkit.getOfflinePlayer(normalized);
            if (offline != null) {
                meta.setOwningPlayer(offline);
                return true;
            }
        } catch (Throwable ignored) {
        }
        return false;
    }

    // ---------- 文本写入（Paper Component 优先 + 纯 Spigot 降级） ----------

    private static void applyName(ItemMeta meta, String name, Player viewer, MenuTextRenderer renderer) {
        if (SET_COMPONENT_NAME != null && COMPONENT_CLASS != null) {
            Object component = safeRenderComponent(renderer, viewer, name);
            if (component != null && COMPONENT_CLASS.isInstance(component)) {
                if (invokeQuiet(meta, SET_COMPONENT_NAME, component)) {
                    return;
                }
            }
        }
        if (SET_STRING_NAME != null) {
            String legacy = safeRenderLegacy(renderer, viewer, name);
            invoke(meta, SET_STRING_NAME, legacy);
        }
    }

    private static void applyLore(ItemMeta meta, List<String> lines, Player viewer, MenuTextRenderer renderer) {
        if (SET_COMPONENT_LORE != null && COMPONENT_CLASS != null) {
            List<Object> components = new ArrayList<Object>(lines.size());
            boolean allValid = true;
            for (String line : lines) {
                Object component = safeRenderComponent(renderer, viewer, line);
                if (component == null || !COMPONENT_CLASS.isInstance(component)) {
                    allValid = false;
                    break;
                }
                components.add(component);
            }
            if (allValid && invokeQuiet(meta, SET_COMPONENT_LORE, components)) {
                return;
            }
        }
        if (SET_STRING_LORE != null) {
            List<String> rendered = new ArrayList<String>(lines.size());
            for (String line : lines) {
                rendered.add(safeRenderLegacy(renderer, viewer, line));
            }
            invoke(meta, SET_STRING_LORE, rendered);
        }
    }

    private static Object safeRenderComponent(MenuTextRenderer renderer, Player viewer, String text) {
        try {
            return renderer.renderComponent(viewer, text);
        } catch (Throwable ignored) {
            return null;
        }
    }

    private static String safeRenderLegacy(MenuTextRenderer renderer, Player viewer, String text) {
        try {
            String rendered = renderer.renderLegacy(viewer, text);
            if (rendered != null) {
                return rendered;
            }
        } catch (Throwable ignored) {
        }
        return LegacyCodes.toSection(text);
    }

    // ---------- 头颅 / 附魔 / 药水 / Key 内部辅助 ----------

    private static boolean applySkullTextureViaProfile(SkullMeta meta, String urlString) {
        if (SET_OWNER_PROFILE == null || PROFILE_GET_TEXTURES == null || TEXTURES_SET_SKIN == null) {
            return false;
        }
        try {
            UUID id = UUID.nameUUIDFromBytes(urlString.getBytes(StandardCharsets.UTF_8));
            Object profile = null;
            if (CREATE_PROFILE_UUID != null) {
                profile = CREATE_PROFILE_UUID.invoke(null, id);
            } else if (CREATE_PROFILE_UUID_NAME != null) {
                profile = CREATE_PROFILE_UUID_NAME.invoke(null, id, "ylib");
            }
            if (profile == null) {
                return false;
            }
            Object textures = PROFILE_GET_TEXTURES.invoke(profile);
            if (textures == null) {
                return false;
            }
            TEXTURES_SET_SKIN.invoke(textures, new URL(urlString));
            if (PROFILE_SET_TEXTURES != null) {
                PROFILE_SET_TEXTURES.invoke(profile, textures);
            }
            SET_OWNER_PROFILE.invoke(meta, profile);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean applySkullTextureViaGameProfile(SkullMeta meta, String base64) {
        if (GAME_PROFILE_CLASS == null || AUTH_PROPERTY_CLASS == null || StringUtil.isBlank(base64)) {
            return false;
        }
        try {
            UUID id = UUID.nameUUIDFromBytes(base64.getBytes(StandardCharsets.UTF_8));
            Constructor<?> profileCtor = GAME_PROFILE_CLASS.getConstructor(UUID.class, String.class);
            Object profile = profileCtor.newInstance(id, "ylib");
            Constructor<?> propCtor = AUTH_PROPERTY_CLASS.getConstructor(String.class, String.class);
            Object property = propCtor.newInstance("textures", base64);
            Method getProperties = GAME_PROFILE_CLASS.getMethod("getProperties");
            Object props = getProperties.invoke(profile);
            Method put = props.getClass().getMethod("put", Object.class, Object.class);
            put.invoke(props, "textures", property);

            Field profileField = findField(meta.getClass(), "profile");
            if (profileField == null) {
                return false;
            }
            profileField.setAccessible(true);
            profileField.set(meta, profile);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String readSkullTextureUrl(SkullMeta meta) {
        if (GET_OWNER_PROFILE != null && PROFILE_GET_TEXTURES != null && TEXTURES_GET_SKIN != null) {
            try {
                Object profile = GET_OWNER_PROFILE.invoke(meta);
                if (profile != null) {
                    Object textures = PROFILE_GET_TEXTURES.invoke(profile);
                    if (textures != null) {
                        Object skin = TEXTURES_GET_SKIN.invoke(textures);
                        if (skin instanceof URL) {
                            return ((URL) skin).toExternalForm();
                        }
                    }
                }
            } catch (Throwable ignored) {
            }
        }
        return null;
    }

    private static String stripHeadPrefix(String spec) {
        if (StringUtil.isBlank(spec)) {
            return null;
        }
        String trimmed = spec.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        if (lower.startsWith("head:")) {
            trimmed = trimmed.substring(5).trim();
        } else if (lower.startsWith("skull:")) {
            trimmed = trimmed.substring(6).trim();
        }
        return trimmed.isEmpty() ? null : trimmed;
    }

    private static String extractTextureUrl(String value) {
        if (value == null || value.isEmpty()) {
            return null;
        }
        if (value.startsWith("http://") || value.startsWith("https://")) {
            return value;
        }
        if (isHexHash(value)) {
            return "https://textures.minecraft.net/texture/" + value;
        }
        if (isLikelyBase64(value)) {
            try {
                byte[] decoded = Base64.getDecoder().decode(value);
                String json = new String(decoded, StandardCharsets.UTF_8);
                return extractUrlFromJson(json);
            } catch (IllegalArgumentException ignored) {
            }
        }
        return null;
    }

    private static String extractUrlFromJson(String json) {
        if (json == null || json.isEmpty()) {
            return null;
        }
        int keyIdx = json.indexOf("\"url\"");
        if (keyIdx < 0) {
            keyIdx = json.indexOf("\"URL\"");
        }
        if (keyIdx < 0) {
            return null;
        }
        int colon = json.indexOf(':', keyIdx + 5);
        if (colon < 0) {
            return null;
        }
        int quoteStart = json.indexOf('"', colon + 1);
        if (quoteStart < 0) {
            return null;
        }
        int quoteEnd = json.indexOf('"', quoteStart + 1);
        if (quoteEnd < 0) {
            return null;
        }
        String candidate = json.substring(quoteStart + 1, quoteEnd).trim();
        return (candidate.startsWith("http://") || candidate.startsWith("https://")) ? candidate : null;
    }

    private static String encodeTextureUrlBase64(String url) {
        String json = "{\"textures\":{\"SKIN\":{\"url\":\"" + url + "\"}}}";
        return Base64.getEncoder().encodeToString(json.getBytes(StandardCharsets.UTF_8));
    }

    private static boolean isLikelyBase64(String value) {
        return value != null && value.length() >= 40 && value.indexOf(' ') < 0 && value.indexOf(':') < 0;
    }

    private static boolean isHexHash(String value) {
        if (value == null || value.length() < 40 || value.length() > 72) {
            return false;
        }
        for (int i = 0; i < value.length(); i++) {
            char c = value.charAt(i);
            boolean hex = (c >= '0' && c <= '9') || (c >= 'a' && c <= 'f') || (c >= 'A' && c <= 'F');
            if (!hex) {
                return false;
            }
        }
        return true;
    }

    private static UUID tryParseUuid(String raw) {
        if (raw == null || raw.length() != 36 || raw.indexOf('-') < 0) {
            return null;
        }
        try {
            return UUID.fromString(raw);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    @SuppressWarnings("deprecation")
    private static Enchantment resolveEnchantment(String raw) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String trimmed = raw.trim();
        String lower = trimmed.toLowerCase(Locale.ROOT);
        NamespacedKey key = lower.indexOf(':') >= 0
                ? NamespacedKey.fromString(lower)
                : NamespacedKey.minecraft(lower);
        if (key != null) {
            Enchantment byKey = Enchantment.getByKey(key);
            if (byKey != null) {
                return byKey;
            }
        }
        return Enchantment.getByName(trimmed.toUpperCase(Locale.ROOT));
    }

    @SuppressWarnings("deprecation")
    private static boolean applyPotionType(PotionMeta meta, String raw) {
        if (meta == null || StringUtil.isBlank(raw)) {
            return false;
        }
        String normalized = raw.trim();
        if (normalized.toLowerCase(Locale.ROOT).startsWith("minecraft:")) {
            normalized = normalized.substring("minecraft:".length()).trim();
        }
        String upper = normalized.toUpperCase(Locale.ROOT);

        PotionType direct = findPotionType(upper);
        if (direct != null) {
            if (SET_BASE_POTION_TYPE != null && invokeQuiet(meta, SET_BASE_POTION_TYPE, direct)) {
                return true;
            }
            try {
                meta.setBasePotionData(new PotionData(direct));
                return true;
            } catch (Throwable ignored) {
                return false;
            }
        }

        boolean strong = false;
        boolean extended = false;
        String baseName = upper;
        if (upper.startsWith("STRONG_")) {
            strong = true;
            baseName = upper.substring("STRONG_".length());
        } else if (upper.startsWith("LONG_")) {
            extended = true;
            baseName = upper.substring("LONG_".length());
        }
        PotionType base = findPotionType(baseName);
        if (base == null) {
            base = findPotionType(mapPotionAlias(baseName));
        }
        if (base == null) {
            return false;
        }
        if (SET_BASE_POTION_TYPE != null) {
            PotionType variant = strong
                    ? findPotionType("STRONG_" + base.name())
                    : (extended ? findPotionType("LONG_" + base.name()) : base);
            if (variant != null && invokeQuiet(meta, SET_BASE_POTION_TYPE, variant)) {
                return true;
            }
        }
        try {
            meta.setBasePotionData(new PotionData(base, extended, strong));
            return true;
        } catch (Throwable ignored) {
            try {
                meta.setBasePotionData(new PotionData(base));
                return true;
            } catch (Throwable fallbackIgnored) {
                return false;
            }
        }
    }

    private static PotionType findPotionType(String name) {
        if (name == null || name.isEmpty()) {
            return null;
        }
        try {
            return PotionType.valueOf(name);
        } catch (IllegalArgumentException missing) {
            return null;
        }
    }

    private static String mapPotionAlias(String upper) {
        if ("SWIFTNESS".equals(upper)) {
            return "SPEED";
        }
        if ("SPEED".equals(upper)) {
            return "SWIFTNESS";
        }
        if ("LEAPING".equals(upper)) {
            return "JUMP";
        }
        if ("JUMP".equals(upper)) {
            return "LEAPING";
        }
        if ("HEALING".equals(upper)) {
            return "INSTANT_HEAL";
        }
        if ("INSTANT_HEAL".equals(upper)) {
            return "HEALING";
        }
        if ("HARMING".equals(upper)) {
            return "INSTANT_DAMAGE";
        }
        if ("INSTANT_DAMAGE".equals(upper)) {
            return "HARMING";
        }
        if ("REGENERATION".equals(upper)) {
            return "REGEN";
        }
        if ("REGEN".equals(upper)) {
            return "REGENERATION";
        }
        return null;
    }

    private static NamespacedKey parseNamespacedKey(String raw, Plugin plugin) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String normalized = raw.trim().toLowerCase(Locale.ROOT);
        if (normalized.indexOf(':') >= 0) {
            try {
                return NamespacedKey.fromString(normalized);
            } catch (IllegalArgumentException ignored) {
                return null;
            }
        }
        if (plugin != null && !StringUtil.isBlank(plugin.getName())) {
            try {
                return new NamespacedKey(plugin, normalized);
            } catch (IllegalArgumentException ignored) {
            }
        }
        try {
            return NamespacedKey.fromString("ylib:" + normalized);
        } catch (IllegalArgumentException ignored) {
            return null;
        }
    }

    private static String expandIfNeeded(String text, MenuContext ctx) {
        if (text == null || ctx == null || (text.indexOf('{') < 0 && text.indexOf('%') < 0)) {
            return text;
        }
        String resolved = ctx.resolveText(text);
        return resolved == null ? text : resolved;
    }

    /**
     * 拆行：一条字符串里的 {@code \n} 也算换行；{@code null} 行被丢掉，空串保留为空行间隔。
     */
    private static List<String> split(List<String> lore) {
        List<String> lines = new ArrayList<String>();
        for (String each : lore) {
            if (each == null) {
                continue;
            }
            if (each.indexOf('\n') < 0) {
                lines.add(each);
                continue;
            }
            int start = 0;
            while (start <= each.length()) {
                int end = each.indexOf('\n', start);
                if (end < 0) {
                    lines.add(each.substring(start));
                    break;
                }
                lines.add(each.substring(start, end));
                start = end + 1;
            }
        }
        return lines;
    }

    private static ItemMeta safeGetMeta(ItemStack stack) {
        try {
            return stack.getItemMeta();
        } catch (RuntimeException unavailable) {
            return null;
        }
    }

    private static void safeSetMeta(ItemStack stack, ItemMeta meta) {
        try {
            stack.setItemMeta(meta);
        } catch (RuntimeException ignored) {
            // 离线无真实 ItemFactory 的单测环境安全忽略
        }
    }

    private static Class<?> findClass(String name) {
        try {
            return Class.forName(name);
        } catch (Throwable missing) {
            return null;
        }
    }

    private static Method findMethod(Class<?> owner, String name, Class<?>... parameters) {
        if (owner == null) {
            return null;
        }
        try {
            return owner.getMethod(name, parameters);
        } catch (Throwable missing) {
            return null;
        }
    }

    private static Field findField(Class<?> type, String name) {
        Class<?> current = type;
        while (current != null && current != Object.class) {
            try {
                return current.getDeclaredField(name);
            } catch (NoSuchFieldException ignored) {
                current = current.getSuperclass();
            }
        }
        return null;
    }

    private static boolean invokeQuiet(Object target, Method method, Object argument) {
        try {
            method.invoke(target, argument);
            return true;
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static boolean invoke(ItemMeta meta, Method method, Object argument) {
        try {
            method.invoke(meta, argument);
            return true;
        } catch (InvocationTargetException failure) {
            Throwable cause = failure.getCause() == null ? failure : failure.getCause();
            MenuLog.warn("物品文本写入被服务端拒绝（" + method.getName() + "）：" + cause);
        } catch (ReflectiveOperationException | RuntimeException failure) {
            MenuLog.warn("物品文本写入失败（" + method.getName() + "）：" + failure);
        }
        return false;
    }
}
