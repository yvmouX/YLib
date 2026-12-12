package cn.yvmou.ylib.menu.condition;

import cn.yvmou.ylib.utils.StringUtil;

import java.util.Locale;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * 菜单条件比较器与表达式解析工具。
 * <p>
 * 支持运算符：{@code ==}、{@code !=}、{@code >}、{@code >=}、{@code <}、{@code <=}、
 * {@code contains}、{@code starts_with}、{@code ends_with}、{@code regex}、{@code equals_ignore_case}。
 * 数值与关系比较自动识别两侧为合法有限数字时按数值比较，否则退化为字符串比较。
 */
public final class ConditionEval {

    private static final String[] SYMBOL_OPERATORS = {
            "==~", ">=", "<=", "==", "!=", "<>", "=~", ">", "<", "="
    };

    private static final String[] WORD_OPERATORS = {
            "equals_ignore_case", "equals-ignore-case",
            "starts_with", "starts-with", "startswith",
            "ends_with", "ends-with", "endswith",
            "not_equals", "not-equals",
            "contains", "matches", "regex", "equals",
            "gte", "lte", "gt", "ge", "lt", "le", "eq", "ne", "ieq"
    };

    private ConditionEval() {
    }

    /**
     * 拆解后的三元比较表达式（{@code left op right}）。
     */
    public static final class ParsedExpression {

        private final String left;
        private final String operator;
        private final String right;

        public ParsedExpression(String left, String operator, String right) {
            this.left = left;
            this.operator = operator;
            this.right = right;
        }

        public String left() {
            return left;
        }

        public String operator() {
            return operator;
        }

        public String right() {
            return right;
        }
    }

    /**
     * 执行两侧值比较（自动识别数字比较否则字符串比较）。
     */
    public static boolean compare(String left, String operator, String right) {
        String l = left == null ? "" : left;
        String r = right == null ? "" : right;
        String op = normalizeOperator(operator);

        if ("==".equals(op)) {
            Double ln = tryParseNumber(l);
            Double rn = tryParseNumber(r);
            if (ln != null && rn != null) {
                return ln.doubleValue() == rn.doubleValue();
            }
            return l.equals(r);
        }
        if ("!=".equals(op)) {
            return !compare(l, "==", r);
        }
        if (">".equals(op) || ">=".equals(op) || "<".equals(op) || "<=".equals(op)) {
            Double ln = tryParseNumber(l);
            Double rn = tryParseNumber(r);
            if (ln != null && rn != null) {
                return compareNumeric(ln.doubleValue(), op, rn.doubleValue());
            }
            int cmp = l.compareTo(r);
            if (">".equals(op)) {
                return cmp > 0;
            }
            if (">=".equals(op)) {
                return cmp >= 0;
            }
            if ("<".equals(op)) {
                return cmp < 0;
            }
            return cmp <= 0;
        }
        if ("equals_ignore_case".equals(op)) {
            return l.equalsIgnoreCase(r);
        }
        if ("contains".equals(op)) {
            return l.contains(r);
        }
        if ("starts_with".equals(op)) {
            return l.startsWith(r);
        }
        if ("ends_with".equals(op)) {
            return l.endsWith(r);
        }
        if ("regex".equals(op)) {
            try {
                return Pattern.compile(r).matcher(l).matches();
            } catch (PatternSyntaxException invalid) {
                return false;
            }
        }
        return false;
    }

    /**
     * 执行双精度数值与阈值比较。
     */
    public static boolean compareNumeric(double left, String operator, double right) {
        String op = normalizeOperator(operator);
        if (Double.isNaN(left) || Double.isNaN(right)) {
            return "!=".equals(op);
        }
        if ("==".equals(op)) {
            return left == right;
        }
        if ("!=".equals(op)) {
            return left != right;
        }
        if (">".equals(op)) {
            return left > right;
        }
        if (">=".equals(op)) {
            return left >= right;
        }
        if ("<".equals(op)) {
            return left < right;
        }
        if ("<=".equals(op)) {
            return left <= right;
        }
        return compare(String.valueOf(left), op, String.valueOf(right));
    }

    /**
     * 将比较运算符别名归一化为规范运算符名。
     */
    public static String normalizeOperator(String raw) {
        if (StringUtil.isBlank(raw)) {
            return "==";
        }
        String op = raw.trim().toLowerCase(Locale.ROOT).replace('-', '_');
        if ("=".equals(op) || "==".equals(op) || "eq".equals(op) || "equals".equals(op)) {
            return "==";
        }
        if ("!=".equals(op) || "<>".equals(op) || "ne".equals(op) || "not_equals".equals(op)) {
            return "!=";
        }
        if (">".equals(op) || "gt".equals(op)) {
            return ">";
        }
        if (">=".equals(op) || "ge".equals(op) || "gte".equals(op)) {
            return ">=";
        }
        if ("<".equals(op) || "lt".equals(op)) {
            return "<";
        }
        if ("<=".equals(op) || "le".equals(op) || "lte".equals(op)) {
            return "<=";
        }
        if ("equals_ignore_case".equals(op) || "ieq".equals(op) || "==~".equals(op)) {
            return "equals_ignore_case";
        }
        if ("contains".equals(op)) {
            return "contains";
        }
        if ("starts_with".equals(op) || "startswith".equals(op)) {
            return "starts_with";
        }
        if ("ends_with".equals(op) || "endswith".equals(op)) {
            return "ends_with";
        }
        if ("regex".equals(op) || "matches".equals(op) || "=~".equals(op)) {
            return "regex";
        }
        return op;
    }

    /**
     * 将比较表达式字符串（如 {@code "{arg.tab} == vip"} 或 {@code "%player_level% >= 10"}）
     * 拆解为 {@link ParsedExpression}；不含已知运算符时返回 {@code null}。
     */
    public static ParsedExpression parseExpression(String expression) {
        if (StringUtil.isBlank(expression)) {
            return null;
        }
        String trimmed = expression.trim();

        // 1. 优先扫描空白分隔的词法运算符（contains / starts_with / ends_with / regex / equals_ignore_case 等）
        ParsedExpression wordMatch = findWordOperator(trimmed);
        if (wordMatch != null) {
            return wordMatch;
        }

        // 2. 扫描符号运算符（跳过引号 / {..} / %..% 内部）
        int braceDepth = 0;
        boolean inPercent = false;
        char quote = 0;
        for (int i = 0; i < trimmed.length(); i++) {
            char c = trimmed.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            if (c == '{') {
                braceDepth++;
                continue;
            }
            if (c == '}' && braceDepth > 0) {
                braceDepth--;
                continue;
            }
            if (c == '%') {
                inPercent = !inPercent;
                continue;
            }
            if (inPercent && Character.isWhitespace(c)) {
                inPercent = false;
            }
            if (braceDepth > 0 || inPercent) {
                continue;
            }
            for (String op : SYMBOL_OPERATORS) {
                if (trimmed.startsWith(op, i)) {
                    String left = unquote(trimmed.substring(0, i).trim());
                    String right = unquote(trimmed.substring(i + op.length()).trim());
                    if (!left.isEmpty()) {
                        return new ParsedExpression(left, normalizeOperator(op), right);
                    }
                }
            }
        }
        return null;
    }

    /**
     * 解析前缀带可选运算符的阈值写法（如 {@code ">= 10"}、{@code "< 5"} 或 {@code "10"}）。
     */
    public static ParsedExpression parseThreshold(String raw, String defaultOperator) {
        String fallbackOp = normalizeOperator(defaultOperator);
        if (StringUtil.isBlank(raw)) {
            return new ParsedExpression("", fallbackOp, "");
        }
        String trimmed = raw.trim();
        for (String op : SYMBOL_OPERATORS) {
            if (trimmed.startsWith(op)) {
                String value = unquote(trimmed.substring(op.length()).trim());
                return new ParsedExpression("", normalizeOperator(op), value);
            }
        }
        return new ParsedExpression("", fallbackOp, unquote(trimmed));
    }

    /**
     * 尝试解析有限十进制数；非数字或 {@code NaN/Infinity} 返回 {@code null}。
     */
    public static Double tryParseNumber(String raw) {
        if (raw == null) {
            return null;
        }
        String trimmed = raw.trim();
        if (trimmed.isEmpty()) {
            return null;
        }
        try {
            double value = Double.parseDouble(trimmed);
            if (Double.isNaN(value) || Double.isInfinite(value)) {
                return null;
            }
            return Double.valueOf(value);
        } catch (NumberFormatException ignored) {
            return null;
        }
    }

    /**
     * 解析概率值：支持 {@code 0..1} 小数（如 {@code 0.25}）与 {@code 0..100%} 百分比（如 {@code "25%"} 或 {@code 25}）。
     * 结果钳制到 {@code [0.0, 1.0]}，非法输入返回 {@code 0.0}。
     */
    public static double parseProbability(Object raw) {
        if (raw == null) {
            return 0.0D;
        }
        if (raw instanceof Number) {
            double v = ((Number) raw).doubleValue();
            if (Double.isNaN(v) || Double.isInfinite(v)) {
                return 0.0D;
            }
            double prob = v > 1.0D ? (v / 100.0D) : v;
            return Math.max(0.0D, Math.min(1.0D, prob));
        }
        String text = String.valueOf(raw).trim();
        if (text.isEmpty()) {
            return 0.0D;
        }
        boolean percent = text.endsWith("%");
        if (percent) {
            text = text.substring(0, text.length() - 1).trim();
        }
        Double parsed = tryParseNumber(text);
        if (parsed == null) {
            return 0.0D;
        }
        double v = parsed.doubleValue();
        double prob = (percent || v > 1.0D) ? (v / 100.0D) : v;
        return Math.max(0.0D, Math.min(1.0D, prob));
    }

    /**
     * 查找不在 {@code {...}}、{@code %...%} 或引号内部的第一个冒号下标；未找到返回 {@code -1}。
     */
    public static int findTopLevelColon(String text) {
        if (text == null || text.isEmpty()) {
            return -1;
        }
        int braceDepth = 0;
        boolean inPercent = false;
        char quote = 0;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            if (c == '{') {
                braceDepth++;
                continue;
            }
            if (c == '}' && braceDepth > 0) {
                braceDepth--;
                continue;
            }
            if (c == '%') {
                inPercent = !inPercent;
                continue;
            }
            if (inPercent && Character.isWhitespace(c)) {
                inPercent = false;
            }
            if (braceDepth == 0 && !inPercent && c == ':') {
                return i;
            }
        }
        return -1;
    }

    /** 剥除成对的外层单引号或双引号。 */
    public static String unquote(String text) {
        if (text == null || text.length() < 2) {
            return text == null ? "" : text;
        }
        char first = text.charAt(0);
        char last = text.charAt(text.length() - 1);
        if ((first == '\'' && last == '\'') || (first == '"' && last == '"')) {
            return text.substring(1, text.length() - 1);
        }
        return text;
    }

    private static ParsedExpression findWordOperator(String text) {
        String lower = text.toLowerCase(Locale.ROOT);
        int braceDepth = 0;
        boolean inPercent = false;
        char quote = 0;
        for (int i = 0; i < lower.length(); i++) {
            char c = lower.charAt(i);
            if (quote != 0) {
                if (c == quote) {
                    quote = 0;
                }
                continue;
            }
            if (c == '\'' || c == '"') {
                quote = c;
                continue;
            }
            if (c == '{') {
                braceDepth++;
                continue;
            }
            if (c == '}' && braceDepth > 0) {
                braceDepth--;
                continue;
            }
            if (c == '%') {
                inPercent = !inPercent;
                continue;
            }
            if (inPercent && Character.isWhitespace(c)) {
                inPercent = false;
            }
            if (braceDepth > 0 || inPercent || !Character.isWhitespace(c)) {
                continue;
            }
            int opStart = i;
            while (opStart < lower.length() && Character.isWhitespace(lower.charAt(opStart))) {
                opStart++;
            }
            for (String op : WORD_OPERATORS) {
                int opEnd = opStart + op.length();
                if (opEnd < lower.length()
                        && lower.startsWith(op, opStart)
                        && Character.isWhitespace(lower.charAt(opEnd))) {
                    String left = unquote(text.substring(0, i).trim());
                    String right = unquote(text.substring(opEnd).trim());
                    if (!left.isEmpty()) {
                        return new ParsedExpression(left, normalizeOperator(op), right);
                    }
                }
            }
        }
        return null;
    }
}
