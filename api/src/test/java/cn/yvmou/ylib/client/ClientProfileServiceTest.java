package cn.yvmou.ylib.client;

import cn.yvmou.ylib.bedrock.BedrockClients;
import org.bukkit.entity.Player;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class ClientProfileServiceTest {

    @AfterEach
    void cleanup() {
        ClientProfileService.get().clear();
    }

    @Test
    void sharedNamedAndDefaultDetectorsAreVisibleAcrossPlugins() {
        Player pePlayer = mockPlayer("PE_Player");
        Player javaPlayer = mockPlayer("Java_Player");

        assertFalse(BedrockClients.isBedrock(pePlayer));
        assertFalse(BedrockClients.isBedrock(javaPlayer));

        BedrockClients.registerDetector("netease-proxy", p -> p.getName().startsWith("PE_"));
        assertTrue(BedrockClients.isBedrock(pePlayer));
        assertFalse(BedrockClients.isBedrock(javaPlayer));
        assertEquals(Arrays.asList("netease-proxy"), BedrockClients.getRegisteredDetectorIds());

        ClientProfile resolvedPe = ClientProfileService.get().resolve(pePlayer);
        assertEquals(ClientPlatform.PE_BEDROCK, resolvedPe.platform());
        assertEquals("detector:netease-proxy", resolvedPe.source());
        assertFalse(resolvedPe.supportsNativeDialog());

        // 默认覆写判定器与命名判定器共存，注销命名判定器后仍可独立工作
        BedrockClients.registerDetector(p -> "Java_Player".equals(p.getName()));
        assertEquals(Arrays.asList("default", "netease-proxy"), BedrockClients.getRegisteredDetectorIds());
        assertTrue(BedrockClients.isBedrock(javaPlayer));

        assertTrue(BedrockClients.unregisterDetector("netease-proxy"));
        assertFalse(BedrockClients.isBedrock(pePlayer));
        assertTrue(BedrockClients.isBedrock(javaPlayer));

        assertTrue(BedrockClients.unregisterDetector(BedrockClients.DEFAULT_DETECTOR_ID));
        assertTrue(BedrockClients.getRegisteredDetectorIds().isEmpty());
        assertFalse(BedrockClients.isBedrock(javaPlayer));
    }

    @Test
    void authoritativeProfileOverridesDetectorsAndEvaluatesDialogSupport() {
        ClientProfileService service = ClientProfileService.get();
        Player player = mockPlayer("DualPlayer");
        UUID uuid = player.getUniqueId();

        // 即使命名判定器返回 true，权威画像标注为 PC_JAVA 时仍以权威画像为准
        BedrockClients.registerDetector("always-bedrock", p -> true);
        assertTrue(BedrockClients.isBedrock(player));

        service.putProfile(ClientProfile.builder(uuid, ClientPlatform.PC_JAVA)
                .protocolVersion(ClientProfile.PROTOCOL_MC_1_21_6)
                .clientBrand("vanilla")
                .source("proxy-handshake")
                .build());

        assertFalse(BedrockClients.isBedrock(player));
        assertFalse(BedrockClients.isBedrock(uuid));
        ClientProfile resolved = service.resolve(player);
        assertTrue(resolved.isJava());
        assertTrue(resolved.supportsNativeDialog());
        assertEquals("proxy-handshake", resolved.source());

        // 低协议号 Java 客户端不支持原生 Dialog
        service.putProfile(ClientProfile.builder(uuid, ClientPlatform.PC_JAVA)
                .protocolVersion(ClientProfile.PROTOCOL_MC_1_21_6 - 1)
                .build());
        assertFalse(service.resolve(player).supportsNativeDialog());

        // 权威画像标注为基岩端时不支持原生 Dialog
        service.putProfile(ClientProfile.bedrock(uuid));
        assertTrue(BedrockClients.isBedrock(player));
        assertTrue(BedrockClients.isBedrock(uuid));
        assertFalse(service.resolve(player).supportsNativeDialog());
    }

    @Test
    void unifiedAccountMappingReverseLookupAndQuitCleanup() {
        ClientProfileService service = ClientProfileService.get();
        Player peSession = mockPlayer("PE_Alice");
        UUID sessionUuid = peSession.getUniqueId();
        UUID unifiedUuid = UUID.randomUUID();

        // 未绑定时默认回落为自身会话 UUID
        assertEquals(sessionUuid, service.getUnifiedUuid(sessionUuid));

        // 通过权威画像写入统一账号与网易平台 UID
        service.putProfile(ClientProfile.builder(sessionUuid, ClientPlatform.PE_BEDROCK)
                .platformUid("netease-pe-10086")
                .unifiedUuid(unifiedUuid)
                .source("netease-auth")
                .build());

        assertEquals(unifiedUuid, service.getUnifiedUuid(sessionUuid));
        assertEquals(unifiedUuid, service.findUnifiedUuidByPlatformUid(ClientPlatform.PE_BEDROCK, "netease-pe-10086"));
        assertEquals(unifiedUuid, service.resolve(peSession).effectiveUnifiedUuid());
        assertEquals(1, service.getAuthoritativeProfileCount());
        assertEquals(1, service.getUnifiedMappingCount());

        // 重新绑定更换 platformUid 时，旧反向索引应被清理
        service.bindUnifiedAccount(sessionUuid, unifiedUuid, ClientPlatform.PE_BEDROCK, "netease-pe-99999");
        assertNull(service.findUnifiedUuidByPlatformUid(ClientPlatform.PE_BEDROCK, "netease-pe-10086"));
        assertEquals(unifiedUuid, service.findUnifiedUuidByPlatformUid(ClientPlatform.PE_BEDROCK, "netease-pe-99999"));

        // 退出登录时由统一钩子回收画像与映射
        service.onPlayerQuit(sessionUuid);
        assertNull(service.getAuthoritativeProfile(sessionUuid));
        assertEquals(sessionUuid, service.getUnifiedUuid(sessionUuid));
        assertNull(service.findUnifiedUuidByPlatformUid(ClientPlatform.PE_BEDROCK, "netease-pe-99999"));
        assertEquals(0, service.getAuthoritativeProfileCount());
        assertEquals(0, service.getUnifiedMappingCount());
    }

    @Test
    void snapshotCountsOnlineJavaAndBedrockPlayers() {
        ClientProfileService service = ClientProfileService.get();
        Player java1 = mockPlayer("Steve");
        Player java2 = mockPlayer("Alex");
        Player pe1 = mockPlayer("PE_Bob");

        BedrockClients.registerDetector("netease-proxy", p -> p.getName().startsWith("PE_"));
        UUID unified = UUID.randomUUID();
        service.putProfile(ClientProfile.builder(pe1.getUniqueId(), ClientPlatform.PE_BEDROCK)
                .platformUid("uid-1")
                .unifiedUuid(unified)
                .build());

        ClientProfileService.ClientStats stats = service.snapshot(Arrays.asList(java1, java2, pe1));
        assertEquals(3, stats.onlineTotalCount());
        assertEquals(2, stats.onlineJavaCount());
        assertEquals(1, stats.onlineBedrockCount());
        assertEquals(1, stats.authoritativeProfileCount());
        assertEquals(1, stats.unifiedMappingCount());
        assertEquals(Arrays.asList("netease-proxy"), stats.registeredDetectors());
    }

    private static Player mockPlayer(String name) {
        Player p = mock(Player.class);
        when(p.getName()).thenReturn(name);
        when(p.getUniqueId()).thenReturn(UUID.randomUUID());
        when(p.isOnline()).thenReturn(true);
        return p;
    }
}
