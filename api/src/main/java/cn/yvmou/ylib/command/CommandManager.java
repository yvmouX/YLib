package cn.yvmou.ylib.command;

import cn.yvmou.ylib.command.annotation.Command;
import cn.yvmou.ylib.command.annotation.SubCommand;
import cn.yvmou.ylib.command.tree.CommandNode;
import org.jetbrains.annotations.NotNull;

import java.util.Set;

/**
 * 命令管理器接口
 * <p>
 * 提供命令注册和管理功能，支持基于注解的命令系统。
 * </p>
 *
 * <p>使用示例：</p>
 * <pre>{@code
 * @Command(name = "mycmd", description = "My Command")
 * public class MyCommand {
 *     @SubCommand("test")
 *     public void test(CommandSender sender) {
 *         // ...
 *     }
 * }
 * 
 * // 注册命令
 * commandManager.register(new MyCommand());
 * }</pre>
 *
 * @author yvmou
 * @since 1.0.0
 */
public interface CommandManager {

    /**
     * 注册命令
     * <p>
     * 该方法会自动扫描类中的 {@link Command} 和
     * {@link SubCommand} 注解，
     * 并注册相应的命令。
     * </p>
     *
     * @param commandInstance 带有注解的命令实例
     */
    void register(@NotNull Object commandInstance);

    /**
     * 注册一棵直接建好的命令树。
     * <p>
     * 注解不够用时（自定义解析、复杂树结构）用 {@link CommandNode} 手工建树，
     * 再用这个重载注册；与 {@link #register(Object)} 的区别只是省掉了「传个 Object 让框架猜」
     * 这一步，编译期就能确认传进来的确实是一棵命令树。
     * </p>
     *
     * <pre>{@code
     * CommandNode root = CommandNode.literal("shop")
     *         .then(CommandNode.literal("buy")
     *                 .then(CommandNode.argument(Argument.integer("amount"))
     *                         .executes((sender, ctx) -> { ... })));
     *
     * commandManager.register(root);
     * }</pre>
     *
     * @param root 命令树根节点
     */
    void register(@NotNull CommandNode root);

    /**
     * 动态注销已注册的命令及其全部别名（含插件命名空间前缀项），并尝试刷新在线玩家命令树。
     * <p>
     * 适用于模块停用、插件热切换等场景，确保卸载后不抢占其他插件命令。
     * </p>
     *
     * @param name 命令主名称（忽略大小写）
     * @return 如果此前由本管理器注册并已成功注销则返回 {@code true}，未找到则返回 {@code false}
     */
    boolean unregisterCommand(@NotNull String name);

    /**
     * 动态注销由本管理器注册的全部命令及其别名，并尝试刷新在线玩家命令树。
     */
    void unregisterAll();

    /**
     * 检查指定主名称的命令当前是否已注册在本管理器中。
     *
     * @param name 命令主名称（忽略大小写）
     * @return 是否已注册
     */
    boolean isRegistered(@NotNull String name);

    /**
     * 获取当前已注册的全部命令主名称集合（小写，不可变快照）。
     *
     * @return 命令主名称集合
     */
    @NotNull
    Set<String> getRegisteredCommands();

    /**
     * 重新加载所有命令配置
     * <p>
     * 重新读取 commands.yml 并将配置应用到所有已注册的命令上。
     * 支持更新权限、描述、别名和启用状态（禁用时动态从 CommandMap 注销）。
     * </p>
     */
    void reload();
}
