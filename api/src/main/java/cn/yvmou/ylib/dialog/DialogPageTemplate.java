package cn.yvmou.ylib.dialog;

import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;
import java.util.Map;

/**
 * 来自 YAML {@code menus.<id>} 节点的不可变页面模板。
 * <p>
 * 既可读取布局、分页、按钮与自定义文案映射，也可直接将模板中的标题、正文、扩展按钮与退出按钮
 * 应用到 {@link DialogSpec.Builder} / {@link PagedDialogBuilder}，或一步渲染为 {@link DialogSpec}。
 * </p>
 */
public interface DialogPageTemplate {

    /** 规整为小写的页面 ID。 */
    @NotNull
    String id();

    @NotNull
    String title();

    @Nullable
    String externalTitle();

    int columns();

    int pageSize();

    int buttonWidth();

    int bodyWidth();

    boolean canCloseWithEscape();

    boolean pause();

    @NotNull
    DialogAfterAction afterAction();

    int callbackTimeoutSeconds();

    @NotNull
    String emptyText();

    /** 读取 {@code item-format.<key>} 模板；缺失时返回 {@code fallback}。 */
    @NotNull
    String itemFormat(@NotNull String key, @NotNull String fallback);

    /** 读取 {@code nav.<key>} 导航文案；缺失时返回 {@code fallback}。 */
    @NotNull
    String nav(@NotNull String key, @NotNull String fallback);

    /** 读取 {@code labels.<key>} 自定义文案；缺失时返回 {@code fallback}。 */
    @NotNull
    String label(@NotNull String key, @NotNull String fallback);

    /** 只读 {@code item-format} 映射。 */
    @NotNull
    Map<String, String> itemFormats();

    /** 只读 {@code nav} 映射。 */
    @NotNull
    Map<String, String> navLabels();

    /** 只读 {@code labels} 映射。 */
    @NotNull
    Map<String, String> labels();

    /** YAML 中是否显式配置了 {@code exit-button}。 */
    boolean hasExitButton();

    /** YAML 中配置的退出按钮文案；未配置时返回 {@code null}。 */
    @Nullable
    String exitButtonLabel();

    /** YAML 中配置的退出按钮宽度；未配置时返回 {@code null}。 */
    @Nullable
    Integer exitButtonWidth();

    /**
     * 使用所属 {@link DialogRegistry} 的变量与占位符钩子格式化一段文本。
     */
    @NotNull
    String format(@NotNull Player player, @Nullable String text, @Nullable Map<String, String> vars);

    /**
     * 基于本模板创建预填充好标题、布局参数与 YAML {@code body} 的 {@link DialogSpec.Builder}
     * （不自动添加 {@code buttons} 与 {@code exit-button}，方便调用方在中间插入动态控件或按钮）。
     */
    @NotNull
    DialogSpec.Builder toBuilder(@NotNull Player player, @Nullable Map<String, String> vars);

    /**
     * 按权限与已注册条件过滤 YAML {@code buttons}，并追加到指定 {@link DialogSpec.Builder}。
     */
    @NotNull
    DialogSpec.Builder applyConfiguredButtons(
            @NotNull DialogSpec.Builder builder,
            @NotNull Player player,
            @Nullable Map<String, String> vars
    );

    /**
     * 将 YAML {@code exit-button} 应用到 {@link DialogSpec.Builder}；
     * 若 YAML 未配置退出按钮，则使用 {@code defaultLabel} 与 {@code defaultAction} 构建默认退出按钮。
     */
    @NotNull
    DialogSpec.Builder applyExitButton(
            @NotNull DialogSpec.Builder builder,
            @NotNull Player player,
            @Nullable Map<String, String> vars,
            @NotNull String defaultLabel,
            @NotNull String defaultAction
    );

    /**
     * 一步将纯配置页面模板渲染为不可变 {@link DialogSpec}
     * （等价于 {@link #toBuilder} + {@link #applyConfiguredButtons} + 默认关闭按钮 {@link #applyExitButton} + {@code build()}）。
     */
    @NotNull
    DialogSpec render(@NotNull Player player, @Nullable Map<String, String> vars);

    /**
     * 基于本模板创建预配置好标题、分页参数、空列表文案、上下页文案、YAML {@code body}、
     * 过滤后扩展按钮与退出按钮的 {@link PagedDialogBuilder}；自动注入 {@code {page}}、{@code {max_page}}、{@code {total}}。
     */
    @NotNull
    <T> PagedDialogBuilder<T> toPagedBuilder(
            @NotNull Player player,
            @NotNull List<T> items,
            int page,
            @Nullable Map<String, String> vars
    );
}
