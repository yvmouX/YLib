package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuItems;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.menu.spi.MenuTextRenderer;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.entity.Player;
import org.bukkit.inventory.ItemFlag;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.function.Consumer;
import java.util.function.Function;

/**
 * 物品构建器：支持静态材质、yml 材质名、成品 {@link ItemStack}、动态函数、外部 SPI 自定义物品表达式
 * （{@link #ofCustom(String)}）以及完整的富属性声明。
 */
public final class Items {

    /**
     * YLib 菜单静态 UI 控件标记 PDC 键（{@code ylib:ui_item}）。
     * <p>
     * {@link MenuView} 在渲染静态按钮与背景板时会自动写入此标记（除非调用 {@link Builder#realItem()}），
     * 而 {@code pageItems(...)} 分页展示区默认不写入，便于外部发包类插件（如物品徽章）精准区分菜单控件与真实物品。
     */
    public static final NamespacedKey UI_ITEM_KEY = NamespacedKey.fromString("ylib:ui_item");

    /** 静态材质；由 {@link #of(ItemStack)} / {@link #of(Function)} / {@link #ofStack} / {@link #ofCustom} 构造时为 {@code null}。 */
    private final Material material;

    /** 动态材质：每次渲染按当前上下文算一个材质。 */
    private final Function<MenuContext, Material> materialSource;

    /** 直接接管的成品物品。 */
    private final ItemStack stack;

    /** 动态成品物品：每次渲染按当前上下文构造一个成品 {@link ItemStack}。 */
    private final Function<MenuContext, ItemStack> stackSource;

    /** 自定义物品表达式（如 {@code ce:pt:icon_vip}、{@code head:{player}}）。 */
    private final String customExpr;

    /** yml 里写的材质名；只有 {@link #of(String)} 构造时才有。 */
    private final String configName;

    private String name;
    private List<String> lore;
    private Integer amount;
    private String amountPlaceholder;
    private Integer customModelData;
    private String itemModel;
    private Boolean hideTooltip;
    private Boolean glow;
    private Boolean unbreakable;
    private Integer damage;
    private Integer color;
    private Map<String, Integer> enchantments;
    private String skull;
    private String potion;
    private Map<String, String> pdc;
    private ItemFlag[] flags;
    private Consumer<ItemMeta> metaMutator;
    private Boolean realItem;

    private Items(Material material, Function<MenuContext, Material> materialSource,
                  ItemStack stack, Function<MenuContext, ItemStack> stackSource,
                  String customExpr, String configName) {
        this.material = material;
        this.materialSource = materialSource;
        this.stack = stack;
        this.stackSource = stackSource;
        this.customExpr = customExpr;
        this.configName = configName;
    }

    /** 模板里写死材质时用。 */
    public static Builder of(Material material) {
        if (material == null) {
            throw new MenuConfigException("物品材质是 null：界面里摆了这一格，就得给它一个材质");
        }
        return new Builder(new Items(material, null, null, null, null, null));
    }

    /** yml 读来的原版材质名：启动期解析并在未知材质时给出改名建议。 */
    public static Builder of(String configName) {
        Material material = resolve(configName);
        if (material == null) {
            throw new MenuConfigException("未知材质 '" + configName + "'" + suggest(configName));
        }
        return new Builder(new Items(material, null, null, null, null, configName));
    }

    /** 直接接管一个成品物品（带 NBT / 组件的外部物品）；{@code null} 会被拒绝。 */
    public static Builder of(ItemStack stack) {
        if (stack == null) {
            throw new MenuConfigException("物品是 null：要留空请用 fillEmpty，而不是 of(null)");
        }
        return new Builder(new Items(null, null, stack.clone(), null, null, null));
    }

    /** 动态成品物品：每次渲染按当前上下文构造成品 {@link ItemStack}。 */
    public static Builder ofStack(Function<MenuContext, ItemStack> stackSource) {
        if (stackSource == null) {
            throw new MenuConfigException("动态物品函数是 null");
        }
        return new Builder(new Items(null, null, null, stackSource, null, null));
    }

    /** 动态材质：材质每次渲染按当前上下文求值。 */
    public static Builder of(Function<MenuContext, Material> materialSource) {
        if (materialSource == null) {
            throw new MenuConfigException("材质取值函数是 null：静态材质请用 of(Material)");
        }
        return new Builder(new Items(null, materialSource, null, null, null, null));
    }

    /**
     * 自定义物品表达式入口：支持 SPI 前缀物品（如 {@code ce:pt:icon_vip}、{@code ia:...}）、
     * 内置头颅（{@code head:{player}} / {@code head:<base64|url>}）以及 {@code vanilla:<material>}。
     */
    public static Builder ofCustom(String expr) {
        if (StringUtil.isBlank(expr)) {
            throw new MenuConfigException("自定义物品表达式不能为空");
        }
        return new Builder(new Items(null, null, null, null, expr.trim(), null));
    }

    /** 背景板：灰色玻璃板 + 一个空格名字。 */
    public static Builder filler() {
        return filler(Material.GRAY_STAINED_GLASS_PANE);
    }

    /** 自定义材质的背景板。 */
    public static Builder filler(Material material) {
        return of(material).name(" ");
    }

    /** 从一个已有的物品定义上继续修改（配置层覆盖用）。 */
    public static Builder basedOn(Items base) {
        return new Builder(base);
    }

    /**
     * 合并：以 {@code defaults} 为底，把 {@code from} 上显式设过的字段叠上去。
     */
    public static Items merge(Items defaults, Items from) {
        if (from == null) {
            return defaults;
        }
        Items bottom = defaults;
        Items top = from;
        boolean topGivesMaterial = top.material != null
                || top.materialSource != null
                || top.stack != null
                || top.stackSource != null
                || top.customExpr != null;
        Items merged = new Items(
                topGivesMaterial ? top.material : (bottom == null ? null : bottom.material),
                topGivesMaterial ? top.materialSource : (bottom == null ? null : bottom.materialSource),
                topGivesMaterial ? top.stack : (bottom == null ? null : bottom.stack),
                topGivesMaterial ? top.stackSource : (bottom == null ? null : bottom.stackSource),
                topGivesMaterial ? top.customExpr : (bottom == null ? null : bottom.customExpr),
                top.configName != null ? top.configName : (bottom == null ? null : bottom.configName));
        merged.name = top.name != null ? top.name : (bottom == null ? null : bottom.name);
        merged.lore = top.lore != null ? top.lore : (bottom == null ? null : bottom.lore);
        merged.amount = top.amount != null ? top.amount : (bottom == null ? null : bottom.amount);
        merged.amountPlaceholder = top.amountPlaceholder != null
                ? top.amountPlaceholder : (bottom == null ? null : bottom.amountPlaceholder);
        merged.customModelData = top.customModelData != null
                ? top.customModelData : (bottom == null ? null : bottom.customModelData);
        merged.itemModel = top.itemModel != null ? top.itemModel : (bottom == null ? null : bottom.itemModel);
        merged.hideTooltip = top.hideTooltip != null ? top.hideTooltip : (bottom == null ? null : bottom.hideTooltip);
        merged.glow = top.glow != null ? top.glow : (bottom == null ? null : bottom.glow);
        merged.unbreakable = top.unbreakable != null ? top.unbreakable : (bottom == null ? null : bottom.unbreakable);
        merged.damage = top.damage != null ? top.damage : (bottom == null ? null : bottom.damage);
        merged.color = top.color != null ? top.color : (bottom == null ? null : bottom.color);
        merged.enchantments = mergeMap(bottom == null ? null : bottom.enchantments, top.enchantments);
        merged.skull = top.skull != null ? top.skull : (bottom == null ? null : bottom.skull);
        merged.potion = top.potion != null ? top.potion : (bottom == null ? null : bottom.potion);
        merged.pdc = mergeMap(bottom == null ? null : bottom.pdc, top.pdc);
        merged.flags = top.flags != null ? top.flags : (bottom == null ? null : bottom.flags);
        merged.metaMutator = top.metaMutator != null
                ? top.metaMutator : (bottom == null ? null : bottom.metaMutator);
        merged.realItem = top.realItem != null ? top.realItem : (bottom == null ? null : bottom.realItem);
        return merged;
    }

    // ---------- 材质解析（唯一实现） ----------

    /** 材质名 → 材质；认不出来（含空值）返回 {@code null}。 */
    public static Material resolve(String name) {
        if (name == null || name.trim().isEmpty()) {
            return null;
        }
        try {
            return Material.matchMaterial(name.trim().toUpperCase(Locale.ROOT));
        } catch (RuntimeException malformed) {
            return null;
        }
    }

    /** 解析材质名；认不出来退回 {@code fallback}。 */
    public static Material resolveOr(String name, Material fallback) {
        Material material = resolve(name);
        return material == null ? fallback : material;
    }

    /** 「未知材质」的改名建议。 */
    public static String suggest(String wrong) {
        if (wrong == null || wrong.trim().isEmpty()) {
            return "";
        }
        String upper = wrong.trim().toUpperCase(Locale.ROOT);
        String renamed = renamed(upper);
        if (renamed != null) {
            return "（该材质在新版本被改名为 " + renamed + "）";
        }
        String guess = closest(upper);
        return guess == null ? "" : "（是否想写 " + guess + "?）";
    }

    private static String renamed(String upper) {
        if ("GRASS".equals(upper)) {
            return "SHORT_GRASS";
        }
        if ("SCUTE".equals(upper)) {
            return "TURTLE_SCUTE";
        }
        if ("GRASS_PATH".equals(upper)) {
            return "DIRT_PATH";
        }
        if ("SIGN".equals(upper)) {
            return "OAK_SIGN";
        }
        if ("WALL_SIGN".equals(upper)) {
            return "OAK_WALL_SIGN";
        }
        return null;
    }

    private static String closest(String upper) {
        String best = null;
        for (Material candidate : Material.values()) {
            String candidateName = candidate.name();
            if (!candidateName.contains(upper)) {
                continue;
            }
            if (best == null || candidateName.length() < best.length()) {
                best = candidateName;
            }
        }
        return best;
    }

    // ---------- 读取（配置层与渲染层用） ----------

    public Material material() {
        return material;
    }

    public boolean dynamicMaterial() {
        return materialSource != null || stackSource != null;
    }

    public boolean dynamicStack() {
        return stackSource != null;
    }

    /** 自定义物品表达式（由 {@link #ofCustom(String)} 构造时非空）。 */
    public String customExpr() {
        return customExpr;
    }

    public Material materialFor(MenuContext ctx) {
        if (material != null) {
            return material;
        }
        if (materialSource == null) {
            return null;
        }
        try {
            Material resolved = materialSource.apply(ctx);
            if (resolved != null) {
                return resolved;
            }
            MenuLog.warn("动态材质返回了 null，先用纸顶上");
        } catch (RuntimeException failure) {
            MenuLog.warn("动态材质求值失败：" + failure);
        }
        return Material.PAPER;
    }

    public String configName() {
        return configName;
    }

    public ItemStack rawStack() {
        return stack;
    }

    public String name() {
        return name;
    }

    public List<String> lore() {
        return lore;
    }

    public int amount() {
        return amount == null ? 1 : amount.intValue();
    }

    public String amountPlaceholder() {
        return amountPlaceholder;
    }

    public Integer customModelData() {
        return customModelData;
    }

    public String itemModel() {
        return itemModel;
    }

    public boolean hideTooltip() {
        return Boolean.TRUE.equals(hideTooltip);
    }

    /** 显式设置的隐藏提示开关；未设置返回 {@code null}（供内部渲染层区分是否覆盖）。 */
    public Boolean hideTooltipFlag() {
        return hideTooltip;
    }

    public boolean glowing() {
        return Boolean.TRUE.equals(glow);
    }

    /** 显式设置的附魔光效开关；未设置返回 {@code null}。 */
    public Boolean glowFlag() {
        return glow;
    }

    public boolean unbreakable() {
        return Boolean.TRUE.equals(unbreakable);
    }

    /** 显式设置的无法破坏开关；未设置返回 {@code null}。 */
    public Boolean unbreakableFlag() {
        return unbreakable;
    }

    public Integer damage() {
        return damage;
    }

    public Integer color() {
        return color;
    }

    public Map<String, Integer> enchantments() {
        return enchantments == null ? Collections.<String, Integer>emptyMap() : enchantments;
    }

    public String skull() {
        return skull;
    }

    public String potion() {
        return potion;
    }

    public Map<String, String> pdc() {
        return pdc == null ? Collections.<String, String>emptyMap() : pdc;
    }

    public ItemFlag[] itemFlags() {
        return flags;
    }

    public Consumer<ItemMeta> metaMutator() {
        return metaMutator;
    }

    /** 是否声明为真实展示物品（渲染静态槽时跳过 {@link #UI_ITEM_KEY} 控件标记）。 */
    public boolean isRealItem() {
        return Boolean.TRUE.equals(realItem);
    }

    /**
     * 为菜单控件物品写入 {@link #UI_ITEM_KEY}（{@code ylib:ui_item}）PDC 标记；空气或无 Meta 物品安全跳过。
     */
    public static ItemStack markUiItem(ItemStack stack) {
        if (stack == null || stack.getType() == null || stack.getType() == Material.AIR) {
            return stack;
        }
        ItemMeta meta;
        try {
            meta = stack.getItemMeta();
        } catch (RuntimeException unavailable) {
            return stack;
        }
        if (meta == null) {
            return stack;
        }
        markUiItem(meta);
        try {
            stack.setItemMeta(meta);
        } catch (RuntimeException ignored) {
        }
        return stack;
    }

    /** 在已有 {@link ItemMeta} 上写入 {@link #UI_ITEM_KEY}（{@code ylib:ui_item}）PDC 标记。 */
    public static void markUiItem(ItemMeta meta) {
        if (meta == null || UI_ITEM_KEY == null) {
            return;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        if (pdc != null) {
            pdc.set(UI_ITEM_KEY, PersistentDataType.BYTE, Byte.valueOf((byte) 1));
        }
    }

    /** 判断物品是否带有 {@link #UI_ITEM_KEY}（{@code ylib:ui_item}）PDC 标记。 */
    public static boolean isUiItem(ItemStack stack) {
        if (stack == null || stack.getType() == null || stack.getType() == Material.AIR
                || UI_ITEM_KEY == null || !stack.hasItemMeta()) {
            return false;
        }
        ItemMeta meta;
        try {
            meta = stack.getItemMeta();
        } catch (RuntimeException unavailable) {
            return false;
        }
        if (meta == null) {
            return false;
        }
        PersistentDataContainer pdc = meta.getPersistentDataContainer();
        return pdc != null && pdc.has(UI_ITEM_KEY, PersistentDataType.BYTE);
    }

    // ---------- 渲染 ----------

    /** 渲染成一个全新的 {@link ItemStack}（无上下文快捷入口）。 */
    public ItemStack render(String displayName, List<String> displayLore) {
        return render(null, displayName, displayLore, null);
    }

    /** 带上下文的渲染（自动沿用 {@link MenuContext#plugin()} 对应的 SPI）。 */
    public ItemStack render(MenuContext ctx, String displayName, List<String> displayLore) {
        return render(ctx, displayName, displayLore, ctx == null ? null : ctx.plugin());
    }

    /**
     * 完整渲染入口：支持按插件隔离的 {@link MenuSpiRegistry}（自定义物品、文本渲染器）与全部富属性。
     * 未注册自定义文本渲染器时直接走 3 参 {@link MenuItems#render} / {@link MenuItems#decorate}，
     * 完整保持既有渲染行为与静态 mock 测试兼容性。
     */
    public ItemStack render(MenuContext ctx, String displayName, List<String> displayLore, Plugin plugin) {
        Plugin effectivePlugin = plugin != null ? plugin : (ctx == null ? null : ctx.plugin());
        Player viewer = ctx == null ? null : ctx.viewer();
        MenuTextRenderer customRenderer = MenuSpiRegistry.customTextRenderer(effectivePlugin);

        ItemStack built;
        boolean skullApplied = false;
        if (customExpr != null) {
            ItemStack resolved = MenuSpiRegistry.resolveItem(effectivePlugin, customExpr, ctx);
            if (resolved == null) {
                MenuLog.warn(effectivePlugin, "自定义物品 '" + customExpr + "' 解析失败，先用纸顶上");
                resolved = new ItemStack(Material.PAPER);
            }
            built = decorateWith(resolved, displayName, displayLore, viewer, customRenderer);
        } else if (stackSource != null) {
            ItemStack resolved = null;
            try {
                resolved = stackSource.apply(ctx);
            } catch (RuntimeException failure) {
                MenuLog.warn(effectivePlugin, "动态物品求值失败：" + failure);
            }
            if (resolved == null) {
                MenuLog.warn(effectivePlugin, "动态物品返回了 null，先用纸顶上");
                resolved = new ItemStack(Material.PAPER);
            }
            built = decorateWith(resolved, displayName, displayLore, viewer, customRenderer);
        } else if (stack != null) {
            built = decorateWith(stack, displayName, displayLore, viewer, customRenderer);
        } else if (material == null && materialSource == null && !StringUtil.isBlank(skull)) {
            String expandedSkull = ctx == null ? skull : ctx.resolveText(skull);
            ItemStack head = MenuItems.resolveHead(expandedSkull);
            built = decorateWith(head, displayName, displayLore, viewer, customRenderer);
            skullApplied = true;
        } else {
            Material resolvedMat = materialFor(ctx);
            if (resolvedMat == null && !StringUtil.isBlank(skull)) {
                resolvedMat = Material.PLAYER_HEAD;
            }
            built = renderWith(resolvedMat, displayName, displayLore, viewer, customRenderer);
        }

        if (built == null) {
            return null;
        }

        Integer resolvedAmount = resolveAmount(ctx);
        if (resolvedAmount != null) {
            int maxStack = Math.max(1, built.getMaxStackSize());
            built.setAmount(Math.max(1, Math.min(resolvedAmount.intValue(), maxStack)));
        }

        if (hasExtraMeta(skullApplied)) {
            if (skullApplied) {
                MenuItems.applyExtraMeta(built, this, ctx, effectivePlugin, true);
            } else {
                MenuItems.applyExtraMeta(built, this, ctx, effectivePlugin);
            }
        }

        if (metaMutator != null) {
            try {
                ItemMeta meta = built.getItemMeta();
                if (meta != null) {
                    metaMutator.accept(meta);
                    built.setItemMeta(meta);
                }
            } catch (RuntimeException ignored) {
            }
        }

        if (Boolean.TRUE.equals(glow)) {
            built = MenuItems.glow(built);
        }
        return built;
    }

    private static ItemStack renderWith(Material material, String displayName, List<String> displayLore,
                                        Player viewer, MenuTextRenderer customRenderer) {
        if (customRenderer == null) {
            return MenuItems.render(material, displayName, displayLore);
        }
        return MenuItems.render(material, displayName, displayLore, viewer, customRenderer);
    }

    private static ItemStack decorateWith(ItemStack source, String displayName, List<String> displayLore,
                                          Player viewer, MenuTextRenderer customRenderer) {
        if (customRenderer == null) {
            return MenuItems.decorate(source, displayName, displayLore);
        }
        return MenuItems.decorate(source, displayName, displayLore, viewer, customRenderer);
    }

    private Integer resolveAmount(MenuContext ctx) {
        if (!StringUtil.isBlank(amountPlaceholder)) {
            String expanded = ctx == null ? amountPlaceholder : ctx.resolveText(amountPlaceholder);
            if (!StringUtil.isBlank(expanded)) {
                String trimmed = expanded.trim();
                try {
                    return Integer.valueOf(Integer.parseInt(trimmed));
                } catch (NumberFormatException notInt) {
                    try {
                        return Integer.valueOf((int) Math.floor(Double.parseDouble(trimmed)));
                    } catch (NumberFormatException ignored) {
                    }
                }
            }
        }
        if (amount != null && amount.intValue() != 1) {
            return amount;
        }
        if (amount != null && (stack != null || stackSource != null || customExpr != null)) {
            return amount;
        }
        return null;
    }

    private boolean hasExtraMeta(boolean skipSkull) {
        return customModelData != null
                || !StringUtil.isBlank(itemModel)
                || hideTooltip != null
                || Boolean.FALSE.equals(glow)
                || unbreakable != null
                || damage != null
                || color != null
                || (enchantments != null && !enchantments.isEmpty())
                || (!skipSkull && !StringUtil.isBlank(skull))
                || !StringUtil.isBlank(potion)
                || (pdc != null && !pdc.isEmpty())
                || (flags != null && flags.length > 0);
    }

    private static <K, V> Map<K, V> mergeMap(Map<K, V> bottom, Map<K, V> top) {
        boolean hasBottom = bottom != null && !bottom.isEmpty();
        boolean hasTop = top != null && !top.isEmpty();
        if (!hasBottom && !hasTop) {
            return null;
        }
        Map<K, V> merged = new LinkedHashMap<K, V>();
        if (hasBottom) {
            merged.putAll(bottom);
        }
        if (hasTop) {
            merged.putAll(top);
        }
        return Collections.unmodifiableMap(merged);
    }

    /**
     * 链式构建器：记录显式设过的字段，{@link #build()} 时再落到 {@link Items} 上。
     */
    public static final class Builder {

        private final Items base;

        private String name;
        private List<String> lore;
        private Integer amount;
        private String amountPlaceholder;
        private Integer customModelData;
        private String itemModel;
        private Boolean hideTooltip;
        private Boolean glow;
        private Boolean unbreakable;
        private Integer damage;
        private Integer color;
        private Map<String, Integer> enchantments;
        private String skull;
        private String potion;
        private Map<String, String> pdc;
        private ItemFlag[] flags;
        private Consumer<ItemMeta> metaMutator;
        private Boolean realItem;

        private Builder(Items items) {
            this.base = items;
        }

        /** 显示名，支持 MiniMessage、{@code &} 色码与 {@code {名字}} 占位符。 */
        public Builder name(String legacyText) {
            this.name = legacyText;
            return this;
        }

        /** 覆盖材质（仅适用于按材质构造的 builder）。 */
        public Builder material(Material replacement) {
            if (replacement == null) {
                return this;
            }
            if (base == null || base.stack != null || base.stackSource != null) {
                throw new MenuConfigException("这是 of(ItemStack) / ofStack 接管的成品物品，没有材质可以覆盖");
            }
            return new Builder(new Items(replacement, null, null, null, null, replacement.name()));
        }

        /** lore，每个参数一行；元素内含 {@code \n} 也当换行，空串是空行。 */
        public Builder lore(String... legacyLines) {
            this.lore = legacyLines == null || legacyLines.length == 0
                    ? null : Collections.unmodifiableList(new ArrayList<String>(Arrays.asList(legacyLines)));
            return this;
        }

        /** lore 列表重载。 */
        public Builder lore(List<String> legacyLines) {
            this.lore = legacyLines == null
                    ? null : Collections.unmodifiableList(new ArrayList<String>(legacyLines));
            return this;
        }

        /** 数量；渲染时会自动夹在堆叠上限内。 */
        public Builder amount(int amount) {
            this.amount = Integer.valueOf(amount);
            return this;
        }

        /** 动态数量占位符表达式（如 {@code "{arg.count}"} 或 {@code "%player_level%"}）。 */
        public Builder amountPlaceholder(String placeholder) {
            this.amountPlaceholder = placeholder;
            return this;
        }

        /** CustomModelData 整数值。 */
        public Builder customModelData(int value) {
            this.customModelData = Integer.valueOf(value);
            return this;
        }

        /** 1.21.4+ 自定义物品模型键（如 {@code "pt:gui/shop_btn"}）；旧版本平滑忽略。 */
        public Builder itemModel(String itemModel) {
            this.itemModel = itemModel;
            return this;
        }

        /** 1.20.5+ 隐藏整个悬浮提示框（背景板常用）；旧版本平滑忽略。 */
        public Builder hideTooltip(boolean hideTooltip) {
            this.hideTooltip = Boolean.valueOf(hideTooltip);
            return this;
        }

        /** 附魔光效（1.20.5+ 优先走 glint override，旧版走隐藏附魔）。 */
        public Builder glow(boolean glow) {
            this.glow = Boolean.valueOf(glow);
            return this;
        }

        /** 是否无法破坏。 */
        public Builder unbreakable(boolean unbreakable) {
            this.unbreakable = Boolean.valueOf(unbreakable);
            return this;
        }

        /** 物品损毁值 / 耐久损耗（{@code Damageable#setDamage}）。 */
        public Builder damage(int damage) {
            this.damage = Integer.valueOf(damage);
            return this;
        }

        /** RGB 颜色值（皮革装备 / 药水 / 地图有效）。 */
        public Builder color(int rgb) {
            this.color = Integer.valueOf(rgb & 0xFFFFFF);
            return this;
        }

        /** 追加一条附魔（支持命名空间键如 {@code "minecraft:sharpness"} 或短名 {@code "sharpness"}）。 */
        public Builder enchant(String enchantment, int level) {
            if (!StringUtil.isBlank(enchantment)) {
                if (this.enchantments == null) {
                    this.enchantments = new LinkedHashMap<String, Integer>();
                }
                this.enchantments.put(enchantment.trim(), Integer.valueOf(level));
            }
            return this;
        }

        /** 批量追加附魔。 */
        public Builder enchantments(Map<String, Integer> map) {
            if (map != null && !map.isEmpty()) {
                for (Map.Entry<String, Integer> entry : map.entrySet()) {
                    if (entry.getValue() != null) {
                        enchant(entry.getKey(), entry.getValue().intValue());
                    }
                }
            }
            return this;
        }

        /** 玩家头颅材质（玩家名、{@code {player}}、UUID、皮肤 URL 或 Base64）。 */
        public Builder skull(String skull) {
            this.skull = skull;
            return this;
        }

        /** 基础药水类型（如 {@code "HEALING"} / {@code "STRONG_HEALING"} / {@code "SPEED"}）。 */
        public Builder potion(String potionType) {
            this.potion = potionType;
            return this;
        }

        /** 写入字符串类型 PDC 键值对。 */
        public Builder pdc(String key, String value) {
            if (!StringUtil.isBlank(key)) {
                if (this.pdc == null) {
                    this.pdc = new LinkedHashMap<String, String>();
                }
                this.pdc.put(key.trim(), value == null ? "" : value);
            }
            return this;
        }

        /** 批量写入字符串类型 PDC 键值对。 */
        public Builder pdc(Map<String, String> entries) {
            if (entries != null && !entries.isEmpty()) {
                for (Map.Entry<String, String> entry : entries.entrySet()) {
                    pdc(entry.getKey(), entry.getValue());
                }
            }
            return this;
        }

        /** 手动指定要隐藏的物品标记。 */
        public Builder flags(ItemFlag... flags) {
            this.flags = flags == null ? null : flags.clone();
            return this;
        }

        /** 逃生舱：直接对渲染后的 {@link ItemMeta} 做自定义修改。 */
        public Builder meta(Consumer<ItemMeta> mutator) {
            this.metaMutator = mutator;
            return this;
        }

        /** 声明本槽渲染的是需要保留完整物品语义的真实展示物品（跳过 {@link #UI_ITEM_KEY} 标记）。 */
        public Builder realItem() {
            this.realItem = Boolean.TRUE;
            return this;
        }

        /** 显式设置是否跳过 {@link #UI_ITEM_KEY} 控件标记。 */
        public Builder realItem(boolean realItem) {
            this.realItem = Boolean.valueOf(realItem);
            return this;
        }

        /** 合成最终物品：本次显式设过的字段优先，其余回落到 {@code defaults}。 */
        public Items resolve(Items defaults) {
            return Items.merge(defaults, build());
        }

        /** 合成最终物品，以构造时的底为默认值。 */
        public Items resolve() {
            return Items.merge(base, build());
        }

        /** 把「默认底 + 本次显式设过的字段」合成一个不可变的 {@link Items}。 */
        public Items build() {
            Items merged = new Items(
                    base == null ? null : base.material,
                    base == null ? null : base.materialSource,
                    base == null ? null : base.stack,
                    base == null ? null : base.stackSource,
                    base == null ? null : base.customExpr,
                    base == null ? null : base.configName);
            merged.name = name != null ? name : (base == null ? null : base.name);
            merged.lore = lore != null ? lore : (base == null ? null : base.lore);
            merged.amount = amount != null ? amount : (base == null ? null : base.amount);
            merged.amountPlaceholder = amountPlaceholder != null
                    ? amountPlaceholder : (base == null ? null : base.amountPlaceholder);
            merged.customModelData = customModelData != null
                    ? customModelData : (base == null ? null : base.customModelData);
            merged.itemModel = itemModel != null ? itemModel : (base == null ? null : base.itemModel);
            merged.hideTooltip = hideTooltip != null ? hideTooltip : (base == null ? null : base.hideTooltip);
            merged.glow = glow != null ? glow : (base == null ? null : base.glow);
            merged.unbreakable = unbreakable != null ? unbreakable : (base == null ? null : base.unbreakable);
            merged.damage = damage != null ? damage : (base == null ? null : base.damage);
            merged.color = color != null ? color : (base == null ? null : base.color);
            merged.enchantments = mergeMap(base == null ? null : base.enchantments, enchantments);
            merged.skull = skull != null ? skull : (base == null ? null : base.skull);
            merged.potion = potion != null ? potion : (base == null ? null : base.potion);
            merged.pdc = mergeMap(base == null ? null : base.pdc, pdc);
            merged.flags = flags != null ? flags : (base == null ? null : base.flags);
            merged.metaMutator = metaMutator != null ? metaMutator : (base == null ? null : base.metaMutator);
            merged.realItem = realItem != null ? realItem : (base == null ? null : base.realItem);
            return merged;
        }

        /** 渲染为成品 ItemStack：名字与 lore 用定义里这份。 */
        public ItemStack stack() {
            Items items = build();
            return items.render(items.name(), items.lore());
        }
    }
}
