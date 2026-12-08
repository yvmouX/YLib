package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * YAML 弹窗与按钮的扩展可见性条件。
 * <p>
 * 通过 {@link DialogRegistry#registerCondition(String, DialogCondition)} 注册后，
 * 任意自定义弹窗（{@code custom-dialogs.<id>}）或按钮节点中出现同名 YAML 键时均会自动求值
 * （例如 {@code require-module: "shop"}）。
 * </p>
 */
@FunctionalInterface
public interface DialogCondition {

    /**
     * 判断指定玩家是否满足该 YAML 条件键对应的值。
     *
     * @param player 目标玩家
     * @param value  YAML 中配置的非空原始值（常见为 {@link String}、{@link Boolean}、{@link Number} 或 {@link java.util.List}）
     * @return 满足条件返回 {@code true}；否则隐藏按钮或拒绝打开弹窗
     */
    boolean test(@NotNull Player player, @NotNull Object value);
}
