package cn.yvmou.ylib.module;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collection;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * 轻量插件模块管理器接口。
 * <p>
 * 支持默认全关闭（{@code defaultEnabled = false}）、按 ID 动态启停与热重载、模块间异常隔离，
 * 以及模块停用时自动回收所有托管的监听器、命令、调度任务与自定义资源。
 * </p>
 */
public interface ModuleManager {

    /**
     * 未显式配置开关时的默认启用策略（默认为 {@code false}，即默认全关闭、按需开启）。
     */
    boolean isDefaultEnabled();

    /**
     * 注册模块（仅注册，不立即启用）。若已存在相同 ID 的模块将抛出 {@link IllegalArgumentException}。
     */
    void register(@NotNull PluginModule module);

    /**
     * 按开关映射批量应用模块启用状态：
     * 映射中为 {@code true} 的启用、为 {@code false} 的停用；未出现在映射中的模块按 {@link #isDefaultEnabled()} 决定。
     */
    void applyConfig(@NotNull Map<String, Boolean> enabledMap);

    /**
     * 启用指定 ID 的模块（幂等：已启用直接返回 {@code true}）。
     * 异常隔离：启用失败时记录日志、置状态为 {@link ModuleState#FAILED}、自动回收部分已注册资源并返回 {@code false}。
     */
    boolean enableModule(@NotNull String id);

    /**
     * 停用指定 ID 的模块（幂等：自动回收该模块托管的全部资源）。
     *
     * @return 若模块此前处于启用状态并已停用则返回 {@code true}，否则返回 {@code false}
     */
    boolean disableModule(@NotNull String id);

    /**
     * 重载指定 ID 的已启用模块（未启用则返回 {@code false}；异常隔离，失败不影响其他模块）。
     */
    boolean reloadModule(@NotNull String id);

    /**
     * 重载所有当前处于启用状态的模块（逐个异常隔离）。
     */
    void reloadAll();

    /**
     * 解析全部已注册模块的拓扑启用顺序（先依赖后被依赖；无依赖约束时保持注册顺序）。
     * <p>
     * 若存在缺失依赖或循环依赖，抛出包含详细诊断信息的 {@link IllegalStateException}。
     * </p>
     */
    @NotNull
    List<String> resolveEnableOrder();

    /**
     * 启用所有已注册模块（按依赖拓扑顺序，逐个异常隔离）。
     */
    void enableAll();

    /**
     * 按依赖逆拓扑顺序停用所有已启用模块（先停被依赖方/上层模块，再停底层依赖，逐个异常隔离，推荐在插件 {@code onDisable} 调用）。
     */
    void disableAll();

    /** 按 ID 查询已注册模块（忽略大小写）。 */
    @NotNull
    Optional<PluginModule> getModule(@NotNull String id);

    /** 按类型查询已注册模块。 */
    @NotNull
    <T extends PluginModule> Optional<T> getModule(@NotNull Class<T> type);

    /** 判断指定 ID 的模块当前是否处于 {@link ModuleState#ENABLED}。 */
    boolean isEnabled(@NotNull String id);

    /** 获取指定 ID 模块的当前状态；模块未注册时返回 {@code null}。 */
    @Nullable
    ModuleState getState(@NotNull String id);

    /** 获取全部已注册模块（按注册顺序，不可变视图）。 */
    @NotNull
    Collection<PluginModule> getModules();

    /** 获取全部已注册模块 ID（按注册顺序，小写，不可变视图）。 */
    @NotNull
    Set<String> getModuleIds();

    /** 获取全部当前已启用的模块集合（按注册顺序，不可变快照）。 */
    @NotNull
    Collection<PluginModule> getEnabledModules();
}
