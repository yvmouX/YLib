package cn.yvmou.ylib.command;

import cn.yvmou.ylib.Notices;
import cn.yvmou.ylib.command.args.Argument;
import cn.yvmou.ylib.command.context.CommandContext;
import cn.yvmou.ylib.command.exception.CommandParseException;
import cn.yvmou.ylib.command.exception.CommandValidationException;
import cn.yvmou.ylib.command.tree.CommandNode;
import org.bukkit.command.CommandSender;

import java.util.*;

public class CommandDispatcher {
    // 当前传入的 root 命令节点已应用配置(commands.yml)覆盖（别名、描述、权限）
    public void execute(CommandNode root, CommandSender sender, String[] args, String label) throws Exception {
        Map<String, Object> parsedArgs = new HashMap<>();
        List<Argument<?>> parsedArguments = new ArrayList<>(); // Track parsed arguments for validation
        CommandNode currentNode = root;
        int argIndex = 0;

        // 首先对根节点命令进行启用、权限和需求检查
        if (!root.isEnabled()) return;
        if (!validatePermissionAndConditions(sender, root)) return;

        // 遍历参数
        while (argIndex < args.length) {
            String currentArg = args[argIndex];
            boolean matched = false;
            CommandParseException parseFailure = null;
            CommandNode deniedNode = null;

            // 1. 优先匹配精确字面量及其别名（防止参数节点或贪婪参数吞掉子命令字面量）
            for (CommandNode child : currentNode.getChildren()) {
                if (!child.isEnabled() || !child.isLiteral()) continue;
                if (matchesLiteral(child, currentArg)) {
                    if (!validatePermissionAndConditions(sender, child)) return;
                    currentNode = child;
                    matched = true;
                    argIndex++;
                    break;
                }
            }

            // 2. 匹配非贪婪参数节点
            if (!matched) {
                for (CommandNode child : currentNode.getChildren()) {
                    if (!child.isEnabled() || !child.isArgument() || child.getArgument().isGreedy()) continue;
                    if (!hasPermission(sender, child) || !hasRequirement(sender, child)) {
                        if (deniedNode == null) {
                            deniedNode = child;
                        }
                        continue;
                    }
                    try {
                        Argument<?> argument = child.getArgument();
                        Object value = argument.parse(sender, currentArg);
                        parsedArgs.put(argument.getName(), value);
                        parsedArguments.add(argument);

                        currentNode = child;
                        matched = true;
                        argIndex++;
                        break;
                    } catch (CommandParseException error) {
                        parseFailure = error;
                    }
                }
            }

            // 3. 匹配贪婪参数节点（捕获剩余全部 token 并以空格拼接）
            if (!matched) {
                for (CommandNode child : currentNode.getChildren()) {
                    if (!child.isEnabled() || !child.isArgument() || !child.getArgument().isGreedy()) continue;
                    if (!hasPermission(sender, child) || !hasRequirement(sender, child)) {
                        if (deniedNode == null) {
                            deniedNode = child;
                        }
                        continue;
                    }
                    try {
                        Argument<?> argument = child.getArgument();
                        String joined = joinArgs(args, argIndex);
                        Object value = argument.parse(sender, joined);
                        parsedArgs.put(argument.getName(), value);
                        parsedArguments.add(argument);

                        currentNode = child;
                        matched = true;
                        argIndex = args.length;
                        break;
                    } catch (CommandParseException error) {
                        parseFailure = error;
                    }
                }
            }

            if (!matched) {
                if (deniedNode != null && parseFailure == null) {
                    validatePermissionAndConditions(sender, deniedNode);
                    return;
                }
                if (parseFailure != null && parseFailure.getMessage() != null) {
                    throw new CommandParseException("未知参数: " + currentArg + "（" + parseFailure.getMessage() + "）");
                }
                throw new CommandParseException("未知参数: " + currentArg);
            }
        }

        // 所有参数处理完毕，递归为未提供的可选参数链填充默认值
        fillOptionalDefaults(currentNode, parsedArgs);

        // 检查当前节点是否有 Executor
        if (currentNode.getExecutor() == null) {
            throw new CommandParseException("命令未完成"); // 这通常意味着参数不足
        }

        // 构建上下文
        CommandContext context = new CommandContext(sender, parsedArgs, args, label);
        
        // 执行验证器 (Post-parsing validation)
        validateArguments(context, parsedArguments);

        // 执行命令
        currentNode.getExecutor().execute(sender, context);
    }

    public List<String> tabComplete(CommandNode root, CommandSender sender, String[] args) {
        if (args == null || args.length == 0) {
            return Collections.emptyList();
        }
        if (!isAccessible(sender, root)) {
            return Collections.emptyList();
        }

        CommandNode currentNode = root;
        int argIndex = 0;

        // 定位到最后一个匹配的节点
        while (argIndex < args.length - 1) {
            String currentArg = args[argIndex];
            boolean matched = false;

            // 1. 优先匹配字面量及其别名
            for (CommandNode child : currentNode.getChildren()) {
                if (!child.isLiteral()) continue;
                if (matchesLiteral(child, currentArg) && isAccessible(sender, child)) {
                    currentNode = child;
                    matched = true;
                    break;
                }
            }

            // 2. 匹配非贪婪参数
            if (!matched) {
                for (CommandNode child : currentNode.getChildren()) {
                    if (!child.isArgument() || child.getArgument().isGreedy()) continue;
                    if (!isAccessible(sender, child)) continue;
                    try {
                        child.getArgument().parse(sender, currentArg);
                        currentNode = child;
                        matched = true;
                        break;
                    } catch (CommandParseException ignored) {
                    }
                }
            }

            // 3. 命中贪婪参数：后续所有 token 均属于该参数本身
            if (!matched) {
                for (CommandNode child : currentNode.getChildren()) {
                    if (!child.isArgument() || !child.getArgument().isGreedy()) continue;
                    if (!isAccessible(sender, child)) continue;
                    Argument<?> greedyArg = child.getArgument();
                    if (!greedyArg.hasSuggestionProvider()) {
                        return Collections.emptyList();
                    }
                    CommandContext partialContext = new CommandContext(sender, Collections.emptyMap(), args, "");
                    return greedyArg.suggest(sender, partialContext, args[args.length - 1]);
                }
                return Collections.emptyList();
            }
            argIndex++;
        }

        // 当前 args[args.length - 1] 是正在输入的参数
        String currentInput = args[args.length - 1];
        String lowerInput = currentInput.toLowerCase(Locale.ROOT);
        Set<String> completions = new LinkedHashSet<String>();
        CommandContext partialContext = new CommandContext(sender, Collections.emptyMap(), args, "");

        for (CommandNode child : currentNode.getChildren()) {
            if (!isAccessible(sender, child)) continue;

            if (child.isLiteral()) {
                if (child.getLiteral().toLowerCase(Locale.ROOT).startsWith(lowerInput)) {
                    completions.add(child.getLiteral());
                }
                if (!lowerInput.isEmpty() && child.getAliases() != null) {
                    for (String alias : child.getAliases()) {
                        if (alias != null && !alias.isEmpty()
                                && alias.toLowerCase(Locale.ROOT).startsWith(lowerInput)) {
                            completions.add(alias);
                        }
                    }
                }
            } else if (child.isArgument()) {
                completions.addAll(child.getArgument().suggest(sender, partialContext, currentInput));
            }
        }

        return new ArrayList<String>(completions);
    }

    private static boolean matchesLiteral(CommandNode node, String input) {
        if (node.getLiteral().equalsIgnoreCase(input)) {
            return true;
        }
        List<String> aliases = node.getAliases();
        if (aliases != null) {
            for (String alias : aliases) {
                if (alias != null && alias.equalsIgnoreCase(input)) {
                    return true;
                }
            }
        }
        return false;
    }

    private static String joinArgs(String[] args, int fromIndex) {
        StringBuilder sb = new StringBuilder();
        for (int i = fromIndex; i < args.length; i++) {
            if (i > fromIndex) {
                sb.append(' ');
            }
            sb.append(args[i]);
        }
        return sb.toString();
    }

    private static void fillOptionalDefaults(CommandNode node, Map<String, Object> parsedArgs) {
        for (CommandNode child : node.getChildren()) {
            if (child.isArgument() && child.getArgument().isOptional()
                    && !parsedArgs.containsKey(child.getArgument().getName())) {
                parsedArgs.put(child.getArgument().getName(), child.getArgument().getDefaultValue());
                fillOptionalDefaults(child, parsedArgs);
            }
        }
    }

    /*
       ┌─────────────────────────────────────────────────────────────────┐
       │  私有方法 | Private Method
       └─────────────────────────────────────────────────────────────────┘
     */

    private boolean validatePermissionAndConditions(CommandSender sender, CommandNode node) {
        if (!hasPermission(sender, node)) {
            // 玩家提示走 Notices：它是发给发送者的游戏消息，不是日志。
            // 早先走 Logger.toLog(sender).error(...)，那条路会在控制台留下一条 "YLib error" 记录。
            Notices.error(sender, "没有权限执行此命令");
            return false;
        }
        if (!hasRequirement(sender, node)) {
            Notices.error(sender, "没有满足命令需求");
            return false;
        }
        return true;
    }

    /**
     * 判断指定发送者是否对命令节点具有可见/可执行权限：
     * 节点必须处于启用状态且通过自身权限与 {@code requirement} 校验；
     * 若节点本身没有执行器且存在子节点，则至少需要有一个可访问的子节点。
     */
    public static boolean isAccessible(CommandSender sender, CommandNode node) {
        if (node == null || !node.isEnabled()) {
            return false;
        }
        if (!hasPermission(sender, node) || !hasRequirement(sender, node)) {
            return false;
        }
        List<CommandNode> children = node.getChildren();
        if (node.getExecutor() != null || children.isEmpty()) {
            return true;
        }
        for (CommandNode child : children) {
            if (isAccessible(sender, child)) {
                return true;
            }
        }
        return false;
    }

    // 当node中没有权限配置时，默认返回true
    public static boolean hasPermission(CommandSender sender, CommandNode node) {
        if (node.getPermission() != null && !node.getPermission().isEmpty()) {
            return sender.hasPermission(node.getPermission());
        }
        return true;
    }

    // 当node中没有需求配置时，默认返回true
    public static boolean hasRequirement(CommandSender sender, CommandNode node) {
        if (node.getRequirement() != null) {
            return node.getRequirement().test(sender);
        }
        return true;
    }

    @SuppressWarnings("unchecked")
    private void validateArguments(CommandContext context, List<Argument<?>> arguments) throws CommandValidationException {
        for (Argument<?> argument : arguments) {
            Object value = context.get(argument.getName());
            if (value != null) {
                // 强制转换以调用 validate，因为我们在 Argument 类中定义了 validate(Context, T)
                // 这里利用泛型擦除，虽然有风险但由于 value 是由 parse 产生的，类型应该匹配
                ((Argument<Object>) argument).validate(context, value);
            }
        }
    }
}
