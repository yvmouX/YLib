package cn.yvmou.ylib.menu.internal;

import cn.yvmou.ylib.menu.ActionKind;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * 一条声明式动作：yml 里 {@code actions} 列表的一项。
 * <p>
 * 保留既有 {@link #ActionSpec(ActionKind, String, int)} 构造与 {@link #kind()} / {@link #argument()} / {@link #line()}
 * 签名，并可选携带完整参数表 {@link #params()} 以支持多参数动作。
 */
public final class ActionSpec {

    private final ActionKind kind;
    private final String argument;
    private final Map<String, Object> params;
    private final int line;

    public ActionSpec(ActionKind kind, String argument, int line) {
        this(kind, argument, null, line);
    }

    public ActionSpec(ActionKind kind, String argument, Map<String, Object> params, int line) {
        this.kind = kind;
        this.argument = argument;
        this.params = (params == null || params.isEmpty())
                ? Collections.<String, Object>emptyMap()
                : Collections.unmodifiableMap(new LinkedHashMap<String, Object>(params));
        this.line = line;
    }

    public ActionKind kind() {
        return kind;
    }

    /** 主参数值；{@link ActionKind#CLOSE} 这类无参动作返回 {@code null}。 */
    public String argument() {
        return argument;
    }

    /** 扩展参数表（无扩展参数时为空只读 Map）。 */
    public Map<String, Object> params() {
        return params;
    }

    /** 它在 yml 里的行号，用于报错与日志（0 表示不知道）。 */
    public int line() {
        return line;
    }
}
