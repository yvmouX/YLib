package cn.yvmou.ylib.module;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.Locale;
import java.util.Set;

/**
 * 轻量插件功能模块抽象基类。
 * <p>
 * 每个模块以唯一 {@code id}（规范为小写）标识，由 {@link ModuleManager} 统一管理启停与热重载。
 * 模块在 {@link #onEnable(ModuleContext)} 中应始终通过传入的 {@link ModuleContext}
 * 注册事件监听器、命令、调度任务与自定义清理回调，确保模块停用或启用失败时所有资源零泄漏自动回收。
 * </p>
 */
public abstract class PluginModule {

    private final String id;
    private final String displayName;
    private volatile ModuleState state = ModuleState.REGISTERED;
    @Nullable
    private volatile ModuleContext context;
    @Nullable
    private volatile Throwable lastError;

    protected PluginModule(@NotNull String id) {
        this(id, id);
    }

    protected PluginModule(@NotNull String id, @NotNull String displayName) {
        if (id == null || id.trim().isEmpty()) {
            throw new IllegalArgumentException("Module id must not be blank");
        }
        this.id = id.trim().toLowerCase(Locale.ROOT);
        this.displayName = (displayName == null || displayName.trim().isEmpty()) ? this.id : displayName.trim();
    }

    /**
     * 模块唯一标识（小写），例如 {@code "home"}、{@code "tpa"}、{@code "moderation"}。
     */
    @NotNull
    public final String getId() {
        return id;
    }

    /**
     * 面向管理员展示的模块名称。
     */
    @NotNull
    public String getDisplayName() {
        return displayName;
    }

    /**
     * 模块简短描述（可选覆写，用于模块列表与详情指令）。
     */
    @NotNull
    public String getDescription() {
        return "";
    }

    /**
     * 声明本模块依赖的其他模块 ID 集合（大小写不敏感，默认无依赖）。
     * <p>
     * {@link ModuleManager} 会据此进行拓扑排序启用、逆拓扑顺序停用，并在依赖缺失或存在循环依赖时报告明确错误。
     * </p>
     */
    @NotNull
    public Set<String> dependencies() {
        return Collections.emptySet();
    }

    /**
     * 当前模块状态。
     */
    @NotNull
    public final ModuleState getState() {
        return state;
    }

    /**
     * 模块当前是否处于运行状态（{@link ModuleState#ENABLED}）。
     */
    public final boolean isEnabled() {
        return state == ModuleState.ENABLED;
    }

    /**
     * 最近一次启用或重载失败时的异常（正常状态为 {@code null}）。
     */
    @Nullable
    public final Throwable getLastError() {
        return lastError;
    }

    /**
     * 当前绑定给本模块的上下文；模块未启用时为 {@code null}。
     */
    @Nullable
    public final ModuleContext getContext() {
        return context;
    }

    /**
     * 获取当前模块上下文，若模块未启用则抛出 {@link IllegalStateException}。
     */
    @NotNull
    protected final ModuleContext requireContext() {
        ModuleContext ctx = this.context;
        if (ctx == null) {
            throw new IllegalStateException("Module '" + id + "' is not enabled");
        }
        return ctx;
    }

    /**
     * 模块启用钩子。
     *
     * @param context 绑定到本模块的托管上下文
     * @throws Exception 启用失败时可抛出异常，框架会自动捕获、隔离并回收此前已注册的资源
     */
    protected abstract void onEnable(@NotNull ModuleContext context) throws Exception;

    /**
     * 模块停用钩子（在 {@link ModuleContext} 自动注销监听器/命令/任务之前执行，
     * 便于模块先完成数据保存或玩家状态收尾）。
     */
    protected void onDisable() throws Exception {
    }

    /**
     * 模块热重载钩子（仅对已启用模块触发）。
     */
    protected void onReload() throws Exception {
    }

    // ========== 包级生命周期入口（由 ModuleManagerImpl 驱动） ==========

    void attachContext(@Nullable ModuleContext context) {
        this.context = context;
    }

    void updateState(@NotNull ModuleState state, @Nullable Throwable lastError) {
        this.state = state;
        this.lastError = lastError;
    }

    void invokeEnable(@NotNull ModuleContext context) throws Exception {
        onEnable(context);
    }

    void invokeDisable() throws Exception {
        onDisable();
    }

    void invokeReload() throws Exception {
        onReload();
    }
}
