package cn.yvmou.ylib.menu.action;

import cn.yvmou.ylib.menu.ActionContext;
import cn.yvmou.ylib.menu.ClickType;
import cn.yvmou.ylib.menu.Items;
import cn.yvmou.ylib.menu.MenuContext;
import cn.yvmou.ylib.menu.MenuControl;
import cn.yvmou.ylib.menu.MenuItemSpec;
import cn.yvmou.ylib.menu.MenuSession;
import cn.yvmou.ylib.menu.Slot;
import cn.yvmou.ylib.menu.condition.ConditionEval;
import cn.yvmou.ylib.menu.condition.MenuCondition;
import cn.yvmou.ylib.menu.condition.MenuConditions;
import cn.yvmou.ylib.menu.internal.ActionBinder;
import cn.yvmou.ylib.menu.internal.MenuActionsHolder;
import cn.yvmou.ylib.menu.internal.MenuLog;
import cn.yvmou.ylib.menu.spi.MenuEconomyProvider;
import cn.yvmou.ylib.menu.spi.MenuSpiRegistry;
import cn.yvmou.ylib.utils.StringUtil;
import org.bukkit.Location;
import org.bukkit.World;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.PlayerInventory;
import org.bukkit.plugin.Plugin;

import java.util.ArrayList;
import java.util.Collections;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ThreadLocalRandom;

/**
 * 开箱内置动作工厂集合。
 * <ul>
 *   <li>反馈：{@code message}、{@code actionbar}、{@code title}、{@code sound}</li>
 *   <li>命令：{@code player_command}、{@code console_command}</li>
 *   <li>导航与刷新：{@code open_menu}、{@code close}、{@code refresh}、{@code refresh_title}、{@code page}（含 {@code next_page}/{@code prev_page}）、{@code layout}</li>
 *   <li>流程控制：{@code delay}、{@code if}、{@code break}、{@code chance}、{@code random}</li>
 *   <li>状态与资产：{@code set_meta}、{@code remove_meta}、{@code inc_meta}、{@code give_item}、{@code take_item}、{@code give_money}、{@code take_money}</li>
 * </ul>
 */
public final class BuiltinMenuActions {

    private static final Map<String, ActionFactory> BUILTINS = buildRegistry();

    private BuiltinMenuActions() {
    }

    /** 按规范化类型名或别名查找内置动作工厂；不存在返回 {@code null}。 */
    public static ActionFactory factoryOf(String type) {
        String normalized = normalizeKey(type);
        return normalized == null ? null : BUILTINS.get(normalized);
    }

    /** 判断指定类型名或别名是否为内置动作。 */
    public static boolean isBuiltin(String type) {
        return factoryOf(type) != null;
    }

    /** 使用内置工厂直接解析一条动作；非内置类型或配置无效返回 {@code null}。 */
    public static MenuAction create(Plugin plugin, String type, Map<String, Object> raw) {
        ActionFactory factory = factoryOf(type);
        if (factory == null) {
            return null;
        }
        return factory.parse(plugin, raw == null ? Collections.<String, Object>emptyMap() : raw);
    }

    // ---------- 编程式常用构造 ----------

    /** 发送聊天消息动作。 */
    public static MenuAction message(final String text) {
        return new MenuAction() {
            @Override
            public ActionResult execute(ActionContext ctx) {
                Player viewer = ctx.viewer();
                if (viewer != null && text != null) {
                    MenuActionsHolder.get(ctx.plugin()).message(viewer, resolve(ctx, text));
                }
                return ActionResult.CONTINUE;
            }
        };
    }

    /** 关闭当前菜单动作。 */
    public static MenuAction close() {
        return new MenuAction() {
            @Override
            public ActionResult execute(ActionContext ctx) {
                ctx.close();
                return ActionResult.CONTINUE;
            }
        };
    }

    /** 延迟动作。 */
    public static MenuAction delay(final long ticks, final boolean requireOpen) {
        return new MenuAction() {
            @Override
            public ActionResult execute(ActionContext ctx) {
                return ActionResult.delay(ticks, requireOpen);
            }
        };
    }

    /** 中止流水线动作。 */
    public static MenuAction breakAction() {
        return new MenuAction() {
            @Override
            public ActionResult execute(ActionContext ctx) {
                return ActionResult.BREAK;
            }
        };
    }

    /** 条件分支动作（通过 {@link ActionResult#inline(ActionPipeline)} 支持分支内含 {@code delay}/{@code break}）。 */
    public static MenuAction conditional(final MenuCondition condition,
                                         final ActionPipeline thenPipeline,
                                         final ActionPipeline elsePipeline) {
        final MenuCondition cond = condition == null ? MenuCondition.ALWAYS_TRUE : condition;
        final ActionPipeline onTrue = thenPipeline == null ? ActionPipeline.EMPTY : thenPipeline;
        final ActionPipeline onFalse = elsePipeline == null ? ActionPipeline.EMPTY : elsePipeline;
        return new MenuAction() {
            @Override
            public ActionResult execute(ActionContext ctx) {
                boolean matched = cond.test(asMenuContext(ctx));
                return matched ? ActionResult.inline(onTrue) : ActionResult.inline(onFalse);
            }
        };
    }

    // ---------- 内置工厂注册表 ----------

    private static Map<String, ActionFactory> buildRegistry() {
        Map<String, ActionFactory> map = new HashMap<String, ActionFactory>();

        registerAliases(map, messageFactory(), "message", "msg", "tell", "chat");
        registerAliases(map, actionBarFactory(), "actionbar", "action_bar", "ab");
        registerAliases(map, titleFactory(), "title");
        registerAliases(map, soundFactory(), "sound", "play_sound");

        registerAliases(map, playerCommandFactory(), "player_command", "command", "cmd", "player");
        registerAliases(map, consoleCommandFactory(), "console_command", "console", "ccmd");

        registerAliases(map, openMenuFactory(), "open_menu", "open", "menu");
        registerAliases(map, closeFactory(), "close");
        registerAliases(map, refreshFactory(), "refresh", "update");
        registerAliases(map, refreshTitleFactory(), "refresh_title", "update_title");
        registerAliases(map, pageFactory(null), "page");
        registerAliases(map, pageFactory("next"), "next_page");
        registerAliases(map, pageFactory("prev"), "prev_page");
        registerAliases(map, layoutFactory(), "layout");

        registerAliases(map, delayFactory(), "delay", "wait", "sleep");
        registerAliases(map, ifFactory(), "if", "condition", "cond");
        registerAliases(map, breakFactory(), "break", "stop", "return");
        registerAliases(map, chanceFactory(), "chance", "probability", "prob");
        registerAliases(map, randomFactory(), "random", "random_action", "pick");

        registerAliases(map, setMetaFactory(), "set_meta", "meta_set", "put_meta");
        registerAliases(map, removeMetaFactory(), "remove_meta", "del_meta", "delete_meta", "unset_meta");
        registerAliases(map, incMetaFactory(), "inc_meta", "add_meta", "increment_meta");

        registerAliases(map, giveItemFactory(), "give_item", "give");
        registerAliases(map, takeItemFactory(), "take_item", "take", "remove_item");
        registerAliases(map, giveMoneyFactory(), "give_money", "deposit", "add_money");
        registerAliases(map, takeMoneyFactory(), "take_money", "withdraw", "remove_money");

        return Collections.unmodifiableMap(map);
    }

    private static void registerAliases(Map<String, ActionFactory> map, ActionFactory factory, String... names) {
        for (String name : names) {
            map.put(name, factory);
        }
    }

    // ---------- 1. 反馈类 ----------

    private static ActionFactory messageFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                Object value = firstNonNull(raw, "text", "message", "msg", "tell", "chat", "value");
                final List<String> lines = toLineList(value);
                if (lines.isEmpty()) {
                    return null;
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer == null) {
                            return ActionResult.CONTINUE;
                        }
                        Plugin owner = effectivePlugin(plugin, ctx);
                        for (String line : lines) {
                            MenuActionsHolder.get(owner).message(viewer, resolve(ctx, line));
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory actionBarFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                final String text = stringOf(firstNonNull(raw, "text", "message", "actionbar", "action_bar", "ab", "value"));
                if (text == null) {
                    return null;
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer != null) {
                            MenuActionsHolder.get(effectivePlugin(plugin, ctx)).actionBar(viewer, resolve(ctx, text));
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory titleFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                String mainTitle = stringOf(firstNonNull(raw, "title", "main", "value"));
                String subtitle = stringOf(firstNonNull(raw, "subtitle", "sub_title", "sub"));
                if (mainTitle == null && subtitle == null) {
                    return null;
                }
                if (subtitle == null && mainTitle != null) {
                    int sep = mainTitle.indexOf('\n');
                    if (sep >= 0) {
                        subtitle = mainTitle.substring(sep + 1);
                        mainTitle = mainTitle.substring(0, sep);
                    } else {
                        int pipe = mainTitle.indexOf(" | ");
                        if (pipe >= 0) {
                            subtitle = mainTitle.substring(pipe + 3);
                            mainTitle = mainTitle.substring(0, pipe);
                        }
                    }
                }
                final String titleExpr = mainTitle == null ? "" : mainTitle;
                final String subtitleExpr = subtitle == null ? "" : subtitle;
                final int fadeIn = intOrDefault(firstNonNull(raw, "fade_in", "fadeIn"), 10);
                final int stay = intOrDefault(firstNonNull(raw, "stay"), 40);
                final int fadeOut = intOrDefault(firstNonNull(raw, "fade_out", "fadeOut"), 10);
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer != null) {
                            MenuActionsHolder.get(effectivePlugin(plugin, ctx)).title(
                                    viewer, resolve(ctx, titleExpr), resolve(ctx, subtitleExpr),
                                    fadeIn, stay, fadeOut);
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory soundFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                String soundRaw = stringOf(firstNonNull(raw, "sound", "play_sound", "name", "value"));
                if (StringUtil.isBlank(soundRaw)) {
                    return null;
                }
                String soundName = soundRaw.trim();
                Float explicitVol = tryParseFloat(raw.get("volume"));
                Float explicitPitch = tryParseFloat(raw.get("pitch"));

                float vol = explicitVol != null ? explicitVol.floatValue() : 1.0F;
                float pitch = explicitPitch != null ? explicitPitch.floatValue() : 1.0F;

                // 支持简写 "ui.button.click 0.7 1.2" 或 "UI_BUTTON_CLICK,0.8,1.2"
                if (explicitVol == null && explicitPitch == null) {
                    String[] parts = soundName.indexOf(',') >= 0
                            ? soundName.split(",")
                            : soundName.split("\\s+");
                    if (parts.length >= 2) {
                        Float p1 = tryParseFloat(parts[1]);
                        if (p1 != null) {
                            soundName = parts[0].trim();
                            vol = p1.floatValue();
                            if (parts.length >= 3) {
                                Float p2 = tryParseFloat(parts[2]);
                                if (p2 != null) {
                                    pitch = p2.floatValue();
                                }
                            }
                        }
                    }
                }
                final String finalSound = soundName;
                final float finalVol = vol;
                final float finalPitch = pitch;
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer != null) {
                            MenuActionsHolder.get(effectivePlugin(plugin, ctx))
                                    .sound(viewer, resolve(ctx, finalSound), finalVol, finalPitch);
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    // ---------- 2. 命令类 ----------

    private static ActionFactory playerCommandFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                Object val = firstNonNull(raw, "command", "cmd", "player_command", "player", "value");
                final List<String> commands = toLineList(val);
                if (commands.isEmpty()) {
                    return null;
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer == null) {
                            return ActionResult.CONTINUE;
                        }
                        Plugin owner = effectivePlugin(plugin, ctx);
                        for (String cmd : commands) {
                            String clean = ActionBinder.stripSlash(resolve(ctx, cmd));
                            if (!clean.isEmpty()) {
                                MenuActionsHolder.get(owner).playerCommand(viewer, clean);
                            }
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory consoleCommandFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                Object val = firstNonNull(raw, "command", "cmd", "console_command", "console", "ccmd", "value");
                final List<String> commands = toLineList(val);
                if (commands.isEmpty()) {
                    return null;
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Plugin owner = effectivePlugin(plugin, ctx);
                        for (String cmd : commands) {
                            String clean = ActionBinder.stripSlash(resolve(ctx, cmd));
                            if (!clean.isEmpty()) {
                                MenuActionsHolder.get(owner).consoleCommand(clean);
                            }
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    // ---------- 3. 导航与刷新 ----------

    private static ActionFactory openMenuFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                final String menuExpr = stringOf(firstNonNull(raw, "menu", "id", "target", "open_menu", "open", "value"));
                if (StringUtil.isBlank(menuExpr)) {
                    return null;
                }
                final Map<String, String> argTemplates = extractStringMap(raw.get("args"));
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer == null) {
                            return ActionResult.CONTINUE;
                        }
                        String targetMenu = resolve(ctx, menuExpr).trim();
                        if (targetMenu.isEmpty()) {
                            return ActionResult.CONTINUE;
                        }
                        Map<String, String> resolvedArgs;
                        if (argTemplates.isEmpty()) {
                            resolvedArgs = Collections.emptyMap();
                        } else {
                            resolvedArgs = new LinkedHashMap<String, String>(argTemplates.size());
                            for (Map.Entry<String, String> entry : argTemplates.entrySet()) {
                                resolvedArgs.put(resolve(ctx, entry.getKey()), resolve(ctx, entry.getValue()));
                            }
                        }
                        MenuActionsHolder.get(effectivePlugin(plugin, ctx))
                                .openMenu(viewer, targetMenu, resolvedArgs);
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory closeFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                return close();
            }
        };
    }

    private static ActionFactory refreshFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                final List<String> symbols = toLineList(firstNonNull(raw, "symbols", "symbol"));
                final int[] slots = toIntArray(firstNonNull(raw, "slots", "slot"));
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        if (!symbols.isEmpty()) {
                            for (String sym : symbols) {
                                String resolved = resolve(ctx, sym);
                                if (!resolved.isEmpty()) {
                                    ctx.refreshSymbol(resolved);
                                }
                            }
                        } else if (slots.length > 0) {
                            ctx.refreshSlots(slots);
                        } else {
                            ctx.refresh();
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory refreshTitleFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        ctx.refreshTitle();
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory pageFactory(final String forcedMode) {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                final String modeExpr = forcedMode != null
                        ? forcedMode
                        : stringOf(firstNonNull(raw, "mode", "action", "op", "page", "value"));
                final String indexExpr = stringOf(firstNonNull(raw, "index", "target", "page", "value"));

                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        String resolvedMode = forcedMode != null
                                ? forcedMode
                                : (StringUtil.isBlank(modeExpr) ? "next" : resolve(ctx, modeExpr).trim());
                        String mode;
                        String targetStr;
                        Double directNum = ConditionEval.tryParseNumber(resolvedMode);
                        if (directNum != null) {
                            mode = "set";
                            targetStr = resolvedMode;
                        } else {
                            String norm = resolvedMode.toLowerCase(Locale.ROOT);
                            mode = "previous".equals(norm) ? "prev" : norm;
                            targetStr = indexExpr == null ? null : resolve(ctx, indexExpr).trim();
                        }

                        int current = ctx.page();
                        int count = ctx.pageCount();
                        if ("next".equals(mode)) {
                            if (count <= 0 || current + 1 < count) {
                                ctx.page(current + 1);
                                ctx.refresh();
                            }
                        } else if ("prev".equals(mode)) {
                            if (current > 0) {
                                ctx.page(current - 1);
                                ctx.refresh();
                            }
                        } else if ("first".equals(mode)) {
                            if (current != 0) {
                                ctx.page(0);
                            }
                            ctx.refresh();
                        } else if ("last".equals(mode)) {
                            if (count > 0) {
                                ctx.page(count - 1);
                                ctx.refresh();
                            }
                        } else if ("set".equals(mode) && targetStr != null) {
                            Double parsed = ConditionEval.tryParseNumber(targetStr);
                            if (parsed != null) {
                                int target = Math.max(0, parsed.intValue());
                                if (count > 0) {
                                    target = Math.min(count - 1, target);
                                }
                                ctx.page(target);
                                ctx.refresh();
                            }
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory layoutFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                final String modeExpr = stringOf(firstNonNull(raw, "mode", "action", "op", "layout", "value"));
                final String indexExpr = stringOf(firstNonNull(raw, "index", "target", "layout", "value"));
                final boolean wrap = Boolean.TRUE.equals(parseBoolean(raw.get("wrap")));

                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        String resolvedMode = StringUtil.isBlank(modeExpr) ? "next" : resolve(ctx, modeExpr).trim();
                        String mode;
                        String targetStr;
                        Double directNum = ConditionEval.tryParseNumber(resolvedMode);
                        if (directNum != null) {
                            mode = "set";
                            targetStr = resolvedMode;
                        } else {
                            String norm = resolvedMode.toLowerCase(Locale.ROOT);
                            mode = "previous".equals(norm) ? "prev" : norm;
                            targetStr = indexExpr == null ? null : resolve(ctx, indexExpr).trim();
                        }

                        int count = Math.max(1, ctx.layoutCount());
                        int current = ctx.layoutIndex();
                        int target = current;
                        if ("next".equals(mode)) {
                            if (current + 1 < count) {
                                target = current + 1;
                            } else if (wrap) {
                                target = 0;
                            }
                        } else if ("prev".equals(mode)) {
                            if (current > 0) {
                                target = current - 1;
                            } else if (wrap) {
                                target = count - 1;
                            }
                        } else if ("first".equals(mode)) {
                            target = 0;
                        } else if ("last".equals(mode)) {
                            target = count - 1;
                        } else if ("set".equals(mode) && targetStr != null) {
                            Double parsed = ConditionEval.tryParseNumber(targetStr);
                            if (parsed != null) {
                                target = Math.max(0, Math.min(count - 1, parsed.intValue()));
                            }
                        }
                        if (target != current || "set".equals(mode)) {
                            ctx.switchLayout(target);
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    // ---------- 4. 流程控制 ----------

    private static ActionFactory delayFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                Object ticksObj = firstNonNull(raw, "ticks", "delay", "wait", "sleep", "value");
                Boolean reqOpen = parseBoolean(firstNonNull(raw, "require_open", "requireOpen"));
                final boolean requireOpen = reqOpen == null ? true : reqOpen.booleanValue();

                if (ticksObj instanceof Number) {
                    return delay(Math.max(0L, ((Number) ticksObj).longValue()), requireOpen);
                }
                final String ticksExpr = ticksObj == null ? "1" : String.valueOf(ticksObj).trim();
                Double literal = ConditionEval.tryParseNumber(ticksExpr);
                if (literal != null) {
                    return delay(Math.max(0L, literal.longValue()), requireOpen);
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Double resolved = ConditionEval.tryParseNumber(resolve(ctx, ticksExpr));
                        long ticks = resolved == null ? 1L : Math.max(0L, resolved.longValue());
                        return ActionResult.delay(ticks, requireOpen);
                    }
                };
            }
        };
    }

    private static ActionFactory ifFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                Object condRaw = firstNonNull(raw, "condition", "cond", "if");
                if (condRaw == null) {
                    MenuLog.warn(plugin, "if 动作缺少 condition 字段，已跳过");
                    return null;
                }
                MenuCondition condition = MenuConditions.parse(plugin, condRaw);
                ActionPipeline thenPipeline = MenuActionParser.parsePipeline(
                        plugin, firstNonNull(raw, "then", "actions", "true"));
                ActionPipeline elsePipeline = MenuActionParser.parsePipeline(
                        plugin, firstNonNull(raw, "else", "deny", "false"));
                return conditional(condition, thenPipeline, elsePipeline);
            }
        };
    }

    private static ActionFactory breakFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                return breakAction();
            }
        };
    }

    private static ActionFactory chanceFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                final Object probObj = firstNonNull(raw, "chance", "probability", "prob", "rate", "value");
                if (probObj == null) {
                    MenuLog.warn(plugin, "chance 动作缺少概率值，已跳过");
                    return null;
                }
                final ActionPipeline thenPipeline = MenuActionParser.parsePipeline(
                        plugin, firstNonNull(raw, "then", "actions", "true"));
                final ActionPipeline elsePipeline = MenuActionParser.parsePipeline(
                        plugin, firstNonNull(raw, "else", "deny", "false"));
                final String probText = String.valueOf(probObj).trim();
                final boolean dynamic = !(probObj instanceof Number)
                        && (probText.indexOf('{') >= 0
                        || (probText.indexOf('%') >= 0 && !probText.endsWith("%"))
                        || probText.indexOf('%') != probText.lastIndexOf('%'));
                final double staticProb = dynamic ? 0.0D : ConditionEval.parseProbability(probObj);

                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        double prob = dynamic
                                ? ConditionEval.parseProbability(resolve(ctx, probText))
                                : staticProb;
                        boolean hit = prob >= 1.0D || (prob > 0.0D && ThreadLocalRandom.current().nextDouble() < prob);
                        return hit ? ActionResult.inline(thenPipeline) : ActionResult.inline(elsePipeline);
                    }
                };
            }
        };
    }

    private static ActionFactory randomFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                Object entriesObj = firstNonNull(raw, "actions", "choices", "options", "list", "random", "value");
                if (!(entriesObj instanceof List)) {
                    MenuLog.warn(plugin, "random 动作缺少列表参数，已跳过");
                    return null;
                }
                List<?> rawList = (List<?>) entriesObj;
                if (rawList.isEmpty()) {
                    return null;
                }
                final List<ActionPipeline> branches = new ArrayList<ActionPipeline>(rawList.size());
                final List<Double> weights = new ArrayList<Double>(rawList.size());
                boolean hasCustomWeight = false;
                double totalWeight = 0.0D;

                for (Object item : rawList) {
                    if (item == null) {
                        continue;
                    }
                    double weight = 1.0D;
                    ActionPipeline branch = ActionPipeline.EMPTY;
                    if (item instanceof List) {
                        branch = MenuActionParser.parsePipeline(plugin, item);
                    } else if (item instanceof Map) {
                        Map<?, ?> entryMap = (Map<?, ?>) item;
                        Object weightObj = entryMap.get("weight");
                        if (weightObj != null) {
                            Double parsedWeight = ConditionEval.tryParseNumber(String.valueOf(weightObj));
                            if (parsedWeight != null && parsedWeight.doubleValue() > 0.0D) {
                                weight = parsedWeight.doubleValue();
                                hasCustomWeight = true;
                            }
                        }
                        if (entryMap.containsKey("actions") || entryMap.containsKey("then") || entryMap.containsKey("action")) {
                            Object sub = entryMap.get("actions");
                            if (sub == null) {
                                sub = entryMap.get("then");
                            }
                            if (sub == null) {
                                sub = entryMap.get("action");
                            }
                            branch = MenuActionParser.parsePipeline(plugin, sub);
                        } else {
                            MenuAction single = MenuActionParser.parseAction(plugin, item);
                            branch = single == null ? ActionPipeline.EMPTY : ActionPipeline.of(single);
                        }
                    } else {
                        MenuAction single = MenuActionParser.parseAction(plugin, item);
                        branch = single == null ? ActionPipeline.EMPTY : ActionPipeline.of(single);
                    }
                    if (!branch.isEmpty()) {
                        branches.add(branch);
                        weights.add(Double.valueOf(weight));
                        totalWeight += weight;
                    }
                }
                if (branches.isEmpty()) {
                    return null;
                }
                final boolean weighted = hasCustomWeight;
                final double weightSum = totalWeight;
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        if (!weighted || weightSum <= 0.0D) {
                            int idx = ThreadLocalRandom.current().nextInt(branches.size());
                            return ActionResult.inline(branches.get(idx));
                        }
                        double roll = ThreadLocalRandom.current().nextDouble() * weightSum;
                        double acc = 0.0D;
                        for (int i = 0; i < branches.size(); i++) {
                            acc += weights.get(i).doubleValue();
                            if (roll < acc) {
                                return ActionResult.inline(branches.get(i));
                            }
                        }
                        return ActionResult.inline(branches.get(branches.size() - 1));
                    }
                };
            }
        };
    }

    // ---------- 5. 状态与资产 ----------

    private static ActionFactory setMetaFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                String key = stringOf(raw.get("key"));
                Object valObj = raw.get("value");
                if (StringUtil.isBlank(key)) {
                    String shorthand = stringOf(firstNonNull(raw, "set_meta", "meta_set", "put_meta", "value"));
                    if (StringUtil.isBlank(shorthand)) {
                        return null;
                    }
                    String trimmed = shorthand.trim();
                    int sep = trimmed.indexOf('=');
                    if (sep < 0) {
                        sep = trimmed.indexOf(' ');
                    }
                    if (sep <= 0) {
                        return null;
                    }
                    key = trimmed.substring(0, sep).trim();
                    valObj = trimmed.substring(sep + 1).trim();
                }
                final String keyExpr = key.trim();
                final Object valueTemplate = valObj;
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        MenuSession session = ctx.session();
                        if (session == null) {
                            return ActionResult.CONTINUE;
                        }
                        String resolvedKey = resolve(ctx, keyExpr).trim();
                        if (resolvedKey.isEmpty()) {
                            return ActionResult.CONTINUE;
                        }
                        Object finalVal = valueTemplate instanceof String
                                ? resolve(ctx, (String) valueTemplate)
                                : valueTemplate;
                        session.put(resolvedKey, finalVal);
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory removeMetaFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                final String keyExpr = stringOf(firstNonNull(raw, "key", "remove_meta", "del_meta", "delete_meta", "unset_meta", "value"));
                if (StringUtil.isBlank(keyExpr)) {
                    return null;
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        MenuSession session = ctx.session();
                        if (session != null) {
                            String resolvedKey = resolve(ctx, keyExpr).trim();
                            if (!resolvedKey.isEmpty()) {
                                session.remove(resolvedKey);
                            }
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory incMetaFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(Plugin plugin, Map<String, Object> raw) {
                String key = stringOf(raw.get("key"));
                Object deltaObj = firstNonNull(raw, "delta", "amount", "by");
                if (key != null && deltaObj == null && raw.containsKey("value")) {
                    deltaObj = raw.get("value");
                }
                if (StringUtil.isBlank(key)) {
                    String shorthand = stringOf(firstNonNull(raw, "inc_meta", "add_meta", "increment_meta", "value"));
                    if (StringUtil.isBlank(shorthand)) {
                        return null;
                    }
                    String[] parts = shorthand.trim().split("\\s+");
                    key = parts[0].trim();
                    if (parts.length >= 2 && deltaObj == null) {
                        deltaObj = parts[1].trim();
                    }
                }
                if (StringUtil.isBlank(key)) {
                    return null;
                }
                final String keyExpr = key.trim();
                final String deltaExpr = deltaObj == null ? "1" : String.valueOf(deltaObj).trim();
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        MenuSession session = ctx.session();
                        if (session == null) {
                            return ActionResult.CONTINUE;
                        }
                        String resolvedKey = resolve(ctx, keyExpr).trim();
                        if (resolvedKey.isEmpty()) {
                            return ActionResult.CONTINUE;
                        }
                        Double delta = ConditionEval.tryParseNumber(resolve(ctx, deltaExpr));
                        session.increment(resolvedKey, delta == null ? 1.0D : delta.doubleValue());
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory giveItemFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                Object itemObj = firstNonNull(raw, "item", "give_item", "give", "material", "expr", "value");
                if (itemObj == null) {
                    MenuLog.warn(plugin, "give_item 动作缺少 item 参数，已跳过");
                    return null;
                }
                Object amountObj = firstNonNull(raw, "amount", "count");
                Boolean dropObj = parseBoolean(firstNonNull(raw, "drop_overflow", "dropOverflow"));
                final boolean dropOverflow = dropObj == null ? true : dropObj.booleanValue();

                if (itemObj instanceof Map) {
                    final Items itemSpec = MenuItemSpec.parseItem(plugin, (Map<?, ?>) itemObj, null);
                    if (itemSpec == null) {
                        return null;
                    }
                    final String amountExpr = amountObj == null ? null : String.valueOf(amountObj).trim();
                    return new MenuAction() {
                        @Override
                        public ActionResult execute(ActionContext ctx) {
                            Player viewer = ctx.viewer();
                            if (viewer == null || viewer.getInventory() == null) {
                                return ActionResult.CONTINUE;
                            }
                            Plugin owner = effectivePlugin(plugin, ctx);
                            MenuContext mc = asMenuContext(ctx);
                            String name = itemSpec.name() == null ? null : resolve(ctx, itemSpec.name());
                            List<String> lore = null;
                            if (itemSpec.lore() != null) {
                                lore = new ArrayList<String>(itemSpec.lore().size());
                                for (String line : itemSpec.lore()) {
                                    lore.add(resolve(ctx, line));
                                }
                            }
                            ItemStack template = itemSpec.render(mc, name, lore, owner);
                            if (template == null) {
                                return ActionResult.CONTINUE;
                            }
                            int total = template.getAmount();
                            if (amountExpr != null) {
                                Double parsed = ConditionEval.tryParseNumber(resolve(ctx, amountExpr));
                                if (parsed != null) {
                                    total = parsed.intValue();
                                }
                            }
                            giveStacks(viewer, template, Math.max(1, total), dropOverflow);
                            return ActionResult.CONTINUE;
                        }
                    };
                }

                String exprRaw = String.valueOf(itemObj).trim();
                String amountExpr = amountObj == null ? null : String.valueOf(amountObj).trim();
                if (amountExpr == null) {
                    int lastSpace = exprRaw.lastIndexOf(' ');
                    if (lastSpace > 0 && lastSpace < exprRaw.length() - 1) {
                        Double tail = ConditionEval.tryParseNumber(exprRaw.substring(lastSpace + 1).trim());
                        if (tail != null && tail.intValue() > 0) {
                            exprRaw = exprRaw.substring(0, lastSpace).trim();
                            amountExpr = String.valueOf(tail.intValue());
                        }
                    }
                }
                final String expr = exprRaw;
                final String finalAmountExpr = amountExpr == null ? "1" : amountExpr;
                if (expr.isEmpty()) {
                    return null;
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer == null || viewer.getInventory() == null) {
                            return ActionResult.CONTINUE;
                        }
                        Plugin owner = effectivePlugin(plugin, ctx);
                        MenuContext mc = asMenuContext(ctx);
                        Double parsedAmt = ConditionEval.tryParseNumber(resolve(ctx, finalAmountExpr));
                        int amount = parsedAmt == null ? 1 : parsedAmt.intValue();
                        if (amount <= 0) {
                            return ActionResult.CONTINUE;
                        }
                        ItemStack template = MenuItemSpec.resolveExpr(owner, resolve(ctx, expr), 1, mc);
                        if (template == null) {
                            MenuLog.warn(owner, "give_item 无法解析物品表达式: '" + expr + "'");
                            return ActionResult.CONTINUE;
                        }
                        giveStacks(viewer, template, amount, dropOverflow);
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory takeItemFactory() {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                Object itemObj = firstNonNull(raw, "item", "take_item", "take", "remove_item", "material", "expr", "value");
                if (itemObj == null) {
                    MenuLog.warn(plugin, "take_item 动作缺少 item 参数，已跳过");
                    return null;
                }
                String exprRaw = String.valueOf(itemObj).trim();
                Object amountObj = firstNonNull(raw, "amount", "count");
                String amountExpr = amountObj == null ? null : String.valueOf(amountObj).trim();
                if (amountExpr == null) {
                    int lastSpace = exprRaw.lastIndexOf(' ');
                    if (lastSpace > 0 && lastSpace < exprRaw.length() - 1) {
                        Double tail = ConditionEval.tryParseNumber(exprRaw.substring(lastSpace + 1).trim());
                        if (tail != null && tail.intValue() > 0) {
                            exprRaw = exprRaw.substring(0, lastSpace).trim();
                            amountExpr = String.valueOf(tail.intValue());
                        }
                    }
                }
                final String expr = exprRaw;
                final String finalAmountExpr = amountExpr == null ? "1" : amountExpr;
                if (expr.isEmpty()) {
                    return null;
                }
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer == null || viewer.getInventory() == null) {
                            return ActionResult.CONTINUE;
                        }
                        Plugin owner = effectivePlugin(plugin, ctx);
                        MenuContext mc = asMenuContext(ctx);
                        Double parsedAmt = ConditionEval.tryParseNumber(resolve(ctx, finalAmountExpr));
                        int remaining = parsedAmt == null ? 1 : parsedAmt.intValue();
                        if (remaining <= 0) {
                            return ActionResult.CONTINUE;
                        }
                        String resolvedExpr = resolve(ctx, expr);
                        PlayerInventory inventory = viewer.getInventory();
                        ItemStack[] contents = inventory.getStorageContents();
                        if (contents == null) {
                            contents = inventory.getContents();
                        }
                        if (contents == null) {
                            return ActionResult.CONTINUE;
                        }
                        for (int i = 0; i < contents.length && remaining > 0; i++) {
                            ItemStack stack = contents[i];
                            if (stack == null) {
                                continue;
                            }
                            if (MenuItemSpec.matchesExpr(owner, stack, resolvedExpr, mc)) {
                                int current = stack.getAmount();
                                if (current > remaining) {
                                    stack.setAmount(current - remaining);
                                    inventory.setItem(i, stack);
                                    remaining = 0;
                                } else {
                                    remaining -= current;
                                    inventory.setItem(i, null);
                                }
                            }
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    private static ActionFactory giveMoneyFactory() {
        return moneyActionFactory(true);
    }

    private static ActionFactory takeMoneyFactory() {
        return moneyActionFactory(false);
    }

    private static ActionFactory moneyActionFactory(final boolean deposit) {
        return new ActionFactory() {
            @Override
            public MenuAction parse(final Plugin plugin, Map<String, Object> raw) {
                Object amountObj = deposit
                        ? firstNonNull(raw, "amount", "money", "give_money", "deposit", "add_money", "value")
                        : firstNonNull(raw, "amount", "money", "take_money", "withdraw", "remove_money", "value");
                if (amountObj == null) {
                    MenuLog.warn(plugin, (deposit ? "give_money" : "take_money") + " 动作缺少 amount 参数，已跳过");
                    return null;
                }
                String currencyRaw = stringOf(raw.get("currency"));
                String amountText = String.valueOf(amountObj).trim();
                if (currencyRaw == null) {
                    int colon = ConditionEval.findTopLevelColon(amountText);
                    if (colon > 0) {
                        currencyRaw = amountText.substring(0, colon).trim();
                        amountText = amountText.substring(colon + 1).trim();
                    }
                }
                final String amountExpr = amountText;
                final String currencyExpr = currencyRaw;
                return new MenuAction() {
                    @Override
                    public ActionResult execute(ActionContext ctx) {
                        Player viewer = ctx.viewer();
                        if (viewer == null) {
                            return ActionResult.CONTINUE;
                        }
                        Plugin owner = effectivePlugin(plugin, ctx);
                        MenuEconomyProvider eco = MenuSpiRegistry.economyProvider(owner);
                        if (eco == null) {
                            MenuLog.warn(owner, (deposit ? "give_money" : "take_money")
                                    + " 执行失败：未注册 MenuEconomyProvider");
                            return ActionResult.CONTINUE;
                        }
                        Double parsed = ConditionEval.tryParseNumber(resolve(ctx, amountExpr));
                        if (parsed == null || parsed.doubleValue() <= 0.0D) {
                            return ActionResult.CONTINUE;
                        }
                        String currency = currencyExpr == null ? null : resolve(ctx, currencyExpr).trim();
                        if (currency != null && currency.isEmpty()) {
                            currency = null;
                        }
                        if (deposit) {
                            eco.deposit(viewer, currency, parsed.doubleValue());
                        } else {
                            eco.withdraw(viewer, currency, parsed.doubleValue());
                        }
                        return ActionResult.CONTINUE;
                    }
                };
            }
        };
    }

    // ---------- 内部辅助 ----------

    private static void giveStacks(Player viewer, ItemStack template, int totalAmount, boolean dropOverflow) {
        PlayerInventory inventory = viewer.getInventory();
        int maxStack = Math.max(1, template.getMaxStackSize());
        int remaining = totalAmount;
        while (remaining > 0) {
            int piece = Math.min(remaining, maxStack);
            ItemStack copy = template.clone();
            copy.setAmount(piece);
            Map<Integer, ItemStack> overflow = inventory.addItem(copy);
            if (dropOverflow && overflow != null && !overflow.isEmpty()) {
                World world = viewer.getWorld();
                Location loc = viewer.getLocation();
                if (world != null && loc != null) {
                    for (ItemStack leftover : overflow.values()) {
                        if (leftover != null) {
                            world.dropItemNaturally(loc, leftover);
                        }
                    }
                }
            }
            remaining -= piece;
        }
    }

    private static MenuContext asMenuContext(final ActionContext ctx) {
        MenuContext existing = ctx.menuContext();
        if (existing != null) {
            return existing;
        }
        return new ActionMenuContextAdapter(ctx);
    }

    private static String resolve(ActionContext ctx, String text) {
        if (text == null || text.isEmpty()) {
            return "";
        }
        String resolved = ctx.resolveText(text);
        return resolved == null ? "" : resolved;
    }

    private static Plugin effectivePlugin(Plugin explicit, ActionContext ctx) {
        if (explicit != null) {
            return explicit;
        }
        return ctx == null ? null : ctx.plugin();
    }

    private static String normalizeKey(String key) {
        if (StringUtil.isBlank(key)) {
            return null;
        }
        return key.trim().toLowerCase(Locale.ROOT).replace('-', '_');
    }

    private static Object firstNonNull(Map<String, Object> map, String... keys) {
        if (map == null || map.isEmpty()) {
            return null;
        }
        for (String key : keys) {
            Object val = map.get(key);
            if (val != null) {
                return val;
            }
            if (key.indexOf('_') >= 0) {
                val = map.get(key.replace('_', '-'));
                if (val != null) {
                    return val;
                }
            } else if (key.indexOf('-') >= 0) {
                val = map.get(key.replace('-', '_'));
                if (val != null) {
                    return val;
                }
            }
        }
        return null;
    }

    private static String stringOf(Object value) {
        return value == null ? null : String.valueOf(value);
    }

    private static List<String> toLineList(Object raw) {
        if (raw == null) {
            return Collections.emptyList();
        }
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            List<String> lines = new ArrayList<String>(list.size());
            for (Object each : list) {
                if (each != null) {
                    lines.add(String.valueOf(each));
                }
            }
            return lines;
        }
        return Collections.singletonList(String.valueOf(raw));
    }

    private static int[] toIntArray(Object raw) {
        if (raw == null) {
            return new int[0];
        }
        if (raw instanceof Number) {
            return new int[]{((Number) raw).intValue()};
        }
        if (raw instanceof List) {
            List<?> list = (List<?>) raw;
            List<Integer> values = new ArrayList<Integer>(list.size());
            for (Object each : list) {
                if (each instanceof Number) {
                    values.add(Integer.valueOf(((Number) each).intValue()));
                } else if (each != null) {
                    Double num = ConditionEval.tryParseNumber(String.valueOf(each));
                    if (num != null) {
                        values.add(Integer.valueOf(num.intValue()));
                    }
                }
            }
            int[] out = new int[values.size()];
            for (int i = 0; i < values.size(); i++) {
                out[i] = values.get(i).intValue();
            }
            return out;
        }
        Double num = ConditionEval.tryParseNumber(String.valueOf(raw));
        return num == null ? new int[0] : new int[]{num.intValue()};
    }

    private static Map<String, String> extractStringMap(Object raw) {
        if (!(raw instanceof Map)) {
            return Collections.emptyMap();
        }
        Map<?, ?> source = (Map<?, ?>) raw;
        if (source.isEmpty()) {
            return Collections.emptyMap();
        }
        Map<String, String> out = new LinkedHashMap<String, String>(source.size());
        for (Map.Entry<?, ?> entry : source.entrySet()) {
            if (entry.getKey() != null) {
                out.put(String.valueOf(entry.getKey()),
                        entry.getValue() == null ? "" : String.valueOf(entry.getValue()));
            }
        }
        return out;
    }

    private static int intOrDefault(Object raw, int fallback) {
        if (raw instanceof Number) {
            return ((Number) raw).intValue();
        }
        if (raw != null) {
            Double parsed = ConditionEval.tryParseNumber(String.valueOf(raw));
            if (parsed != null) {
                return parsed.intValue();
            }
        }
        return fallback;
    }

    private static Float tryParseFloat(Object raw) {
        if (raw instanceof Number) {
            return Float.valueOf(((Number) raw).floatValue());
        }
        if (raw != null) {
            Double parsed = ConditionEval.tryParseNumber(String.valueOf(raw));
            if (parsed != null) {
                return Float.valueOf(parsed.floatValue());
            }
        }
        return null;
    }

    private static Boolean parseBoolean(Object raw) {
        if (raw instanceof Boolean) {
            return (Boolean) raw;
        }
        if (raw instanceof String) {
            String trimmed = ((String) raw).trim();
            if ("true".equalsIgnoreCase(trimmed) || "yes".equalsIgnoreCase(trimmed)) {
                return Boolean.TRUE;
            }
            if ("false".equalsIgnoreCase(trimmed) || "no".equalsIgnoreCase(trimmed)) {
                return Boolean.FALSE;
            }
        }
        return null;
    }

    /** 当独立构造的 {@link ActionContext} 没有绑定 {@link MenuContext} 时的轻量适配层（供条件求值使用）。 */
    private static final class ActionMenuContextAdapter implements MenuContext {

        private final ActionContext ctx;

        ActionMenuContextAdapter(ActionContext ctx) {
            this.ctx = ctx;
        }

        @Override
        public Player viewer() {
            return ctx.viewer();
        }

        @Override
        public ClickType clickType() {
            return ctx.clickType();
        }

        @Override
        public InventoryClickEvent event() {
            return ctx.event();
        }

        @Override
        public MenuControl menu() {
            return ctx.menu();
        }

        @Override
        public MenuSession session() {
            return ctx.session();
        }

        @Override
        public List<Slot> symbolSlots() {
            return Collections.emptyList();
        }

        @Override
        public Slot slot() {
            return ctx.slot();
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
        public int perPage() {
            return 0;
        }

        @Override
        public int pageCount() {
            return ctx.pageCount();
        }

        @Override
        public int indexInSymbol(Slot slot) {
            return -1;
        }

        @Override
        public Map<String, String> args() {
            return ctx.args();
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
        public Plugin plugin() {
            return ctx.plugin();
        }

        @Override
        public String resolveText(String raw) {
            return ctx.resolveText(raw);
        }
    }
}
