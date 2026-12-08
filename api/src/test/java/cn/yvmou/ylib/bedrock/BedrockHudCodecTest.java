package cn.yvmou.ylib.bedrock;

import cn.yvmou.ylib.text.TextRenderer;
import net.kyori.adventure.text.serializer.plain.PlainTextComponentSerializer;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.Mockito;

import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;

class BedrockHudCodecTest {

    @AfterEach
    void tearDown() {
        BedrockClients.registerDetector(null);
    }

    @Test
    void encodeAndDecodeSeasonWithChineseText() {
        String encoded = BedrockHudCodec.encodeSeason(
                BedrockHudCodec.SEASON_SPRING,
                "星启元年",
                "春季",
                " 第12日"
        );
        assertEquals("PTHUD:C:1027033星启元年春季 第12日", encoded);

        // 模拟 Geyser 附加前导 §r 后按基岩字节切片解码
        BedrockHudCodec.DecodedFrame decoded = BedrockHudCodec.decodeFrame("\u00A7r" + encoded, 1, 3);
        assertNotNull(decoded);
        assertEquals(BedrockHudCodec.CHANNEL_SEASON, decoded.channel());
        assertEquals("1", decoded.flags());
        assertEquals("星启元年", decoded.field(0));
        assertEquals("春季", decoded.field(1));
        assertEquals(" 第12日", decoded.field(2));

        // 确认经过 YLib TextRenderer.parse 后逐字节完全保持不变
        String renderedPlain = PlainTextComponentSerializer.plainText().serialize(TextRenderer.parse(encoded));
        assertEquals(encoded, renderedPlain);
    }

    @Test
    void encodeAndDecodeManaNormalLowHotAndEmptyRegen() {
        String encoded = BedrockHudCodec.encodeMana(BedrockHudCodec.MANA_STATE_HOT, true, "84/120", "+4.5/s");
        assertEquals("PTHUD:M:2101984/120+4.5/s", encoded);

        BedrockHudCodec.DecodedFrame decoded = BedrockHudCodec.decodeFrame("\u00A7r" + encoded, 2, 2);
        assertNotNull(decoded);
        assertEquals(BedrockHudCodec.CHANNEL_MANA, decoded.channel());
        assertEquals("21", decoded.flags());
        assertEquals("84/120", decoded.field(0));
        assertEquals("+4.5/s", decoded.field(1));

        String fullMana = BedrockHudCodec.encodeMana(BedrockHudCodec.MANA_STATE_NORMAL, false, "0/100", "");
        BedrockHudCodec.DecodedFrame fullDecoded = BedrockHudCodec.decodeFrame("\u00A7r\u00A7f" + fullMana, 2, 2);
        assertNotNull(fullDecoded);
        assertEquals("00", fullDecoded.flags());
        assertEquals("0/100", fullDecoded.field(0));
        assertEquals("", fullDecoded.field(1));
    }

    @Test
    void sanitizeStripsUnsafeControlAndMarkupChars() {
        String encoded = BedrockHudCodec.encodeSeason(
                BedrockHudCodec.seasonCodeOf("冬"),
                "<red>^星启&e元年§a",
                "冬季",
                " 第1日\n"
        );
        BedrockHudCodec.DecodedFrame decoded = BedrockHudCodec.decodeFrame(encoded, 1, 3);
        assertNotNull(decoded);
        assertEquals("4", decoded.flags());
        assertEquals("red星启e元年a", decoded.field(0));
        assertEquals("冬季", decoded.field(1));
        assertEquals(" 第1日", decoded.field(2));
        assertEquals(encoded, PlainTextComponentSerializer.plainText().serialize(TextRenderer.parse(encoded)));
    }

    @Test
    void bedrockClientsSupportsCustomDetectorAndNullSafety() {
        assertFalse(BedrockClients.isBedrock((Player) null));
        assertFalse(BedrockClients.isBedrock((UUID) null));

        Player mockPlayer = Mockito.mock(Player.class);
        UUID id = UUID.randomUUID();
        Mockito.when(mockPlayer.getUniqueId()).thenReturn(id);

        BedrockClients.registerDetector(p -> id.equals(p.getUniqueId()));
        assertTrue(BedrockClients.isBedrock(mockPlayer));

        BedrockClients.registerDetector(p -> false);
        assertFalse(BedrockClients.isBedrock(mockPlayer));
    }
}
