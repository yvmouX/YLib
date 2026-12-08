package cn.yvmou.ylib.dialog;

import org.jetbrains.annotations.NotNull;

/**
 * YAML 按钮自定义动作处理器。
 * <p>
 * 通过 {@link DialogRegistry#registerAction(String, DialogActionHandler)} 注册，
 * 与内置动作（{@code open_dialog}、{@code open_menu}、{@code command}、{@code console_command}、
 * {@code url}、{@code copy}、{@code message}、{@code close}、{@code none}）协同工作。
 * </p>
 */
@FunctionalInterface
public interface DialogActionHandler {

    /**
     * 执行自定义动作（已在玩家实体线程中调度）。
     */
    void execute(@NotNull DialogActionContext context);
}
