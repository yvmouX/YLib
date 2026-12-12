package cn.yvmou.ylib.menu.action;

import org.bukkit.plugin.Plugin;

import java.util.Map;

/**
 * 自定义动作工厂：宿主可通过 {@link MenuActionParser#register(Plugin, String, ActionFactory)}
 * 扩展新的 YAML 动作类型。
 */
@FunctionalInterface
public interface ActionFactory {

    /**
     * 将 YAML 解析后的参数表转换为 {@link MenuAction}。
     *
     * @param plugin 归属插件（可为 {@code null}）
     * @param raw    动作配置参数表
     * @return 解析后的动作；配置无效时返回 {@code null}（解析器将跳过该条）
     */
    MenuAction parse(Plugin plugin, Map<String, Object> raw);
}
