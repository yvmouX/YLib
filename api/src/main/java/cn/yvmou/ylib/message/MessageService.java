package cn.yvmou.ylib.message;

import net.kyori.adventure.text.Component;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.List;

/**
 * 多语言消息服务。
 * <p>
 * 语言文件从插件 jar 内资源与数据文件夹双向管理：用户文件默认生成在数据文件夹的
 * {@code lang/} 子目录（可用 {@link MessageSettings.Builder#languageFolder(String)} 自定义位置），
 * 缺失时从 jar 默认生成/复制；jar 默认文件中存在而用户文件缺失的键会在加载时自动补齐
 * （保留用户改动）。
 * </p>
 * <p>
 * 消息占位符使用数字风格 {@code {0}、{1}…}，调用时按序传入；
 * 未提供的占位符会被静默移除。
 * </p>
 * <p>
 * 文本格式采用 <b>MiniMessage 为主、兼容传统颜色码</b>：语言文件里写
 * {@code <gray>} 标签、{@code &a} 或 {@code §a} 都能正确渲染，三种写法可以任意混排；
 * 所有出口（含 {@link #raw(String, Object...)} 与 {@link #prefix()}）返回的都是
 * 已渲染好的 {@code §} 色码字符串，调用方<b>不需要也不应该</b>再渲染一次。
 * </p>
 * <p>
 * 参数<b>不</b>参与渲染：{@code {0}} 位置传入的内容按字面插入（其中的 {@code §} 会保留），
 * 因此可以直接传玩家名、物品名这类来自游戏内的字符串。
 * 需要渲染任意文本请用 {@code cn.yvmou.ylib.text.TextRenderer}。
 * </p>
 * <p>
 * 键查找链：当前语言用户文件 → 当前语言 jar 默认 → 默认语言 → 缺失告警。
 * </p>
 *
 * @author yvmou
 * @since 1.0.0-beta10
 */
public interface MessageService {

    /**
     * 获取当前全局语言代码
     */
    @NotNull String getLanguage();

    /**
     * 切换全局语言
     *
     * @param languageCode 语言代码（须在 {@link MessageSettings} 声明的可用语言内，忽略大小写）
     * @return 是否切换成功
     */
    boolean setLanguage(@NotNull String languageCode);

    /**
     * 获取可用语言代码列表
     */
    @NotNull List<String> getAvailableLanguages();

    /**
     * 判断键是否存在（在当前语言或回退链上）
     */
    boolean has(@NotNull String key);

    /**
     * 获取消息（不带前缀，已替换占位符并渲染为 {@code §} 色码）。
     * 缺失时输出告警并返回 {@code "Missing message: <key>"}。
     */
    @NotNull String raw(@NotNull String key, @NotNull Object... args);

    /**
     * 同 {@link #raw(String, Object...)}，
     * 但 {@link MessageSettings.Builder#useClientLocale(boolean)} 开启时按 sender 的客户端语言解析。
     */
    @NotNull String raw(@NotNull CommandSender sender, @NotNull String key, @NotNull Object... args);

    /**
     * 解析语言键为 Adventure {@link Component}（不带前缀，保留 MiniMessage 的 {@code <click>}、{@code <hover>}、渐变与十六进制色）。
     * <p>
     * 占位符 {@code {0}}、{@code {1}} 按字面安全插入，若参数本身为 {@link Component} 则直接嵌入；
     * 写在标签属性内（例如 {@code <click:run_command:'/tpaccept {0}'>}）的占位符也会安全替换。
     * </p>
     */
    @NotNull Component component(@NotNull String key, @NotNull Object... args);

    /**
     * 同 {@link #component(String, Object...)}，开启 {@code useClientLocale} 时按发送者客户端语言解析。
     */
    @NotNull Component component(@NotNull CommandSender sender, @NotNull String key, @NotNull Object... args);

    /**
     * 向发送者发送 Adventure {@link Component}（不自动加前缀）。
     * <p>
     * Paper / Folia / Canvas 环境下优先调用原生 Adventure {@code sendMessage(Component)} 保留点击与悬停交互；
     * 纯 Spigot / 无 Adventure 扩展方法时优雅降级为传统 {@code §} 色码字符串发送。
     * </p>
     */
    void sendComponent(@NotNull CommandSender sender, @NotNull Component component);

    /**
     * 向玩家发送 ActionBar（按客户端语言解析，保留富文本；无 Adventure 时自动降级为 Spigot ActionBar / legacy 文本）。
     * 模板为空或仅含空白时静默跳过。
     */
    void sendActionBar(@NotNull Player player, @NotNull String key, @NotNull Object... args);

    /**
     * 向玩家发送自定义 ActionBar 文本（支持 MiniMessage / {@code &} / {@code §}，无 Adventure 时优雅降级）。
     * 内容为空或仅含空白时静默跳过。
     */
    void sendActionBarRaw(@NotNull Player player, @NotNull String message);

    /**
     * 向玩家发送 Title 与 Subtitle（时间单位均为 tick）。
     * <p>
     * {@code titleKey} 或 {@code subtitleKey} 为 {@code null}、空串，或对应模板为空/仅含空白时对应行留空且不输出缺失键警告；
     * 若主副标题最终皆为空/仅含空白则直接静默跳过。
     * Paper / Folia / Canvas 环境下优先使用 Adventure {@code showTitle}，无 Adventure 时优雅降级为 Bukkit {@code sendTitle}。
     * </p>
     */
    void sendTitle(@NotNull Player player,
                   @Nullable String titleKey,
                   @Nullable String subtitleKey,
                   int fadeInTicks,
                   int stayTicks,
                   int fadeOutTicks,
                   @NotNull Object... args);

    /**
     * 向玩家发送自定义 Title 与 Subtitle 文本（时间单位均为 tick，支持 MiniMessage / {@code &} / {@code §}）。
     * <p>
     * {@code title} 或 {@code subtitle} 为 {@code null} 或仅含空白时对应行留空；若两者皆为空/仅含空白则直接静默跳过。
     * Paper / Folia / Canvas 环境下优先使用 Adventure {@code showTitle}，无 Adventure 时优雅降级为 Bukkit {@code sendTitle}。
     * </p>
     */
    void sendTitleRaw(@NotNull Player player,
                      @Nullable String title,
                      @Nullable String subtitle,
                      int fadeInTicks,
                      int stayTicks,
                      int fadeOutTicks);

    /**
     * 向发送者发送带前缀的消息（未配置 prefixKey 时不加前缀）。
     * useClientLocale 开启时按玩家客户端语言解析；若查到的模板为空或仅含空白则静默跳过（不发前缀、不发空行）。
     */
    void send(@NotNull CommandSender sender, @NotNull String key, @NotNull Object... args);

    /**
     * 向发送者发送 前缀 + 自定义文本。
     * <p>
     * 文本同样会走渲染（MiniMessage / {@code &} / {@code §} 均可），因此传入原始
     * 文本即可；已经渲染过的 {@code §} 色码再渲染一次也不会被破坏。
     * 内容为空或仅含空白时静默跳过（不发前缀、不发空行）。
     */
    void sendRaw(@NotNull CommandSender sender, @NotNull String message);

    /**
     * 获取配置的前缀（未配置 prefixKey 时返回空字符串）
     */
    @NotNull String prefix();

    /**
     * 插件语言代码 → Minecraft 客户端语言代码（如 en → en_gb）。
     * 未映射时返回小写化处理的语言代码。
     */
    @NotNull String getMinecraftLanguageCode(@NotNull String languageCode);

    /**
     * 重载所有语言文件（重读 jar 默认与用户文件，并补齐缺失键）
     */
    void reload();
}
