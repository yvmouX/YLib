package cn.yvmou.ylib.client;

import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.util.Objects;
import java.util.UUID;

/**
 * 玩家客户端运行画像（不可变），统一描述端类型、协议号、品牌、平台 UID 与双端统一账号 {@code unifiedUuid}。
 */
public final class ClientProfile {

    /** 协议号未知占位值。 */
    public static final int PROTOCOL_UNKNOWN = -1;

    /** Minecraft 1.21.6 协议号（原生 Dialog 弹窗最低协议要求）。 */
    public static final int PROTOCOL_MC_1_21_6 = 771;

    private final UUID playerUuid;
    private final ClientPlatform platform;
    private final int protocolVersion;
    @Nullable
    private final String clientBrand;
    @Nullable
    private final String platformUid;
    @Nullable
    private final UUID unifiedUuid;
    private final String source;

    private ClientProfile(Builder builder) {
        this.playerUuid = Objects.requireNonNull(builder.playerUuid, "playerUuid");
        this.platform = Objects.requireNonNull(builder.platform, "platform");
        this.protocolVersion = builder.protocolVersion;
        this.clientBrand = builder.clientBrand;
        this.platformUid = builder.platformUid;
        this.unifiedUuid = builder.unifiedUuid;
        this.source = builder.source == null ? "default" : builder.source;
    }

    @NotNull
    public static Builder builder(@NotNull UUID playerUuid, @NotNull ClientPlatform platform) {
        return new Builder(playerUuid, platform);
    }

    @NotNull
    public static ClientProfile java(@NotNull UUID playerUuid) {
        return builder(playerUuid, ClientPlatform.PC_JAVA).build();
    }

    @NotNull
    public static ClientProfile bedrock(@NotNull UUID playerUuid) {
        return builder(playerUuid, ClientPlatform.PE_BEDROCK).build();
    }

    @NotNull
    public static ClientProfile unknown(@NotNull UUID playerUuid) {
        return builder(playerUuid, ClientPlatform.UNKNOWN).build();
    }

    @NotNull
    public UUID playerUuid() {
        return playerUuid;
    }

    @NotNull
    public ClientPlatform platform() {
        return platform;
    }

    public int protocolVersion() {
        return protocolVersion;
    }

    @Nullable
    public String clientBrand() {
        return clientBrand;
    }

    @Nullable
    public String platformUid() {
        return platformUid;
    }

    @Nullable
    public UUID unifiedUuid() {
        return unifiedUuid;
    }

    /** 返回双端统一账号 UUID；尚未绑定跨端映射时回落为玩家会话 {@link #playerUuid()}。 */
    @NotNull
    public UUID effectiveUnifiedUuid() {
        return unifiedUuid != null ? unifiedUuid : playerUuid;
    }

    @NotNull
    public String source() {
        return source;
    }

    public boolean isBedrock() {
        return platform == ClientPlatform.PE_BEDROCK;
    }

    public boolean isJava() {
        return platform == ClientPlatform.PC_JAVA;
    }

    /**
     * 判断客户端是否原生支持 MC 1.21.6+ Dialog 弹窗（非基岩端且协议号未知或 {@code >= 771}）。
     */
    public boolean supportsNativeDialog() {
        if (platform != ClientPlatform.PC_JAVA) {
            return false;
        }
        return protocolVersion < 0 || protocolVersion >= PROTOCOL_MC_1_21_6;
    }

    @Override
    public String toString() {
        return "ClientProfile{uuid=" + playerUuid
                + ", platform=" + platform
                + ", protocol=" + protocolVersion
                + ", unified=" + effectiveUnifiedUuid()
                + ", source=" + source + "}";
    }

    public static final class Builder {
        private final UUID playerUuid;
        private final ClientPlatform platform;
        private int protocolVersion = PROTOCOL_UNKNOWN;
        private String clientBrand;
        private String platformUid;
        private UUID unifiedUuid;
        private String source = "authoritative";

        public Builder(@NotNull UUID playerUuid, @NotNull ClientPlatform platform) {
            this.playerUuid = Objects.requireNonNull(playerUuid, "playerUuid");
            this.platform = Objects.requireNonNull(platform, "platform");
        }

        @NotNull
        public Builder protocolVersion(int protocolVersion) {
            this.protocolVersion = protocolVersion;
            return this;
        }

        @NotNull
        public Builder clientBrand(@Nullable String clientBrand) {
            this.clientBrand = clientBrand;
            return this;
        }

        @NotNull
        public Builder platformUid(@Nullable String platformUid) {
            this.platformUid = platformUid;
            return this;
        }

        @NotNull
        public Builder unifiedUuid(@Nullable UUID unifiedUuid) {
            this.unifiedUuid = unifiedUuid;
            return this;
        }

        @NotNull
        public Builder source(@Nullable String source) {
            this.source = (source == null || source.trim().isEmpty()) ? "authoritative" : source.trim();
            return this;
        }

        @NotNull
        public ClientProfile build() {
            return new ClientProfile(this);
        }
    }
}
