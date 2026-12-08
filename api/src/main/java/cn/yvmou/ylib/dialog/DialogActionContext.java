package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * YAML 按钮扩展动作的执行上下文（不可变）。
 */
public final class DialogActionContext {

    private final Player player;
    private final String actionKey;
    private final String argument;
    private final String rawAction;
    private final DialogResponse response;
    private final Map<String, String> variables;
    private final DialogRegistry registry;
    private final DialogService service;

    public DialogActionContext(
            @NotNull Player player,
            @NotNull String actionKey,
            @NotNull String argument,
            @NotNull String rawAction,
            @NotNull DialogResponse response,
            @Nullable Map<String, String> variables,
            @NotNull DialogRegistry registry,
            @NotNull DialogService service
    ) {
        if (player == null) {
            throw new IllegalArgumentException("player must not be null");
        }
        if (actionKey == null) {
            throw new IllegalArgumentException("actionKey must not be null");
        }
        if (argument == null) {
            throw new IllegalArgumentException("argument must not be null");
        }
        if (rawAction == null) {
            throw new IllegalArgumentException("rawAction must not be null");
        }
        if (response == null) {
            throw new IllegalArgumentException("response must not be null");
        }
        if (registry == null) {
            throw new IllegalArgumentException("registry must not be null");
        }
        if (service == null) {
            throw new IllegalArgumentException("service must not be null");
        }
        this.player = player;
        this.actionKey = actionKey;
        this.argument = argument;
        this.rawAction = rawAction;
        this.response = response;
        if (variables == null || variables.isEmpty()) {
            this.variables = Collections.emptyMap();
        } else {
            this.variables = Collections.unmodifiableMap(new LinkedHashMap<String, String>(variables));
        }
        this.registry = registry;
        this.service = service;
    }

    /** 触发动作的玩家（保证处于玩家实体线程）。 */
    @NotNull
    public Player player() {
        return player;
    }

    /** 规整为小写的动作键名（例如 {@code "open_chest"} 或 {@code "unequip"}）。 */
    @NotNull
    public String actionKey() {
        return actionKey;
    }

    /** 冒号后已完成占位符替换并裁剪空白的参数部分；无冒号时为空串。 */
    @NotNull
    public String argument() {
        return argument;
    }

    /** 已完成占位符替换的完整动作字符串。 */
    @NotNull
    public String rawAction() {
        return rawAction;
    }

    /** 按钮点击时附带的表单输入响应。 */
    @NotNull
    public DialogResponse response() {
        return response;
    }

    /** 本次动作解析所用的只读变量表（包含 {@code player}、基础变量及 {@code input:<key>}）。 */
    @NotNull
    public Map<String, String> variables() {
        return variables;
    }

    /** 所属弹窗注册器。 */
    @NotNull
    public DialogRegistry registry() {
        return registry;
    }

    /** 所属弹窗服务。 */
    @NotNull
    public DialogService service() {
        return service;
    }
}
