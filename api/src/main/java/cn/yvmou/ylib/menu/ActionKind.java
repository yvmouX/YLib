package cn.yvmou.ylib.menu;

import java.util.Locale;

/**
 * yml 里 {@code actions} 支持的常用内置动作类型枚举。
 * <p>
 * 保留既有全部 8 个基础常量及 {@link #parameter()} / {@link #parse(String)} / {@link #describeAll()} 语义，
 * 并补充 Menu v2 常用内置动作常量。更丰富的自定义动作与简写语法由 {@link cn.yvmou.ylib.menu.action.MenuActionParser} 解析。
 */
public enum ActionKind {

    // ---------- 既有 8 个基础常量（顺序与参数键保持不变） ----------

    /** 给玩家发一条文本。 */
    MESSAGE("text"),
    /** 以玩家身份执行命令。 */
    PLAYER_COMMAND("command"),
    /** 以控制台身份执行命令（提权）。 */
    CONSOLE_COMMAND("command"),
    /** 打开另一个菜单。 */
    OPEN_MENU("menu"),
    /** 关掉当前界面；不需要参数。 */
    CLOSE(null),
    /** 原地重渲染；不需要参数。 */
    REFRESH(null),
    /** 下一页；不需要参数。 */
    NEXT_PAGE(null),
    /** 上一页；不需要参数。 */
    PREV_PAGE(null),

    // ---------- Menu v2 扩展常用常量 ----------

    /** 给玩家发送 ActionBar 文本。 */
    ACTIONBAR("text"),
    /** 给玩家发送 Title / Subtitle。 */
    TITLE("title"),
    /** 给玩家播放音效。 */
    SOUND("sound"),
    /** 原地刷新当前菜单标题。 */
    REFRESH_TITLE(null),
    /** 分页跳转（next / prev / set / first / last）。 */
    PAGE("mode"),
    /** 多布局切换（next / prev / set）。 */
    LAYOUT("mode"),
    /** 延迟指定 tick 后在玩家实体线程续跑。 */
    DELAY("ticks"),
    /** 条件分支（condition + then + else/deny）。 */
    IF("condition"),
    /** 立即终止当前动作流水线。 */
    BREAK(null),
    /** 概率分支（chance + then + else/deny）。 */
    CHANCE("chance"),
    /** 随机从子动作列表中挑选一项执行。 */
    RANDOM("actions"),
    /** 写入 session 元数据键值。 */
    SET_META("key"),
    /** 删除 session 元数据键。 */
    REMOVE_META("key"),
    /** 累加 session 数值元数据键。 */
    INC_META("key"),
    /** 给予玩家物品（支持原版、头颅与 SPI 前缀物品）。 */
    GIVE_ITEM("item"),
    /** 扣除玩家背包中的物品。 */
    TAKE_ITEM("item"),
    /** 给予玩家货币（走经济 SPI）。 */
    GIVE_MONEY("amount"),
    /** 扣除玩家货币（走经济 SPI）。 */
    TAKE_MONEY("amount");

    private final String parameter;

    ActionKind(String parameter) {
        this.parameter = parameter;
    }

    /** 这个动作的主参数键；{@code null} 表示不需要参数。 */
    public String parameter() {
        return parameter;
    }

    /**
     * yml 里的 {@code type} → 动作类型；认不出来返回 {@code null}。
     * <p>
     * 大小写不敏感，连字符 {@code -} 自动归一化为下划线 {@code _}。
     */
    public static ActionKind parse(String type) {
        if (type == null) {
            return null;
        }
        String normalized = type.trim().toUpperCase(Locale.ROOT).replace('-', '_');
        if ("ACTION_BAR".equals(normalized)) {
            return ACTIONBAR;
        }
        for (ActionKind kind : values()) {
            if (kind.name().equals(normalized)) {
                return kind;
            }
        }
        return null;
    }

    /**
     * 给「认不出来的 type」写一条有建设性的报错：列出全部合法类型。
     */
    public static String describeAll() {
        StringBuilder text = new StringBuilder();
        for (ActionKind kind : values()) {
            if (text.length() > 0) {
                text.append(" / ");
            }
            text.append(kind.name().toLowerCase(Locale.ROOT));
        }
        return text.toString();
    }
}
