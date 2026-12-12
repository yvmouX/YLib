package cn.yvmou.ylib.menu.condition;

import org.bukkit.plugin.Plugin;

import java.util.Map;

/**
 * 自定义条件工厂：宿主可通过 {@link MenuConditions#register(Plugin, String, ConditionFactory)}
 * 扩展新的 YAML 条件类型。
 */
@FunctionalInterface
public interface ConditionFactory {

    /**
     * 将 YAML 解析后的参数表转换为 {@link MenuCondition}。
     *
     * @param plugin 归属插件（可为 {@code null}）
     * @param raw    条件配置参数表
     * @return 解析后的条件实例；无效配置可返回 {@code null} 或 {@link MenuCondition#ALWAYS_FALSE}
     */
    MenuCondition parse(Plugin plugin, Map<String, Object> raw);
}
