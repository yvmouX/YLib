package cn.yvmou.ylib.bedrock;

import cn.yvmou.ylib.bossbar.BossBarColor;
import cn.yvmou.ylib.bossbar.BossBarOverlay;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;
import java.util.Arrays;

/**
 * 基岩 JSON UI（{@code ui/hud_screen.json}）隐藏 BossBar 数据通道定长字节偏移编解码器。
 * <p>
 * 帧结构（全部头部字节均为纯 ASCII，保证基岩 JSON UI 的 {@code '%.Ns' * str} UTF-8 字节切片永不截断中文多字节字符）：
 * <pre>
 *   PTHUD:&lt;channel&gt;:&lt;fixedFlags&gt;&lt;end0:3d&gt;...&lt;endN-2:3d&gt;&lt;field0&gt;&lt;field1&gt;...&lt;fieldN-1&gt;
 * </pre>
 * 其中 {@code end_i} 为 {@code field_i} 结束位置的累计 UTF-8 字节偏移（相对于帧起点，不含基岩端附加的 {@code ^} 哨兵）。
 * 配合 {@link #CHANNEL_COLOR}（{@code BLUE}）与 {@link #CHANNEL_OVERLAY}（{@code PROGRESS}）发送，
 * 不会触发 CraftEngine BossBar 布局改写，也不会与 CustomNameplates 透明黄条冲突。
 */
public final class BedrockHudCodec {

    /** 全部隐藏 HUD 数据通道的统一前缀（6 字节纯 ASCII）。 */
    public static final String PREFIX = "PTHUD:";

    /** 季节历法 HUD 通道标识（{@code PTHUD:C:}）。 */
    public static final char CHANNEL_SEASON = 'C';
    /** 法力值 HUD 通道标识（{@code PTHUD:M:}）。 */
    public static final char CHANNEL_MANA = 'M';
    /** 武器技能栏 HUD 通道标识（{@code PTHUD:S:}）。 */
    public static final char CHANNEL_SKILL = 'S';
    /** 工作台准星卡片 HUD 通道标识（{@code PTHUD:W:}）。 */
    public static final char CHANNEL_STATION = 'W';

    /** 避免触发 CustomNameplates {@code YELLOW} 透明 BossBar 样式覆盖。 */
    public static final BossBarColor CHANNEL_COLOR = BossBarColor.BLUE;
    public static final BossBarOverlay CHANNEL_OVERLAY = BossBarOverlay.PROGRESS;

    /** 季节状态编码（与基岩资源包底图及配色一一对应）。 */
    public static final int SEASON_DEFAULT = 0;
    public static final int SEASON_SPRING = 1;
    public static final int SEASON_SUMMER = 2;
    public static final int SEASON_AUTUMN = 3;
    public static final int SEASON_WINTER = 4;

    /** 法力状态编码（与基岩资源包晶滴与能量条三态互斥对应）。 */
    public static final int MANA_STATE_NORMAL = 0;
    public static final int MANA_STATE_LOW = 1;
    public static final int MANA_STATE_HOT = 2;

    private static final int MAX_OFFSET = 999;

    private BedrockHudCodec() {
    }

    /**
     * 清洗字段内容：移除可能被 MiniMessage、传统色码或基岩哨兵减法误解析的字符（{@code < > & § ^ \r \n}）。
     */
    @NotNull
    public static String sanitize(@Nullable String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c == '<' || c == '>' || c == '&' || c == '\u00A7' || c == '^' || c == '\r' || c == '\n') {
                continue;
            }
            sb.append(c);
        }
        return sb.toString();
    }

    /**
     * 编码通用基岩 HUD 帧。
     *
     * @param channel    单字符 ASCII 通道标识（如 {@link #CHANNEL_SEASON}）
     * @param fixedFlags 定长纯 ASCII 标志串（不含偏移表）
     * @param fields     至少 1 个可变长度 UTF-8 文本字段
     */
    @NotNull
    public static String encodeFrame(char channel, @NotNull String fixedFlags, @NotNull String... fields) {
        if (channel < 0x21 || channel > 0x7E || channel == '^' || channel == ':' || channel == '<' || channel == '>' || channel == '&') {
            throw new IllegalArgumentException("Invalid channel character: " + channel);
        }
        if (fields == null || fields.length == 0) {
            throw new IllegalArgumentException("fields must not be empty");
        }
        String safeFlags = sanitizeAscii(fixedFlags);
        String[] cleanFields = new String[fields.length];
        for (int i = 0; i < fields.length; i++) {
            cleanFields[i] = sanitize(fields[i]);
        }

        int offsetCount = fields.length - 1;
        int headerBytes = PREFIX.length() + 2 + safeFlags.length() + offsetCount * 3;
        int[] ends = new int[offsetCount];
        int cursor = headerBytes;
        for (int i = 0; i < offsetCount; i++) {
            cursor += utf8Length(cleanFields[i]);
            if (cursor > MAX_OFFSET) {
                throw new IllegalArgumentException("Encoded HUD frame offset exceeds " + MAX_OFFSET + ": " + cursor);
            }
            ends[i] = cursor;
        }

        StringBuilder out = new StringBuilder(cursor + 32);
        out.append(PREFIX).append(channel).append(':').append(safeFlags);
        for (int i = 0; i < offsetCount; i++) {
            appendThreeDigits(out, ends[i]);
        }
        for (int i = 0; i < cleanFields.length; i++) {
            out.append(cleanFields[i]);
        }
        return out.toString();
    }

    /**
     * 编码季节历法 HUD 帧（{@code PTHUD:C:<season:1><end1:3><end2:3><eraYear><seasonFull><dayText>}）。
     */
    @NotNull
    public static String encodeSeason(
            int seasonCode,
            @Nullable String eraYear,
            @Nullable String seasonFull,
            @Nullable String dayText
    ) {
        int clamped = Math.max(SEASON_DEFAULT, Math.min(SEASON_WINTER, seasonCode));
        return encodeFrame(CHANNEL_SEASON, String.valueOf(clamped), eraYear, seasonFull, dayText);
    }

    /**
     * 根据季节标识（{@code spring/summer/autumn/winter} 或 {@code 春/夏/秋/冬}）映射为协议季节编码。
     */
    public static int seasonCodeOf(@Nullable String seasonKey) {
        if (seasonKey == null || seasonKey.isEmpty()) {
            return SEASON_DEFAULT;
        }
        String trimmed = seasonKey.trim().toLowerCase();
        if ("spring".equals(trimmed) || "春".equals(trimmed) || "春季".equals(trimmed)) {
            return SEASON_SPRING;
        }
        if ("summer".equals(trimmed) || "夏".equals(trimmed) || "夏季".equals(trimmed)) {
            return SEASON_SUMMER;
        }
        if ("autumn".equals(trimmed) || "fall".equals(trimmed) || "秋".equals(trimmed) || "秋季".equals(trimmed)) {
            return SEASON_AUTUMN;
        }
        if ("winter".equals(trimmed) || "冬".equals(trimmed) || "冬季".equals(trimmed)) {
            return SEASON_WINTER;
        }
        return SEASON_DEFAULT;
    }

    /**
     * 编码法术值 HUD 帧（{@code PTHUD:M:<state:1><nonZero:1><end1:3><manaText><regenText>}）。
     * 能量条比例由 BossBar 原生 {@code progress}（{@code 0.0f..1.0f}）传递。
     */
    @NotNull
    public static String encodeMana(
            int stateCode,
            boolean nonZero,
            @Nullable String manaText,
            @Nullable String regenText
    ) {
        int clamped = Math.max(MANA_STATE_NORMAL, Math.min(MANA_STATE_HOT, stateCode));
        String flags = String.valueOf(clamped) + (nonZero ? '1' : '0');
        return encodeFrame(CHANNEL_MANA, flags, manaText, regenText);
    }

    /**
     * 使用与基岩 JSON UI 完全等价的 UTF-8 字节切片语义解码帧（供单元测试校验双端协议严格一致）。
     */
    @Nullable
    public static DecodedFrame decodeFrame(@Nullable String rawBossName, int flagLength, int fieldCount) {
        if (rawBossName == null || flagLength < 0 || fieldCount <= 0) {
            return null;
        }
        String normalized = rawBossName.replace("\u00A7r", "").replace("\u00A7f", "");
        if (!normalized.startsWith(PREFIX) || normalized.length() < PREFIX.length() + 2 + flagLength + (fieldCount - 1) * 3) {
            return null;
        }
        char channel = normalized.charAt(PREFIX.length());
        if (normalized.charAt(PREFIX.length() + 1) != ':') {
            return null;
        }
        byte[] utf8 = normalized.getBytes(StandardCharsets.UTF_8);
        int headerStart = PREFIX.length() + 2;
        int offsetCount = fieldCount - 1;
        int headerEnd = headerStart + flagLength + offsetCount * 3;
        if (utf8.length < headerEnd) {
            return null;
        }
        String flags = new String(utf8, headerStart, flagLength, StandardCharsets.UTF_8);
        int[] ends = new int[offsetCount];
        int cursor = headerEnd;
        for (int i = 0; i < offsetCount; i++) {
            String digits = new String(utf8, headerStart + flagLength + i * 3, 3, StandardCharsets.UTF_8);
            int end;
            try {
                end = Integer.parseInt(digits);
            } catch (NumberFormatException ex) {
                return null;
            }
            if (end < cursor || end > utf8.length) {
                return null;
            }
            ends[i] = end;
            cursor = end;
        }
        String[] fields = new String[fieldCount];
        int start = headerEnd;
        for (int i = 0; i < offsetCount; i++) {
            fields[i] = new String(utf8, start, ends[i] - start, StandardCharsets.UTF_8);
            start = ends[i];
        }
        fields[fieldCount - 1] = new String(utf8, start, utf8.length - start, StandardCharsets.UTF_8);
        return new DecodedFrame(channel, flags, fields);
    }

    public static int utf8Length(@NotNull String text) {
        return text.getBytes(StandardCharsets.UTF_8).length;
    }

    private static String sanitizeAscii(String raw) {
        if (raw == null || raw.isEmpty()) {
            return "";
        }
        StringBuilder sb = new StringBuilder(raw.length());
        for (int i = 0; i < raw.length(); i++) {
            char c = raw.charAt(i);
            if (c < 0x20 || c > 0x7E || c == '<' || c == '>' || c == '&' || c == '^') {
                throw new IllegalArgumentException("Fixed flags must be safe printable ASCII: " + raw);
            }
            sb.append(c);
        }
        return sb.toString();
    }

    private static void appendThreeDigits(StringBuilder out, int value) {
        out.append((char) ('0' + (value / 100) % 10));
        out.append((char) ('0' + (value / 10) % 10));
        out.append((char) ('0' + value % 10));
    }

    public static final class DecodedFrame {
        private final char channel;
        private final String flags;
        private final String[] fields;

        public DecodedFrame(char channel, @NotNull String flags, @NotNull String[] fields) {
            this.channel = channel;
            this.flags = flags;
            this.fields = Arrays.copyOf(fields, fields.length);
        }

        public char channel() {
            return channel;
        }

        @NotNull
        public String flags() {
            return flags;
        }

        @NotNull
        public String field(int index) {
            return fields[index];
        }

        public int fieldCount() {
            return fields.length;
        }
    }
}
