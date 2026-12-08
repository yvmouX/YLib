package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;

/**
 * 绑定至 {@link DialogRegistry} 的动态内置页面处理器。
 */
@FunctionalInterface
public interface DialogPageHandler {

    /**
     * 打开指定页码的动态页面。
     *
     * @param player   目标玩家
     * @param page     请求页码（1-based，至少为 1）
     * @param template 对应 {@code menus.<id>} 的页面模板（未配置时提供带默认值的只读兜底模板）
     * @param registry 所属弹窗注册器
     */
    void open(
            @NotNull Player player,
            int page,
            @NotNull DialogPageTemplate template,
            @NotNull DialogRegistry registry
    );
}
