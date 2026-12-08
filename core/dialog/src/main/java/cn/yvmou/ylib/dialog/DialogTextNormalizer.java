package cn.yvmou.ylib.dialog;

import cn.yvmou.ylib.dialog.spi.DialogTextRenderer;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Collections;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * 零外部依赖的弹窗富文本规整与降级转换器（严格 Java 8）：
 * <ul>
 *     <li>支持 MiniMessage 标签、传统 {@code &} / {@code §} 色码、{@code &#RRGGBB} / {@code {#RRGGBB}} / {@code &{#RRGGBB}} / {@code §x§R§R§G§G§B§B}</li>
 *     <li>支持 {@code <#RRGGBB>文本</#00FF00>} 渐变写法（同色保留纯色，异色转为 MiniMessage {@code <gradient>}）</li>
 *     <li>完整保留 CraftEngine 自定义标签（如 {@code <image:...>}, {@code <shift:...>}, {@code <global:...>}）</li>
 * </ul>
 */
final class DialogTextNormalizer implements DialogTextRenderer {

    static final DialogTextNormalizer INSTANCE = new DialogTextNormalizer();

    // 最内层 <#RRGGBB>text</#RRGGBB>（跳过转义的 \<#...>，避免外层单色包裹内层渐变时错误截断）
    private static final Pattern PT_GRADIENT = Pattern.compile(
            "(?<!\\\\)<#([0-9a-fA-F]{6})>((?:(?!(?<!\\\\)</?#[0-9a-fA-F]{6}>).)*?)</#([0-9a-fA-F]{6})>",
            Pattern.DOTALL
    );
    private static final Pattern MM_GRADIENT = Pattern.compile(
            "<gradient:((?:#[0-9a-fA-F]{6}:)+#[0-9a-fA-F]{6})>(.*?)</gradient>",
            Pattern.CASE_INSENSITIVE | Pattern.DOTALL
    );
    private static final Pattern MM_HEX = Pattern.compile(
            "<(?:color:)?#([0-9a-fA-F]{6})>",
            Pattern.CASE_INSENSITIVE
    );
    private static final Pattern LEGACY_HEX = Pattern.compile(
            "&?\\{#([0-9a-fA-F]{6})\\}|&#([0-9a-fA-F]{6})"
    );
    private static final Pattern BUKKIT_HEX = Pattern.compile(
            "[&\u00A7][xX](?:[&\u00A7]([0-9a-fA-F])){6}"
    );
    private static final Pattern LEGACY_CODE = Pattern.compile(
            "[&\u00A7]([0-9a-fA-Fk-oK-OrR])"
    );
    private static final Pattern MM_SIMPLE_TAG = Pattern.compile(
            "<(/?)([a-zA-Z_!#][a-zA-Z0-9_#-]*)>"
    );

    private static final Map<String, String> MM_TO_LEGACY = buildMmToLegacyMap();

    private DialogTextNormalizer() {
    }

    @Override
    @NotNull
    public String toMiniMessage(@Nullable String raw) {
        return normalizeToMiniMessage(raw);
    }

    @NotNull
    static String normalizeToMiniMessage(@Nullable String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String result = input;

        // 1. <#RRGGBB>text</#RRGGBB>（异色转为 MiniMessage 渐变；支持外层同色包裹内层渐变，最多迭代 8 轮防恶意构造）
        for (int pass = 0; pass < 8; pass++) {
            Matcher ptMm = PT_GRADIENT.matcher(result);
            if (!ptMm.find()) {
                break;
            }
            StringBuffer sb = new StringBuffer(result.length() + 16);
            boolean changed = false;
            ptMm.reset();
            while (ptMm.find()) {
                String startHex = ptMm.group(1);
                String body = ptMm.group(2);
                String endHex = ptMm.group(3);
                String repl;
                if (startHex.equalsIgnoreCase(endHex)) {
                    repl = ptMm.group(0);
                } else {
                    repl = "<gradient:#" + startHex + ":#" + endHex + ">" + body + "</gradient>";
                    changed = true;
                }
                ptMm.appendReplacement(sb, Matcher.quoteReplacement(repl));
            }
            ptMm.appendTail(sb);
            result = sb.toString();
            if (!changed) {
                break;
            }
        }

        // 2. Bukkit §x§R§R§G§G§B§B -> <#RRGGBB>
        Matcher bx = BUKKIT_HEX.matcher(result);
        if (bx.find()) {
            StringBuffer sb = new StringBuffer(result.length());
            bx.reset();
            while (bx.find()) {
                String match = bx.group();
                StringBuilder hex = new StringBuilder(6);
                for (int i = 3; i < match.length(); i += 2) {
                    hex.append(match.charAt(i));
                }
                bx.appendReplacement(sb, Matcher.quoteReplacement("<#" + hex + ">"));
            }
            bx.appendTail(sb);
            result = sb.toString();
        }

        // 3. &#RRGGBB / &{#RRGGBB} / {#RRGGBB} -> <#RRGGBB>
        Matcher lh = LEGACY_HEX.matcher(result);
        if (lh.find()) {
            StringBuffer sb = new StringBuffer(result.length());
            lh.reset();
            while (lh.find()) {
                String hex = lh.group(1) != null ? lh.group(1) : lh.group(2);
                lh.appendReplacement(sb, Matcher.quoteReplacement("<#" + hex + ">"));
            }
            lh.appendTail(sb);
            result = sb.toString();
        }

        // 4. &0-&f / &k-&r / §0-§r -> MiniMessage 标准标签
        Matcher lc = LEGACY_CODE.matcher(result);
        if (lc.find()) {
            StringBuffer sb = new StringBuffer(result.length() + 16);
            lc.reset();
            while (lc.find()) {
                char code = Character.toLowerCase(lc.group(1).charAt(0));
                lc.appendReplacement(sb, Matcher.quoteReplacement(legacyCharToMiniMessage(code)));
            }
            lc.appendTail(sb);
            result = sb.toString();
        }

        return result;
    }

    /**
     * 降级为 Bukkit {@code §} 传统格式（含 {@code §x§R§R§G§G§B§B} 十六进制与逐字渐变），
     * 供纯 Spigot 环境执行 {@code message:} 动作时使用；CraftEngine {@code <image:...>} 标签原样保留。
     */
    @NotNull
    static String toLegacy(@Nullable String input) {
        if (input == null || input.isEmpty()) {
            return "";
        }
        String result = normalizeToMiniMessage(input);

        // 1. MiniMessage <gradient:#A:#B[:#C]>text</gradient> -> 逐字 §x 渐变
        Matcher mmGrad = MM_GRADIENT.matcher(result);
        if (mmGrad.find()) {
            StringBuffer sb = new StringBuffer(result.length() * 2);
            mmGrad.reset();
            while (mmGrad.find()) {
                String[] stops = mmGrad.group(1).replace("#", "").split(":");
                String body = mmGrad.group(2);
                mmGrad.appendReplacement(sb, Matcher.quoteReplacement(applyMultiStopGradient(body, stops)));
            }
            mmGrad.appendTail(sb);
            result = sb.toString();
        }

        // 2. MiniMessage <#RRGGBB> / <color:#RRGGBB> -> §x§R§R§G§G§B§B
        Matcher mmHex = MM_HEX.matcher(result);
        if (mmHex.find()) {
            StringBuffer sb = new StringBuffer(result.length() + 16);
            mmHex.reset();
            while (mmHex.find()) {
                mmHex.appendReplacement(sb, Matcher.quoteReplacement(toSectionHex(mmHex.group(1))));
            }
            mmHex.appendTail(sb);
            result = sb.toString();
        }

        // 3. MiniMessage 命名颜色与装饰标签（跳过未知标签如 <image:...>）
        Matcher mmTag = MM_SIMPLE_TAG.matcher(result);
        if (mmTag.find()) {
            StringBuffer sb = new StringBuffer(result.length());
            mmTag.reset();
            while (mmTag.find()) {
                boolean closing = !mmTag.group(1).isEmpty();
                String tagName = mmTag.group(2).toLowerCase(Locale.ROOT);
                if (closing) {
                    if (tagName.startsWith("#") || MM_TO_LEGACY.containsKey(tagName)
                            || "gradient".equals(tagName) || "color".equals(tagName)) {
                        mmTag.appendReplacement(sb, "\u00A7r");
                    } else {
                        mmTag.appendReplacement(sb, Matcher.quoteReplacement(mmTag.group(0)));
                    }
                } else if (tagName.startsWith("!")) {
                    String target = tagName.substring(1);
                    if (MM_TO_LEGACY.containsKey(target)) {
                        mmTag.appendReplacement(sb, "");
                    } else {
                        mmTag.appendReplacement(sb, Matcher.quoteReplacement(mmTag.group(0)));
                    }
                } else {
                    String replacement = MM_TO_LEGACY.get(tagName);
                    if (replacement != null) {
                        mmTag.appendReplacement(sb, Matcher.quoteReplacement(replacement));
                    } else {
                        mmTag.appendReplacement(sb, Matcher.quoteReplacement(mmTag.group(0)));
                    }
                }
            }
            mmTag.appendTail(sb);
            result = sb.toString();
        }

        return result;
    }

    private static String legacyCharToMiniMessage(char code) {
        switch (code) {
            case '0': return "<black>";
            case '1': return "<dark_blue>";
            case '2': return "<dark_green>";
            case '3': return "<dark_aqua>";
            case '4': return "<dark_red>";
            case '5': return "<dark_purple>";
            case '6': return "<gold>";
            case '7': return "<gray>";
            case '8': return "<dark_gray>";
            case '9': return "<blue>";
            case 'a': return "<green>";
            case 'b': return "<aqua>";
            case 'c': return "<red>";
            case 'd': return "<light_purple>";
            case 'e': return "<yellow>";
            case 'f': return "<white>";
            case 'k': return "<obfuscated>";
            case 'l': return "<bold>";
            case 'm': return "<strikethrough>";
            case 'n': return "<underlined>";
            case 'o': return "<italic>";
            case 'r': return "<reset>";
            default: return "";
        }
    }

    private static String toSectionHex(String hex) {
        StringBuilder sb = new StringBuilder(14);
        sb.append("\u00A7x");
        for (int i = 0; i < 6; i++) {
            sb.append('\u00A7').append(Character.toLowerCase(hex.charAt(i)));
        }
        return sb.toString();
    }

    private static String applyMultiStopGradient(String text, String[] hexStops) {
        if (text == null || text.isEmpty() || hexStops == null || hexStops.length == 0) {
            return "";
        }
        int[] codePoints = text.codePoints().toArray();
        int len = codePoints.length;
        if (hexStops.length == 1) {
            return toSectionHex(hexStops[0]) + text;
        }
        int[][] rgb = new int[hexStops.length][3];
        for (int i = 0; i < hexStops.length; i++) {
            String h = hexStops[i];
            rgb[i][0] = Integer.parseInt(h.substring(0, 2), 16);
            rgb[i][1] = Integer.parseInt(h.substring(2, 4), 16);
            rgb[i][2] = Integer.parseInt(h.substring(4, 6), 16);
        }

        int segments = hexStops.length - 1;
        StringBuilder sb = new StringBuilder(len * 16);
        for (int i = 0; i < len; i++) {
            double pos = len == 1 ? 0.0 : ((double) i / (len - 1)) * segments;
            int seg = Math.min(segments - 1, (int) Math.floor(pos));
            double local = pos - seg;
            int r = (int) Math.round(rgb[seg][0] + (rgb[seg + 1][0] - rgb[seg][0]) * local);
            int g = (int) Math.round(rgb[seg][1] + (rgb[seg + 1][1] - rgb[seg][1]) * local);
            int b = (int) Math.round(rgb[seg][2] + (rgb[seg + 1][2] - rgb[seg][2]) * local);
            String hex = String.format(Locale.ROOT, "%02x%02x%02x", r, g, b);
            sb.append(toSectionHex(hex)).appendCodePoint(codePoints[i]);
        }
        return sb.toString();
    }

    private static Map<String, String> buildMmToLegacyMap() {
        Map<String, String> m = new HashMap<String, String>(32);
        m.put("black", "\u00A70");
        m.put("dark_blue", "\u00A71");
        m.put("dark_green", "\u00A72");
        m.put("dark_aqua", "\u00A73");
        m.put("dark_red", "\u00A74");
        m.put("dark_purple", "\u00A75");
        m.put("gold", "\u00A76");
        m.put("gray", "\u00A77");
        m.put("grey", "\u00A77");
        m.put("dark_gray", "\u00A78");
        m.put("dark_grey", "\u00A78");
        m.put("blue", "\u00A79");
        m.put("green", "\u00A7a");
        m.put("aqua", "\u00A7b");
        m.put("red", "\u00A7c");
        m.put("light_purple", "\u00A7d");
        m.put("yellow", "\u00A7e");
        m.put("white", "\u00A7f");
        m.put("obfuscated", "\u00A7k");
        m.put("obf", "\u00A7k");
        m.put("bold", "\u00A7l");
        m.put("b", "\u00A7l");
        m.put("strikethrough", "\u00A7m");
        m.put("st", "\u00A7m");
        m.put("underlined", "\u00A7n");
        m.put("u", "\u00A7n");
        m.put("italic", "\u00A7o");
        m.put("i", "\u00A7o");
        m.put("em", "\u00A7o");
        m.put("reset", "\u00A7r");
        return Collections.unmodifiableMap(m);
    }
}
