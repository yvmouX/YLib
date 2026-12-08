package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.BiFunction;
import java.util.function.Function;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * 配置驱动的 YAML Dialog 弹窗注册与路由中心（实现 {@link AutoCloseable}，可直接交由
 * {@link cn.yvmou.ylib.module.ModuleContext#trackCloseable(AutoCloseable)} 托管回收）。
 * <p>
 * 负责管理：
 * </p>
 * <ul>
 *     <li>可热重载的 YAML 配置（{@code defaults}、内置 {@code menus} 与用户自定义 {@code custom-dialogs}）；</li>
 *     <li>内置动态页面绑定（{@link #bindPage}）与别名路由；</li>
 *     <li>内置动作（{@code open_dialog}、{@code open_menu}、{@code command}、{@code console_command}、
 *         {@code url}、{@code copy}、{@code message}、{@code close}、{@code none}）及扩展动作（{@link #registerAction}）；</li>
 *     <li>内置 {@code permission} 与扩展显示条件（{@link #registerCondition}）；</li>
 *     <li>占位符钩子（如 PlaceholderAPI）、基础变量提供器与默认点击音效。</li>
 * </ul>
 */
public interface DialogRegistry extends AutoCloseable {

    /**
     * 热重载磁盘 YAML 配置（保留全部已注册的页面绑定、自定义动作、条件与钩子）。
     * <p>
     * {@code defaults} 与缺失的内置 {@code menus} 会安全回退至 jar 内置默认资源；
     * {@code custom-dialogs} 严格仅读取用户文件，用户删除的自定义弹窗永不会被默认资源复活。
     * </p>
     */
    void reload();

    /** 打开指定 ID 的第 1 页弹窗（无回退）。 */
    boolean open(@NotNull Player player, @NotNull String dialogId);

    /** 打开指定 ID 与页码的弹窗（无回退）。 */
    boolean open(@NotNull Player player, @NotNull String dialogId, int page);

    /**
     * 按 ID 打开已绑定的动态页面或 {@code custom-dialogs} 中的自定义弹窗。
     * <p>
     * 若当前服务端或目标玩家不支持原生 Dialog，且 {@code fallback != null}，则自动执行 {@code fallback} 并返回 {@code false}。
     * </p>
     *
     * @param player   目标玩家
     * @param dialogId 弹窗 ID 或页面别名（大小写不敏感）
     * @param page     目标页码（1-based，自动钳制 {@code >= 1}）
     * @param fallback 平台/玩家不支持或发送失败时的回退动作（如打开箱子菜单）
     * @return 是否成功派发弹窗
     */
    boolean open(@NotNull Player player, @NotNull String dialogId, int page, @Nullable Runnable fallback);

    /**
     * 返回指定玩家当前可见的全部弹窗 ID（包含通过可见性校验的已绑定主页面 ID，以及通过权限与条件校验的自定义弹窗 ID），
     * 适合直接用于命令 Tab 补全。
     */
    @NotNull
    List<String> availableIds(@NotNull Player player);

    /**
     * 获取指定 ID 对应的内置页面模板；若 YAML 中未定义则返回一个带合理默认值的只读兜底模板（永不为 {@code null}）。
     */
    @NotNull
    DialogPageTemplate template(@NotNull String id);

    /** 判断当前配置中是否显式定义了 {@code menus.<id>}。 */
    boolean hasTemplate(@NotNull String id);

    /** 判断用户文件的 {@code custom-dialogs} 中是否存在指定 ID。 */
    boolean hasCustom(@NotNull String id);

    /** 返回全部自定义弹窗 ID（只读集合，保持声明顺序）。 */
    @NotNull
    Set<String> customIds();

    /**
     * 绑定动态内置页面处理器（支持可选别名，如 {@code bindPage("my_titles", handler, "bag")}）。
     */
    @NotNull
    DialogRegistry bindPage(
            @NotNull String id,
            @NotNull DialogPageHandler handler,
            @NotNull String... aliases
    );

    /**
     * 绑定动态内置页面处理器，并附带在 {@link #availableIds(Player)} 中的可见性判定。
     */
    @NotNull
    DialogRegistry bindPage(
            @NotNull String id,
            @Nullable Predicate<Player> visibility,
            @NotNull DialogPageHandler handler,
            @NotNull String... aliases
    );

    /**
     * 注册自定义 YAML 按钮动作（大小写不敏感，可覆盖内置动作或新增如 {@code "open_chest"}、{@code "unequip"}）。
     */
    @NotNull
    DialogRegistry registerAction(@NotNull String key, @NotNull DialogActionHandler handler);

    /**
     * 注册自定义 YAML 可见性条件（大小写不敏感，匹配按钮或自定义弹窗上的同名键，如 {@code "require-module"}）。
     */
    @NotNull
    DialogRegistry registerCondition(@NotNull String key, @NotNull DialogCondition condition);

    /**
     * 注册外部占位符扩展钩子（例如接入 PlaceholderAPI：{@code (player, text) -> PlaceholderAPI.setPlaceholders(player, text)}）。
     */
    @NotNull
    DialogRegistry placeholderHook(@Nullable BiFunction<Player, String, String> hook);

    /**
     * 设置按钮未显式配置 {@code sound} 时的默认点击音效提供器。
     */
    @NotNull
    DialogRegistry defaultClickSound(@Nullable Supplier<String> soundSupplier);

    /**
     * 设置基础变量提供器，自动向所有自定义弹窗及模板渲染注入共享占位符（如 {@code {balance}}、{@code {using_title}}）。
     */
    @NotNull
    DialogRegistry baseVariablesProvider(@Nullable Function<Player, Map<String, String>> provider);

    /**
     * 可选：当玩家打开自定义弹窗因权限或扩展条件被拒绝时的回调（参数为玩家与弹窗 ID）。
     */
    @NotNull
    DialogRegistry onDenied(@Nullable BiConsumer<Player, String> deniedHandler);

    /**
     * 可选：当 {@link #open} 找不到目标弹窗 ID 时的回调（参数为玩家与原始 ID）。
     */
    @NotNull
    DialogRegistry onNotFound(@Nullable BiConsumer<Player, String> notFoundHandler);

    /**
     * 使用当前注册器的 {@code {player}}、基础变量、传入 {@code vars} 与占位符钩子格式化文本。
     */
    @NotNull
    String format(@NotNull Player player, @Nullable String text, @Nullable Map<String, String> vars);

    /** 获取关联的 {@link DialogService}。 */
    @NotNull
    DialogService service();

    /**
     * 释放本注册器持有的页面绑定、自定义动作/条件与钩子引用（幂等、无受检异常）。
     */
    @Override
    void close();
}
