package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * Dialog 按钮点击回调。
 * <p>
 * 由 {@link DialogService} 保证通过 {@link cn.yvmou.ylib.scheduler.UniversalScheduler}
 * 派发至玩家实体线程（Folia / Canvas 安全）。
 * </p>
 */
@FunctionalInterface
public interface DialogClickHandler {

    /**
     * 玩家点击按钮时触发。
     *
     * @param player   点击按钮的玩家
     * @param response 表单输入响应（无输入控件时为 {@link DialogResponse#empty()}）
     */
    void onClick(@NotNull Player player, @NotNull DialogResponse response);
}
