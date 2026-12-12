package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.ActionContext;
import cn.yvmou.ylib.menu.ClickHandler;
import cn.yvmou.ylib.menu.ClickType;
import cn.yvmou.ylib.menu.MenuActions;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.MenuControl;
import cn.yvmou.ylib.menu.MenuSession;
import cn.yvmou.ylib.menu.Slot;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Map;

/**
 * 声明式动作的执行器与上下文适配器。
 * <p>
 * 保留 {@link #bind(List, MenuActions)} 供既有 {@link ActionSpec} 路径兼容，
 * 并提供 {@link #toActionContext(Plugin, MenuContext)} 供 {@link cn.yvmou.ylib.menu.action.ActionPipeline}
 * 与 {@link cn.yvmou.ylib.menu.action.ActionRouteMap} 统一适配 {@link MenuContext}。
 */
public final class ActionBinder implements ClickHandler {

    private final List<ActionSpec> actions;
    private final MenuActions host;

    ActionBinder(List<ActionSpec> actions, MenuActions host) {
        this.actions = Collections.unmodifiableList(new ArrayList<ActionSpec>(actions));
        this.host = host;
    }

    /** 把一组旧式 {@link ActionSpec} 包成点击回调；动作表为空时返回 {@code null}。 */
    public static ClickHandler bind(List<ActionSpec> actions, MenuActions host) {
        if (actions == null || actions.isEmpty()) {
            return null;
        }
        return new ActionBinder(actions, host);
    }

    /** 将 {@link MenuContext} 统一适配为 {@link ActionContext}（自动携带归属插件与全部 v2 扩展能力）。 */
    public static ActionContext toActionContext(Plugin plugin, MenuContext ctx) {
        if (ctx == null) {
            throw new IllegalArgumentException("MenuContext cannot be null");
        }
        return new BinderContext(plugin, ctx);
    }

    /** 去掉命令前导斜杠（支持 {@code /home} 与 {@code home}）。 */
    public static String stripSlash(String command) {
        if (command == null) {
            return "";
        }
        String trimmed = command.trim();
        int start = 0;
        while (start < trimmed.length() && trimmed.charAt(start) == '/') {
            start++;
        }
        return trimmed.substring(start);
    }

    @Override
    public void handle(Slot slot, MenuContext ctx) {
        ActionContext context = toActionContext(ctx == null ? null : ctx.plugin(), ctx);
        for (ActionSpec action : actions) {
            try {
                run(action, context);
            } catch (RuntimeException failure) {
                MenuLog.warn(context.plugin(), "声明式动作执行失败: " + action.kind() + " -> " + failure);
            }
        }
    }

    private void run(ActionSpec action, ActionContext ctx) {
        Player viewer = ctx.viewer();
        MenuActions target = host != null ? host : MenuActionsHolder.get(ctx.plugin());
        switch (action.kind()) {
            case MESSAGE:
                target.message(viewer, substitute(action.argument(), ctx));
                return;
            case PLAYER_COMMAND:
                target.playerCommand(viewer, stripSlash(substitute(action.argument(), ctx)));
                return;
            case CONSOLE_COMMAND:
                target.consoleCommand(stripSlash(substitute(action.argument(), ctx)));
                return;
            case OPEN_MENU:
                target.openMenu(viewer, substitute(action.argument(), ctx));
                return;
            case CLOSE:
                ctx.close();
                return;
            case REFRESH:
                ctx.refresh();
                return;
            case REFRESH_TITLE:
                ctx.refreshTitle();
                return;
            case NEXT_PAGE:
                ctx.page(ctx.page() + 1);
                ctx.refresh();
                return;
            case PREV_PAGE:
                if (ctx.page() > 0) {
                    ctx.page(ctx.page() - 1);
                    ctx.refresh();
                }
                return;
            case ACTIONBAR:
                target.actionBar(viewer, substitute(action.argument(), ctx));
                return;
            case SOUND:
                target.sound(viewer, substitute(action.argument(), ctx), 1.0F, 1.0F);
                return;
            case TITLE:
                target.title(viewer, substitute(action.argument(), ctx), "", 10, 40, 10);
                return;
            default:
                MenuLog.warn(ctx.plugin(), "旧式 ActionBinder 未实现的动作类型（请使用 MenuActionParser）: " + action.kind());
        }
    }

    private static String substitute(String text, ActionContext ctx) {
        if (text == null) {
            return "";
        }
        String resolved = ctx.resolveText(text);
        return resolved == null ? "" : resolved;
    }

    /** {@link MenuContext} → {@link ActionContext} 统一适配器。 */
    private static final class BinderContext implements ActionContext {

        private final Plugin explicitPlugin;
        private final MenuContext ctx;

        BinderContext(Plugin explicitPlugin, MenuContext ctx) {
            this.explicitPlugin = explicitPlugin;
            this.ctx = ctx;
        }

        @Override
        public Player viewer() {
            return ctx.viewer();
        }

        @Override
        public MenuSession session() {
            return ctx.session();
        }

        @Override
        public int page() {
            return ctx.page();
        }

        @Override
        public void page(int page) {
            ctx.page(page);
        }

        @Override
        public InventoryClickEvent event() {
            return ctx.event();
        }

        @Override
        public void close() {
            MenuControl control = ctx.menu();
            if (control != null) {
                control.close();
            }
        }

        @Override
        public void refresh() {
            MenuControl control = ctx.menu();
            if (control != null) {
                control.refresh();
            }
        }

        @Override
        public MenuContext menuContext() {
            return ctx;
        }

        @Override
        public MenuControl menu() {
            return ctx.menu();
        }

        @Override
        public Slot slot() {
            return ctx.slot();
        }

        @Override
        public ClickType clickType() {
            return ctx.clickType();
        }

        @Override
        public Map<String, String> args() {
            Map<String, String> current = ctx.args();
            return current == null ? Collections.<String, String>emptyMap() : current;
        }

        @Override
        public Plugin plugin() {
            return explicitPlugin != null ? explicitPlugin : ctx.plugin();
        }

        @Override
        public int pageCount() {
            return ctx.pageCount();
        }

        @Override
        public int layoutIndex() {
            return ctx.layoutIndex();
        }

        @Override
        public int layoutCount() {
            return ctx.layoutCount();
        }

        @Override
        public String resolveText(String raw) {
            if (raw == null || raw.isEmpty()) {
                return raw;
            }
            String resolved = ctx.resolveText(raw);
            if (explicitPlugin != null && ctx.plugin() == null) {
                resolved = MenuSpiRegistry.resolvePlaceholders(explicitPlugin, ctx.viewer(), resolved, ctx);
            }
            return resolved;
        }

        @Override
        public void refreshSymbol(String symbol) {
            MenuControl control = ctx.menu();
            if (control != null) {
                control.refreshSymbol(symbol);
            }
        }

        @Override
        public void refreshSlots(int... slots) {
            MenuControl control = ctx.menu();
            if (control != null) {
                control.refreshSlots(slots);
            }
        }

        @Override
        public void refreshTitle() {
            MenuControl control = ctx.menu();
            if (control != null) {
                control.refreshTitle();
            }
        }

        @Override
        public void switchLayout(int index) {
            MenuControl control = ctx.menu();
            if (control != null) {
                control.switchLayout(index);
            }
        }

        @Override
        public void openMenu(String menuId, Map<String, String> args) {
            Player player = ctx.viewer();
            if (player == null || menuId == null || menuId.trim().isEmpty()) {
                return;
            }
            Map<String, String> safeArgs = args == null ? Collections.<String, String>emptyMap() : args;
            MenuActionsHolder.get(plugin()).openMenu(player, menuId, safeArgs);
        }
    }
}
