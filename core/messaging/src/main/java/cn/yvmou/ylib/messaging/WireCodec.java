package cn.yvmou.ylib.messaging;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.nio.charset.StandardCharsets;

/**
 * 跨服消息轻量线缆编解码器（零外部依赖，完整保留任意 UTF-8 / JSON / 换行负载）。
 * <p>
 * 线缆格式：{@code YLIB1|<serverCharLen>:<sourceServer>|<timestamp>|<payload>}
 * </p>
 */
final class WireCodec {

    private static final String MAGIC = "YLIB1|";

    private WireCodec() {
    }

    @NotNull
    static String encode(@NotNull String sourceServer, long timestamp, @NotNull String payload) {
        StringBuilder sb = new StringBuilder(MAGIC.length() + sourceServer.length() + payload.length() + 24);
        sb.append(MAGIC)
                .append(sourceServer.length())
                .append(':')
                .append(sourceServer)
                .append('|')
                .append(timestamp)
                .append('|')
                .append(payload);
        return sb.toString();
    }

    @NotNull
    static byte[] encodeBytes(@NotNull String sourceServer, long timestamp, @NotNull String payload) {
        return encode(sourceServer, timestamp, payload).getBytes(StandardCharsets.UTF_8);
    }

    @Nullable
    static Decoded decode(@Nullable String raw) {
        if (raw == null || !raw.startsWith(MAGIC)) {
            return null;
        }
        int colon = raw.indexOf(':', MAGIC.length());
        if (colon <= MAGIC.length()) {
            return null;
        }
        int serverLen;
        try {
            serverLen = Integer.parseInt(raw.substring(MAGIC.length(), colon));
        } catch (NumberFormatException ex) {
            return null;
        }
        int serverStart = colon + 1;
        int bar1 = serverStart + serverLen;
        if (serverLen < 0 || bar1 >= raw.length() || raw.charAt(bar1) != '|') {
            return null;
        }
        String sourceServer = raw.substring(serverStart, bar1);
        int bar2 = raw.indexOf('|', bar1 + 1);
        if (bar2 < 0) {
            return null;
        }
        long timestamp;
        try {
            timestamp = Long.parseLong(raw.substring(bar1 + 1, bar2));
        } catch (NumberFormatException ex) {
            return null;
        }
        String payload = raw.substring(bar2 + 1);
        return new Decoded(sourceServer, timestamp, payload);
    }

    @Nullable
    static Decoded decodeBytes(@Nullable byte[] bytes) {
        if (bytes == null || bytes.length == 0) {
            return null;
        }
        return decode(new String(bytes, StandardCharsets.UTF_8));
    }

    static final class Decoded {
        final String sourceServer;
        final long timestamp;
        final String payload;

        Decoded(String sourceServer, long timestamp, String payload) {
            this.sourceServer = sourceServer;
            this.timestamp = timestamp;
            this.payload = payload;
        }
    }
}
