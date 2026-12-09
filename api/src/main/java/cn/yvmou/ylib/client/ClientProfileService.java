package cn.yvmou.ylib.client;

import cn.yvmou.ylib.bedrock.BedrockClients;
import org.bukkit.entity.Player;
import org.jetbrains.annotations.NotNull;
import org.jetbrains.annotations.Nullable;

import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * 全服共享的客户端画像与双端统一账号（Unified UUID）服务。
 * <p>
 * 由共享运行时 {@code YLib.jar} 统一持有，供认证/代理桥接插件在玩家登录时写入权威 {@link ClientProfile}
 * 与 {@code (platform, platformUid) <-> unifiedUuid} 映射，并由 {@code YLibPlugin} 监听
 * {@code PlayerQuitEvent} 统一回收离线会话缓存。
 * </p>
 */
public final class ClientProfileService {

    private static final ClientProfileService INSTANCE = new ClientProfileService();

    @NotNull
    public static ClientProfileService get() {
        return INSTANCE;
    }

    private final ConcurrentHashMap<UUID, ClientProfile> authoritativeProfiles =
            new ConcurrentHashMap<UUID, ClientProfile>();
    private final ConcurrentHashMap<UUID, UnifiedBinding> sessionBindings =
            new ConcurrentHashMap<UUID, UnifiedBinding>();
    private final ConcurrentHashMap<String, UUID> platformUidToUnified =
            new ConcurrentHashMap<String, UUID>();

    private volatile Method protocolVersionMethod;
    private volatile boolean protocolVersionChecked;

    private ClientProfileService() {
    }

    // ---------- 权威画像读写（代理透传 / 认证插件注入） ----------

    /**
     * 写入或更新玩家的权威客户端画像（例如由代理插件通过 PluginMessage / Redis 透传）。
     */
    public void putProfile(@NotNull ClientProfile profile) {
        Objects.requireNonNull(profile, "profile");
        authoritativeProfiles.put(profile.playerUuid(), profile);
        if (profile.unifiedUuid() != null) {
            bindUnifiedAccount(
                    profile.playerUuid(),
                    profile.unifiedUuid(),
                    profile.platform(),
                    profile.platformUid()
            );
        }
    }

    /** 移除指定玩家的权威客户端画像。 */
    public void removeProfile(@Nullable UUID playerUuid) {
        if (playerUuid != null) {
            authoritativeProfiles.remove(playerUuid);
        }
    }

    /** 仅查询已注入的权威画像；未注入返回 {@code null}。 */
    @Nullable
    public ClientProfile getAuthoritativeProfile(@Nullable UUID playerUuid) {
        return playerUuid == null ? null : authoritativeProfiles.get(playerUuid);
    }

    // ---------- Unified UUID 双端账号映射 ----------

    /**
     * 登记当前会话 UUID 到双端统一 {@code unifiedUuid} 的映射关系（支持反向按平台 UID 查询）。
     */
    public void bindUnifiedAccount(
            @NotNull UUID sessionUuid,
            @NotNull UUID unifiedUuid,
            @NotNull ClientPlatform platform,
            @Nullable String platformUid
    ) {
        Objects.requireNonNull(sessionUuid, "sessionUuid");
        Objects.requireNonNull(unifiedUuid, "unifiedUuid");
        Objects.requireNonNull(platform, "platform");
        String normPlatformUid = (platformUid == null || platformUid.trim().isEmpty()) ? null : platformUid.trim();
        UnifiedBinding binding = new UnifiedBinding(sessionUuid, unifiedUuid, platform, normPlatformUid);
        UnifiedBinding previous = sessionBindings.put(sessionUuid, binding);
        if (previous != null && previous.platformUid != null) {
            platformUidToUnified.remove(platformKey(previous.platform, previous.platformUid), previous.unifiedUuid);
        }
        if (normPlatformUid != null) {
            platformUidToUnified.put(platformKey(platform, normPlatformUid), unifiedUuid);
        }
    }

    /** 解除指定会话的 Unified UUID 映射。 */
    public void unbindSession(@Nullable UUID sessionUuid) {
        if (sessionUuid == null) {
            return;
        }
        UnifiedBinding removed = sessionBindings.remove(sessionUuid);
        if (removed != null && removed.platformUid != null) {
            platformUidToUnified.remove(platformKey(removed.platform, removed.platformUid), removed.unifiedUuid);
        }
    }

    /**
     * 解析玩家的双端统一账号 UUID；若尚未绑定跨端映射则回落为会话 {@code sessionUuid}。
     */
    @NotNull
    public UUID getUnifiedUuid(@NotNull UUID sessionUuid) {
        Objects.requireNonNull(sessionUuid, "sessionUuid");
        UnifiedBinding binding = sessionBindings.get(sessionUuid);
        if (binding != null) {
            return binding.unifiedUuid;
        }
        ClientProfile profile = authoritativeProfiles.get(sessionUuid);
        if (profile != null && profile.unifiedUuid() != null) {
            return profile.unifiedUuid();
        }
        return sessionUuid;
    }

    /** 根据平台类型与网易平台 UID 反查在线/已登记的 {@code unifiedUuid}。 */
    @Nullable
    public UUID findUnifiedUuidByPlatformUid(@NotNull ClientPlatform platform, @NotNull String platformUid) {
        Objects.requireNonNull(platform, "platform");
        if (platformUid == null || platformUid.trim().isEmpty()) {
            return null;
        }
        return platformUidToUnified.get(platformKey(platform, platformUid.trim()));
    }

    public int getAuthoritativeProfileCount() {
        return authoritativeProfiles.size();
    }

    public int getUnifiedMappingCount() {
        return sessionBindings.size();
    }

    // ---------- 统一解析入口 ----------

    /**
     * 解析在线玩家的完整客户端画像：
     * 权威透传画像 &gt; {@link BedrockClients} 共享判定器 &gt; Floodgate / Geyser / ClientBrand &gt; 默认 PC Java。
     */
    @NotNull
    public ClientProfile resolve(@NotNull Player player) {
        Objects.requireNonNull(player, "player");
        UUID uuid = player.getUniqueId();
        UUID boundUnified = uuid == null ? null : resolveUnifiedOrNull(uuid);

        ClientProfile auth = uuid == null ? null : authoritativeProfiles.get(uuid);
        if (auth != null) {
            int proto = auth.protocolVersion() >= 0 ? auth.protocolVersion() : readProtocolVersion(player);
            UUID effectiveUnified = auth.unifiedUuid() != null ? auth.unifiedUuid() : boundUnified;
            if (proto == auth.protocolVersion() && Objects.equals(effectiveUnified, auth.unifiedUuid())) {
                return auth;
            }
            return ClientProfile.builder(auth.playerUuid(), auth.platform())
                    .protocolVersion(proto)
                    .clientBrand(auth.clientBrand())
                    .platformUid(auth.platformUid())
                    .unifiedUuid(effectiveUnified)
                    .source(auth.source())
                    .build();
        }

        String brand = BedrockClients.readClientBrand(player);
        int protocol = readProtocolVersion(player);
        String bedrockSource = BedrockClients.detectBedrockSource(player);
        if (bedrockSource != null) {
            return ClientProfile.builder(uuid != null ? uuid : new UUID(0L, 0L), ClientPlatform.PE_BEDROCK)
                    .protocolVersion(protocol)
                    .clientBrand(brand)
                    .unifiedUuid(boundUnified)
                    .source(bedrockSource)
                    .build();
        }
        return ClientProfile.builder(uuid != null ? uuid : new UUID(0L, 0L), ClientPlatform.PC_JAVA)
                .protocolVersion(protocol)
                .clientBrand(brand)
                .unifiedUuid(boundUnified)
                .source("default")
                .build();
    }

    /** 仅凭 UUID 解析客户端画像（适用于离线/异步上下文）。 */
    @NotNull
    public ClientProfile resolve(@NotNull UUID uuid) {
        Objects.requireNonNull(uuid, "uuid");
        ClientProfile auth = authoritativeProfiles.get(uuid);
        if (auth != null) {
            return auth;
        }
        UUID boundUnified = resolveUnifiedOrNull(uuid);
        String bedrockSource = BedrockClients.detectBedrockSourceByUuid(uuid);
        if (bedrockSource != null) {
            return ClientProfile.builder(uuid, ClientPlatform.PE_BEDROCK)
                    .unifiedUuid(boundUnified)
                    .source(bedrockSource)
                    .build();
        }
        return ClientProfile.builder(uuid, ClientPlatform.UNKNOWN)
                .unifiedUuid(boundUnified)
                .source("unknown")
                .build();
    }

    /** 由 {@code YLibPlugin} 公共 {@code PlayerQuitEvent} 监听器调用，集中回收离线玩家会话画像与绑定。 */
    public void onPlayerQuit(@Nullable UUID playerUuid) {
        if (playerUuid == null) {
            return;
        }
        authoritativeProfiles.remove(playerUuid);
        unbindSession(playerUuid);
    }

    /** 清空所有缓存状态与自定义判定器（停服或单元测试收尾用）。 */
    public void clear() {
        authoritativeProfiles.clear();
        sessionBindings.clear();
        platformUidToUnified.clear();
        BedrockClients.clearDetectors();
    }

    /**
     * 生成当前双端在线人数与判定器诊断快照（供 {@code /ylib status} 展示）。
     */
    @NotNull
    public ClientStats snapshot(@Nullable Collection<? extends Player> onlinePlayers) {
        int javaCount = 0;
        int bedrockCount = 0;
        if (onlinePlayers != null) {
            for (Player player : onlinePlayers) {
                if (player == null) {
                    continue;
                }
                if (BedrockClients.isBedrock(player)) {
                    bedrockCount++;
                } else {
                    javaCount++;
                }
            }
        }
        return new ClientStats(
                javaCount,
                bedrockCount,
                authoritativeProfiles.size(),
                sessionBindings.size(),
                BedrockClients.getRegisteredDetectorIds()
        );
    }

    @Nullable
    private UUID resolveUnifiedOrNull(@NotNull UUID sessionUuid) {
        UnifiedBinding binding = sessionBindings.get(sessionUuid);
        return binding == null ? null : binding.unifiedUuid;
    }

    private int readProtocolVersion(@NotNull Player player) {
        if (!protocolVersionChecked) {
            try {
                protocolVersionMethod = Player.class.getMethod("getProtocolVersion");
            } catch (Throwable ignored) {
                protocolVersionMethod = null;
            }
            protocolVersionChecked = true;
        }
        Method method = protocolVersionMethod;
        if (method == null) {
            return ClientProfile.PROTOCOL_UNKNOWN;
        }
        try {
            Object val = method.invoke(player);
            if (val instanceof Integer) {
                int v = ((Integer) val).intValue();
                return v > 0 ? v : ClientProfile.PROTOCOL_UNKNOWN;
            }
        } catch (Throwable ignored) {
        }
        return ClientProfile.PROTOCOL_UNKNOWN;
    }

    private static String platformKey(@NotNull ClientPlatform platform, @NotNull String uid) {
        return platform.name() + ":" + uid;
    }

    private static final class UnifiedBinding {
        final UUID sessionUuid;
        final UUID unifiedUuid;
        final ClientPlatform platform;
        @Nullable
        final String platformUid;

        UnifiedBinding(UUID sessionUuid, UUID unifiedUuid, ClientPlatform platform, @Nullable String platformUid) {
            this.sessionUuid = sessionUuid;
            this.unifiedUuid = unifiedUuid;
            this.platform = platform;
            this.platformUid = platformUid;
        }
    }

    public static final class ClientStats {
        private final int onlineJavaCount;
        private final int onlineBedrockCount;
        private final int authoritativeProfileCount;
        private final int unifiedMappingCount;
        private final List<String> registeredDetectors;

        public ClientStats(
                int onlineJavaCount,
                int onlineBedrockCount,
                int authoritativeProfileCount,
                int unifiedMappingCount,
                @NotNull List<String> registeredDetectors
        ) {
            this.onlineJavaCount = onlineJavaCount;
            this.onlineBedrockCount = onlineBedrockCount;
            this.authoritativeProfileCount = authoritativeProfileCount;
            this.unifiedMappingCount = unifiedMappingCount;
            this.registeredDetectors = Collections.unmodifiableList(new ArrayList<String>(registeredDetectors));
        }

        public int onlineTotalCount() {
            return onlineJavaCount + onlineBedrockCount;
        }

        public int onlineJavaCount() {
            return onlineJavaCount;
        }

        public int onlineBedrockCount() {
            return onlineBedrockCount;
        }

        public int authoritativeProfileCount() {
            return authoritativeProfileCount;
        }

        public int unifiedMappingCount() {
            return unifiedMappingCount;
        }

        @NotNull
        public List<String> registeredDetectors() {
            return registeredDetectors;
        }
    }
}
