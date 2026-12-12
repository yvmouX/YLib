package cn.yvmou.ylib.menu.action;

import cn.yvmou.ylib.menu.ClickHandler;
import cn.yvmou.ylib.menu.ClickKind;
import cn.yvmou.ylib.menu.ClickType;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.Slot;
import cn.yvmou.ylib.menu.internal.ActionBinder;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.plugin.Plugin;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;

/**
 * 分键位动作路由表。
 * <p>
 * 支持键位：{@code all}、{@code left}、{@code right}、{@code shift_left}、{@code shift_right}、
 * {@code middle}、{@code drop}、{@code ctrl_drop}、{@code swap_offhand}、{@code number_key}、
 * {@code number_1}..{@code number_9}、{@code double_click}。
 * <p>
 * 解析优先级：{@code number_N} &gt; {@code number_key} / {@code ctrl_drop} &gt; {@code shift_*} &gt; 精确键位 &gt; {@code all}。
 */
public final class ActionRouteMap {

    public static final String ROUTE_ALL = "all";
    public static final String ROUTE_LEFT = "left";
    public static final String ROUTE_RIGHT = "right";
    public static final String ROUTE_SHIFT_LEFT = "shift_left";
    public static final String ROUTE_SHIFT_RIGHT = "shift_right";
    public static final String ROUTE_MIDDLE = "middle";
    public static final String ROUTE_DROP = "drop";
    public static final String ROUTE_CTRL_DROP = "ctrl_drop";
    public static final String ROUTE_SWAP_OFFHAND = "swap_offhand";
    public static final String ROUTE_NUMBER_KEY = "number_key";
    public static final String ROUTE_DOUBLE_CLICK = "double_click";

    /** 空路由表单例。 */
    public static final ActionRouteMap EMPTY =
            new ActionRouteMap(Collections.<String, ActionPipeline>emptyMap());

    private final Map<String, ActionPipeline> routes;

    private ActionRouteMap(Map<String, ActionPipeline> routes) {
        this.routes = routes;
    }

    /** 构造仅包含 {@code all} 兜底路由的路由表。 */
    public static ActionRouteMap ofAll(ActionPipeline pipeline) {
        if (pipeline == null || pipeline.isEmpty()) {
            return EMPTY;
        }
        Map<String, ActionPipeline> map = new LinkedHashMap<String, ActionPipeline>(2);
        map.put(ROUTE_ALL, pipeline);
        return new ActionRouteMap(Collections.unmodifiableMap(map));
    }

    /** 从键位到流水线的映射构造不可变路由表（自动归一化键名并跳过空流水线）。 */
    public static ActionRouteMap of(Map<String, ActionPipeline> rawRoutes) {
        if (rawRoutes == null || rawRoutes.isEmpty()) {
            return EMPTY;
        }
        Map<String, ActionPipeline> copy = new LinkedHashMap<String, ActionPipeline>(rawRoutes.size());
        for (Map.Entry<String, ActionPipeline> entry : rawRoutes.entrySet()) {
            String key = normalizeRouteKey(entry.getKey());
            ActionPipeline pipeline = entry.getValue();
            if (key != null && pipeline != null && !pipeline.isEmpty()) {
                copy.put(key, pipeline);
            }
        }
        if (copy.isEmpty()) {
            return EMPTY;
        }
        return new ActionRouteMap(Collections.unmodifiableMap(copy));
    }

    public static Builder builder() {
        return new Builder();
    }

    /**
     * 将外部/YAML 键位名归一化为规范路由键；无法识别返回 {@code null}。
     */
    public static String normalizeRouteKey(String raw) {
        if (StringUtil.isBlank(raw)) {
            return null;
        }
        String key = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_').replace(' ', '_');
        if ("all".equals(key) || "default".equals(key) || "*".equals(key) || "any".equals(key)) {
            return ROUTE_ALL;
        }
        if ("left".equals(key) || "left_click".equals(key)) {
            return ROUTE_LEFT;
        }
        if ("right".equals(key) || "right_click".equals(key)) {
            return ROUTE_RIGHT;
        }
        if ("shift_left".equals(key) || "shift_left_click".equals(key)) {
            return ROUTE_SHIFT_LEFT;
        }
        if ("shift_right".equals(key) || "shift_right_click".equals(key)) {
            return ROUTE_SHIFT_RIGHT;
        }
        if ("middle".equals(key) || "middle_click".equals(key)) {
            return ROUTE_MIDDLE;
        }
        if ("drop".equals(key) || "q".equals(key)) {
            return ROUTE_DROP;
        }
        if ("ctrl_drop".equals(key) || "control_drop".equals(key) || "ctrl_q".equals(key)) {
            return ROUTE_CTRL_DROP;
        }
        if ("swap_offhand".equals(key) || "offhand".equals(key) || "swap".equals(key) || "f".equals(key)) {
            return ROUTE_SWAP_OFFHAND;
        }
        if ("number_key".equals(key) || "number".equals(key) || "hotbar".equals(key)) {
            return ROUTE_NUMBER_KEY;
        }
        if ("double_click".equals(key) || "double".equals(key)) {
            return ROUTE_DOUBLE_CLICK;
        }
        // number_1 .. number_9（亦兼容 num_1..9 / hotbar_1..9 / 1..9）
        String digitPart = null;
        if (key.startsWith("number_")) {
            digitPart = key.substring("number_".length());
        } else if (key.startsWith("num_")) {
            digitPart = key.substring("num_".length());
        } else if (key.startsWith("hotbar_")) {
            digitPart = key.substring("hotbar_".length());
        } else if (key.length() == 1 && key.charAt(0) >= '1' && key.charAt(0) <= '9') {
            digitPart = key;
        }
        if (digitPart != null && digitPart.length() == 1
                && digitPart.charAt(0) >= '1' && digitPart.charAt(0) <= '9') {
            return "number_" + digitPart;
        }
        return null;
    }

    public boolean isEmpty() {
        return routes.isEmpty();
    }

    /** 返回全部路由项的只读映射。 */
    public Map<String, ActionPipeline> routes() {
        return routes;
    }

    /** 按点击类型解析命中的动作流水线（不携带热键下标）。 */
    public ActionPipeline resolve(ClickType clickType) {
        return resolve(clickType, -1);
    }

    /**
     * 按点击类型与热键下标（{@code 0..8}，非数字键传 {@code -1}）解析命中的动作流水线；
     * 无匹配路由时返回 {@code null}。
     */
    public ActionPipeline resolve(ClickType clickType, int hotbarButton) {
        if (routes.isEmpty()) {
            return null;
        }
        if (clickType == null) {
            return routes.get(ROUTE_ALL);
        }
        ClickKind kind = clickType.kind();
        ActionPipeline matched = null;
        if (kind == ClickKind.NUMBER_KEY) {
            if (hotbarButton >= 0 && hotbarButton <= 8) {
                matched = routes.get("number_" + (hotbarButton + 1));
            }
            if (matched == null) {
                matched = routes.get(ROUTE_NUMBER_KEY);
            }
        } else if (kind == ClickKind.DROP) {
            if (clickType.control()) {
                matched = routes.get(ROUTE_CTRL_DROP);
            }
            if (matched == null) {
                matched = routes.get(ROUTE_DROP);
            }
        } else if (kind == ClickKind.LEFT) {
            if (clickType.shift()) {
                matched = routes.get(ROUTE_SHIFT_LEFT);
            }
            if (matched == null) {
                matched = routes.get(ROUTE_LEFT);
            }
        } else if (kind == ClickKind.RIGHT) {
            if (clickType.shift()) {
                matched = routes.get(ROUTE_SHIFT_RIGHT);
            }
            if (matched == null) {
                matched = routes.get(ROUTE_RIGHT);
            }
        } else if (kind == ClickKind.MIDDLE) {
            matched = routes.get(ROUTE_MIDDLE);
        } else if (kind == ClickKind.SWAP_OFFHAND) {
            matched = routes.get(ROUTE_SWAP_OFFHAND);
        } else if (kind == ClickKind.DOUBLE_CLICK) {
            matched = routes.get(ROUTE_DOUBLE_CLICK);
        }
        if (matched != null) {
            return matched;
        }
        return routes.get(ROUTE_ALL);
    }

    /** 返回 {@code all} 兜底路由的流水线（不存在时返回 {@link ActionPipeline#EMPTY}）。 */
    public ActionPipeline allPipeline() {
        ActionPipeline p = routes.get(ROUTE_ALL);
        return p == null ? ActionPipeline.EMPTY : p;
    }

    /**
     * 转为可挂接到菜单符号的 {@link ClickHandler}（按点击瞬间的 {@link MenuContext#clickType()}
     * 与 {@link MenuContext#hotbarButton()} 动态路由并执行流水线）。
     */
    public ClickHandler toClickHandler(final Plugin plugin) {
        final ActionRouteMap self = this;
        return new ClickHandler() {
            @Override
            public void handle(Slot slot, MenuContext ctx) {
                if (ctx == null || self.isEmpty()) {
                    return;
                }
                ActionPipeline pipeline = self.resolve(ctx.clickType(), ctx.hotbarButton());
                if (pipeline != null && !pipeline.isEmpty()) {
                    pipeline.run(ActionBinder.toActionContext(plugin, ctx));
                }
            }
        };
    }

    /** {@link ActionRouteMap} 构建器。 */
    public static final class Builder {

        private final Map<String, ActionPipeline> entries = new LinkedHashMap<String, ActionPipeline>();

        public Builder route(String key, ActionPipeline pipeline) {
            String normalized = normalizeRouteKey(key);
            if (normalized != null && pipeline != null && !pipeline.isEmpty()) {
                entries.put(normalized, pipeline);
            }
            return this;
        }

        public Builder all(ActionPipeline pipeline) {
            return route(ROUTE_ALL, pipeline);
        }

        public ActionRouteMap build() {
            return ActionRouteMap.of(entries);
        }
    }
}
