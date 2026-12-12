package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.action.ActionPipeline;
import cn.yvmou.ylib.menu.action.MenuActionParser;
import cn.yvmou.ylib.menu.condition.MenuCondition;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import org.bukkit.configuration.ConfigurationSection;
import org.bukkit.plugin.Plugin;

import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 菜单生命周期声明式事件规格（不可变）：
 * <ul>
 *   <li>{@code open}：打开前准入校验 {@link #openCondition()}、拒绝动作 {@link #openDeny()} 与打开成功动作 {@link #onOpen()}；</li>
 *   <li>{@code close}：关闭动作 {@link #onClose()}；</li>
 *   <li>{@code catch}：点击空槽或未绑定动作槽位时的兜底动作 {@link #onCatch()}；</li>
 *   <li>{@code page_change}：页码变化时触发的动作 {@link #onPageChange()}。</li>
 * </ul>
 */
public final class MenuEventSpec {

    /** 空事件规格单例。 */
    public static final MenuEventSpec EMPTY = new MenuEventSpec(null, null, null, null, null, null);

    private final MenuCondition openCondition;
    private final ActionPipeline openDeny;
    private final ActionPipeline onOpen;
    private final ActionPipeline onClose;
    private final ActionPipeline onCatch;
    private final ActionPipeline onPageChange;

    public MenuEventSpec(MenuCondition openCondition,
                         ActionPipeline openDeny,
                         ActionPipeline onOpen,
                         ActionPipeline onClose,
                         ActionPipeline onCatch,
                         ActionPipeline onPageChange) {
        this.openCondition = openCondition;
        this.openDeny = openDeny == null ? ActionPipeline.EMPTY : openDeny;
        this.onOpen = onOpen == null ? ActionPipeline.EMPTY : onOpen;
        this.onClose = onClose == null ? ActionPipeline.EMPTY : onClose;
        this.onCatch = onCatch == null ? ActionPipeline.EMPTY : onCatch;
        this.onPageChange = onPageChange == null ? ActionPipeline.EMPTY : onPageChange;
    }

    public static Builder builder() {
        return new Builder();
    }

    /** 打开前准入条件；{@code null} 表示无限制。 */
    public MenuCondition openCondition() {
        return openCondition;
    }

    /** 打开准入校验不通过时执行的动作流水线。 */
    public ActionPipeline openDeny() {
        return openDeny;
    }

    /** 成功打开菜单时执行的动作流水线。 */
    public ActionPipeline onOpen() {
        return onOpen;
    }

    /** 关闭菜单时执行的动作流水线。 */
    public ActionPipeline onClose() {
        return onClose;
    }

    /** 点击菜单内未命中符号/空槽或无点击回调槽位时触发的动作流水线。 */
    public ActionPipeline onCatch() {
        return onCatch;
    }

    /** 分页页码变化时触发的动作流水线。 */
    public ActionPipeline onPageChange() {
        return onPageChange;
    }

    /** 在打开前校验玩家是否满足准入条件。 */
    public boolean canOpen(MenuContext ctx) {
        return openCondition == null || openCondition.test(ctx);
    }

    /** 是否没有任何事件配置。 */
    public boolean isEmpty() {
        return openCondition == null
                && openDeny.isEmpty()
                && onOpen.isEmpty()
                && onClose.isEmpty()
                && onCatch.isEmpty()
                && onPageChange.isEmpty();
    }

    /**
     * 合并两份事件规格：{@code override} 中非空项覆盖 {@code base}。
     */
    public static MenuEventSpec merge(MenuEventSpec base, MenuEventSpec override) {
        if (override == null || override.isEmpty()) {
            return base == null ? EMPTY : base;
        }
        if (base == null || base.isEmpty()) {
            return override;
        }
        return new MenuEventSpec(
                override.openCondition != null ? override.openCondition : base.openCondition,
                !override.openDeny.isEmpty() ? override.openDeny : base.openDeny,
                !override.onOpen.isEmpty() ? override.onOpen : base.onOpen,
                !override.onClose.isEmpty() ? override.onClose : base.onClose,
                !override.onCatch.isEmpty() ? override.onCatch : base.onCatch,
                !override.onPageChange.isEmpty() ? override.onPageChange : base.onPageChange
        );
    }

    /**
     * 从 YAML {@code events} 节点解析 {@link MenuEventSpec}。
     */
    public static MenuEventSpec parse(Plugin plugin, Object raw) {
        Map<String, Object> map = toMap(raw);
        if (map == null || map.isEmpty()) {
            return EMPTY;
        }

        MenuCondition openCond = null;
        ActionPipeline openDeny = ActionPipeline.EMPTY;
        ActionPipeline onOpen = ActionPipeline.EMPTY;

        Object openRaw = firstNonNull(map, "open", "on-open", "on_open");
        if (openRaw != null) {
            Map<String, Object> openMap = toMap(openRaw);
            if (openMap != null && isStructuredOpenEvent(openMap)) {
                Object condRaw = firstNonNull(openMap, "condition", "cond", "requirements", "requirement");
                if (condRaw != null) {
                    openCond = MenuConditions.parse(plugin, condRaw);
                }
                Object denyRaw = firstNonNull(openMap, "deny", "else", "fail");
                if (denyRaw != null) {
                    openDeny = MenuActionParser.parsePipeline(plugin, denyRaw);
                }
                Object actionsRaw = firstNonNull(openMap, "actions", "then", "run", "allow");
                if (actionsRaw != null) {
                    onOpen = MenuActionParser.parsePipeline(plugin, actionsRaw);
                }
            } else {
                onOpen = MenuActionParser.parsePipeline(plugin, openRaw);
            }
        }

        Object closeRaw = firstNonNull(map, "close", "on-close", "on_close");
        ActionPipeline onClose = closeRaw == null
                ? ActionPipeline.EMPTY : MenuActionParser.parsePipeline(plugin, closeRaw);

        Object catchRaw = firstNonNull(map, "catch", "on-catch", "on_catch", "click-empty", "click_empty");
        ActionPipeline onCatch = catchRaw == null
                ? ActionPipeline.EMPTY : MenuActionParser.parsePipeline(plugin, catchRaw);

        Object pageRaw = firstNonNull(map, "page_change", "page-change", "on-page-change", "on_page_change", "page");
        ActionPipeline onPageChange = pageRaw == null
                ? ActionPipeline.EMPTY : MenuActionParser.parsePipeline(plugin, pageRaw);

        MenuEventSpec spec = new MenuEventSpec(openCond, openDeny, onOpen, onClose, onCatch, onPageChange);
        return spec.isEmpty() ? EMPTY : spec;
    }

    private static boolean isStructuredOpenEvent(Map<String, Object> map) {
        return map.containsKey("condition")
                || map.containsKey("cond")
                || map.containsKey("requirements")
                || map.containsKey("requirement")
                || map.containsKey("deny")
                || map.containsKey("else")
                || map.containsKey("fail")
                || map.containsKey("actions")
                || map.containsKey("then")
                || map.containsKey("run")
                || map.containsKey("allow");
    }

    private static Object firstNonNull(Map<String, Object> map, String... keys) {
        for (String key : keys) {
            Object val = map.get(key);
            if (val != null) {
                return val;
            }
        }
        return null;
    }

    private static Map<String, Object> toMap(Object raw) {
        if (raw instanceof ConfigurationSection) {
            ConfigurationSection section = (ConfigurationSection) raw;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (String key : section.getKeys(false)) {
                map.put(key, section.get(key));
            }
            return map;
        }
        if (raw instanceof Map) {
            Map<?, ?> src = (Map<?, ?>) raw;
            Map<String, Object> map = new LinkedHashMap<String, Object>();
            for (Map.Entry<?, ?> entry : src.entrySet()) {
                if (entry.getKey() != null) {
                    map.put(String.valueOf(entry.getKey()), entry.getValue());
                }
            }
            return map;
        }
        return null;
    }

    /** {@link MenuEventSpec} 构建器。 */
    public static final class Builder {

        private MenuCondition openCondition;
        private ActionPipeline openDeny = ActionPipeline.EMPTY;
        private ActionPipeline onOpen = ActionPipeline.EMPTY;
        private ActionPipeline onClose = ActionPipeline.EMPTY;
        private ActionPipeline onCatch = ActionPipeline.EMPTY;
        private ActionPipeline onPageChange = ActionPipeline.EMPTY;

        public Builder openCondition(MenuCondition condition) {
            this.openCondition = condition;
            return this;
        }

        public Builder openDeny(ActionPipeline pipeline) {
            this.openDeny = pipeline == null ? ActionPipeline.EMPTY : pipeline;
            return this;
        }

        public Builder onOpen(ActionPipeline pipeline) {
            this.onOpen = pipeline == null ? ActionPipeline.EMPTY : pipeline;
            return this;
        }

        public Builder onClose(ActionPipeline pipeline) {
            this.onClose = pipeline == null ? ActionPipeline.EMPTY : pipeline;
            return this;
        }

        public Builder onCatch(ActionPipeline pipeline) {
            this.onCatch = pipeline == null ? ActionPipeline.EMPTY : pipeline;
            return this;
        }

        public Builder onPageChange(ActionPipeline pipeline) {
            this.onPageChange = pipeline == null ? ActionPipeline.EMPTY : pipeline;
            return this;
        }

        public MenuEventSpec build() {
            MenuEventSpec spec = new MenuEventSpec(
                    openCondition, openDeny, onOpen, onClose, onCatch, onPageChange);
            return spec.isEmpty() ? EMPTY : spec;
        }
    }
}
