package cn.yvmou.ylib.dialog;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class DialogTextNormalizerTest {

    @Test
    void normalizesLegacyHexAndGradientsWhilePreservingCraftEngineTags() {
        assertEquals("", DialogTextNormalizer.INSTANCE.toMiniMessage(null));
        assertEquals("", DialogTextNormalizer.INSTANCE.toMiniMessage(""));

        // 传统 & 色码 + &#RRGGBB + CraftEngine <image:...>
        String raw = "&e&l黄金勇者 &#FF8800火焰 <image:pt:crown> <shift:-2>";
        String mm = DialogTextNormalizer.INSTANCE.toMiniMessage(raw);
        assertEquals("<yellow><bold>黄金勇者 <#FF8800>火焰 <image:pt:crown> <shift:-2>", mm);

        // Bukkit §x§R§R§G§G§B§B 与 {#RRGGBB}
        String bukkitHex = "\u00A7x\u00A7f\u00A7f\u00A70\u00A70\u00A7a\u00A7a标题 {#112233}副标题";
        assertEquals("<#ff00aa>标题 <#112233>副标题", DialogTextNormalizer.INSTANCE.toMiniMessage(bukkitHex));

        // <#RRGGBB>text</#RRGGBB> 同色保持纯色，异色转为 MiniMessage 渐变
        assertEquals("<#FFD166>纯色</#FFD166>",
                DialogTextNormalizer.INSTANCE.toMiniMessage("<#FFD166>纯色</#FFD166>"));
        assertEquals("<gradient:#FF0000:#00FF00>渐变称号</gradient>",
                DialogTextNormalizer.INSTANCE.toMiniMessage("<#FF0000>渐变称号</#00FF00>"));

        // 外层同色包裹内层渐变，以及转义示例 \<#FF8AE2> 不误触发渐变
        String nested = "<#9CA3AF>前缀 <#FF0000>龙骑士</#00FF00> 后缀</#9CA3AF>";
        assertEquals("<#9CA3AF>前缀 <gradient:#FF0000:#00FF00>龙骑士</gradient> 后缀</#9CA3AF>",
                DialogTextNormalizer.INSTANCE.toMiniMessage(nested));

        String escaped = "<#9CA3AF>写法：\\<#FF8AE2>星光旅人</#9CA3AF><#FF8AE2>星光旅人</#FF8AE2>";
        assertEquals(escaped, DialogTextNormalizer.INSTANCE.toMiniMessage(escaped));
    }

    @Test
    void legacyConversionPreservesCraftEngineTagsAndRendersHex() {
        String raw = "<bold><#FFD166>称号</#FFD166></bold> <image:pt:icon> <#FF0000>AB</#0000FF>";
        String legacy = DialogTextNormalizer.toLegacy(raw);
        assertTrue(legacy.contains("\u00A7l"), "应保留粗体 §l: " + legacy);
        assertTrue(legacy.contains("\u00A7x\u00A7f\u00A7f\u00A7d\u00A71\u00A76\u00A76"), "应包含十六进制 §x 色码: " + legacy);
        assertTrue(legacy.contains("<image:pt:icon>"), "必须原样保留 CraftEngine <image:...> 标签: " + legacy);
        assertTrue(legacy.contains("\u00A7x\u00A7f\u00A7f\u00A70\u00A70\u00A70\u00A70A"), "渐变起点应为 #ff0000: " + legacy);
        assertTrue(legacy.contains("\u00A7x\u00A70\u00A70\u00A70\u00A70\u00A7f\u00A7fB"), "渐变终点应为 #0000ff: " + legacy);
    }
}
