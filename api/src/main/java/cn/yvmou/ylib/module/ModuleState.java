package cn.yvmou.ylib.module;

/**
 * 插件功能模块生命周期状态。
 */
public enum ModuleState {
    /** 已注册到 {@link ModuleManager}，尚未启用。 */
    REGISTERED,
    /** 已启用并正在运行。 */
    ENABLED,
    /** 已显式停用（或初始化配置为关闭）。 */
    DISABLED,
    /** 启用或重载过程中抛出异常而进入失败态（已自动回滚部分注册资源）。 */
    FAILED
}
