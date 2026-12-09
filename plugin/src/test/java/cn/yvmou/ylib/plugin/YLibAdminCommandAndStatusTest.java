package cn.yvmou.ylib.plugin;

import cn.yvmou.ylib.ServerType;
import cn.yvmou.ylib.YLib;
import cn.yvmou.ylib.YLibVersion;
import cn.yvmou.ylib.bedrock.BedrockClients;
import cn.yvmou.ylib.client.ClientPlatform;
import cn.yvmou.ylib.client.ClientProfile;
import cn.yvmou.ylib.client.ClientProfileService;
import cn.yvmou.ylib.database.Database;
import cn.yvmou.ylib.database.DatabaseConfig;
import cn.yvmou.ylib.database.DatabasePoolSnapshot;
import cn.yvmou.ylib.database.DatabaseType;
import cn.yvmou.ylib.messaging.RedisBusSnapshot;
import cn.yvmou.ylib.runtime.SharedEventBridge;
import cn.yvmou.ylib.scheduler.TestScheduler;
import org.bukkit.command.Command;
import org.bukkit.command.CommandSender;
import org.bukkit.entity.Player;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginDescriptionFile;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.File;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Collections;
import java.util.List;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class YLibAdminCommandAndStatusTest {

    @AfterEach
    void cleanup() {
        YLib.shutdownAll();
        SharedEventBridge.detachSharedPlugin();
        ClientProfileService.get().clear();
    }

    @Test
    void commandEnforcesAdminPermissionAndProvidesTabCompletion() {
        YLibAdminCommand cmd = new YLibAdminCommand(Collections::emptyList);
        Command bukkitCmd = mock(Command.class);

        CommandSender guest = mock(CommandSender.class);
        when(guest.hasPermission(YLibAdminCommand.PERMISSION_ADMIN)).thenReturn(false);
        List<String> guestMessages = captureMessages(guest);

        assertTrue(cmd.onCommand(guest, bukkitCmd, "ylib", new String[]{"status"}));
        assertEquals(1, guestMessages.size());
        assertTrue(guestMessages.get(0).contains("ylib.admin"));
        assertTrue(cmd.onTabComplete(guest, bukkitCmd, "ylib", new String[]{""}).isEmpty());

        CommandSender admin = mock(CommandSender.class);
        when(admin.hasPermission(YLibAdminCommand.PERMISSION_ADMIN)).thenReturn(true);
        List<String> adminMessages = captureMessages(admin);

        assertEquals(Collections.singletonList("status"),
                cmd.onTabComplete(admin, bukkitCmd, "ylib", new String[]{""}));
        assertEquals(Collections.singletonList("status"),
                cmd.onTabComplete(admin, bukkitCmd, "ylib", new String[]{"st"}));
        assertTrue(cmd.onTabComplete(admin, bukkitCmd, "ylib", new String[]{"xyz"}).isEmpty());

        assertTrue(cmd.onCommand(admin, bukkitCmd, "ylib", new String[]{"unknown"}));
        assertEquals(1, adminMessages.size());
        assertTrue(adminMessages.get(0).contains("/ylib status"));
    }

    @Test
    void statusFormatterRendersVersionPluginsMysqlRedisAndClientSnapshots(@TempDir Path tempDir) {
        Plugin pForge = mockPlugin("YForge", "2.1.0", new File(tempDir.toFile(), "YForge"));
        Plugin pMenu = mockPlugin("YMenu", "1.4.0", new File(tempDir.toFile(), "YMenu"));
        YLib ctxForge = YLib.init(pForge, TestScheduler.immediate());
        YLib ctxMenu = YLib.init(pMenu, TestScheduler.immediate());

        YLibVersion version = new YLibVersion(
                "https://github.com/yvmouX/YLib",
                "2.0.0",
                "main",
                "1c43ca6000000000000000000000000000000000",
                "1c43ca6",
                "2026-12-09T10:00:00Z",
                "none"
        );
        DatabasePoolSnapshot dbSnap = new DatabasePoolSnapshot(
                10,
                Collections.singletonList(new DatabasePoolSnapshot.MysqlPoolStats(
                        DatabaseType.MYSQL,
                        "127.0.0.1:3306/minecraft@root",
                        10,
                        2,
                        3,
                        5,
                        Arrays.asList("YForge", "YMenu")
                )),
                Collections.singletonList(new DatabasePoolSnapshot.SqliteStats(
                        new File(tempDir.toFile(), "YTest/data.db").getAbsolutePath(),
                        true,
                        1,
                        Collections.singletonList("YTest")
                ))
        );
        RedisBusSnapshot redisSnap = new RedisBusSnapshot(Collections.singletonList(
                new RedisBusSnapshot.EndpointStats(
                        "127.0.0.1:6379/db0",
                        true,
                        true,
                        Arrays.asList("yforge:*", "ymenu:*"),
                        Arrays.asList("YForge", "YMenu"),
                        2,
                        42L,
                        108L
                )
        ));
        ClientProfileService.ClientStats clientStats = new ClientProfileService.ClientStats(
                12,
                3,
                3,
                3,
                Collections.singletonList("netease-proxy")
        );

        List<String> lines = YLibStatusFormatter.format(
                version,
                ServerType.FOLIA,
                Arrays.asList(ctxMenu, ctxForge),
                dbSnap,
                redisSnap,
                clientStats,
                4
        );
        String joined = String.join("\n", lines);

        assertTrue(joined.contains("2.0.0"));
        assertTrue(joined.contains("1c43ca6"));
        assertTrue(joined.contains("FOLIA"));
        assertTrue(joined.contains("YForge(2.1.0), YMenu(1.4.0)"));
        assertTrue(joined.contains("[MYSQL] 127.0.0.1:3306/minecraft@root"));
        assertFalse(joined.contains("[MYSQL] MYSQL"));
        assertTrue(joined.contains("2 active"));
        assertTrue(joined.contains("3 idle"));
        assertTrue(joined.contains("5 total"));
        assertTrue(joined.contains("YTest/data.db"));
        assertTrue(joined.contains("127.0.0.1:6379/db0"));
        assertTrue(joined.contains("yforge:*, ymenu:*"));
        assertTrue(joined.contains("tx=§f42"));
        assertTrue(joined.contains("rx=§f108"));
        assertTrue(joined.contains("Java §a12"));
        assertTrue(joined.contains("Bedrock §d3"));
        assertTrue(joined.contains("netease-proxy"));
        assertTrue(joined.contains("QuitHooks: §f4"));
    }

    @Test
    void statusCommandRendersLiveRuntimeState(@TempDir Path tempDir) throws Exception {
        Plugin plugin = mockPlugin("YMail", "1.2.0", new File(tempDir.toFile(), "YMail"));
        YLib ctx = YLib.init(plugin, TestScheduler.immediate());
        Database db = ctx.createDatabase(DatabaseConfig.sqlite(new File(tempDir.toFile(), "mail.db")).build());
        db.open();

        Player javaPlayer = mockPlayer("Steve");
        Player pePlayer = mockPlayer("PE_Alex");
        BedrockClients.registerDetector("netease-bridge", p -> p.getName().startsWith("PE_"));
        ClientProfileService.get().putProfile(ClientProfile.builder(pePlayer.getUniqueId(), ClientPlatform.PE_BEDROCK)
                .unifiedUuid(UUID.randomUUID())
                .build());

        YLibAdminCommand cmd = new YLibAdminCommand(() -> Arrays.asList(javaPlayer, pePlayer));
        Command bukkitCmd = mock(Command.class);
        CommandSender admin = mock(CommandSender.class);
        when(admin.hasPermission(YLibAdminCommand.PERMISSION_ADMIN)).thenReturn(true);
        List<String> out = captureMessages(admin);

        assertTrue(cmd.onCommand(admin, bukkitCmd, "ylib", new String[]{"status"}));
        String rendered = String.join("\n", out);
        assertTrue(rendered.contains("YMail(1.2.0)"));
        assertTrue(rendered.contains("SQLite Databases: §f1"));
        assertTrue(rendered.contains("mail.db"));
        assertTrue(rendered.contains("Java §a1"));
        assertTrue(rendered.contains("Bedrock §d1"));
        assertTrue(rendered.contains("netease-bridge"));
    }

    private static List<String> captureMessages(CommandSender sender) {
        final List<String> out = new ArrayList<String>();
        doAnswer(inv -> {
            out.add(inv.getArgument(0));
            return null;
        }).when(sender).sendMessage(anyString());
        return out;
    }

    private static Plugin mockPlugin(String name, String version, File dataFolder) {
        Plugin plugin = mock(Plugin.class);
        PluginDescriptionFile desc = new PluginDescriptionFile(name, version, "com.example." + name);
        when(plugin.getName()).thenReturn(name);
        when(plugin.getDescription()).thenReturn(desc);
        when(plugin.getDataFolder()).thenReturn(dataFolder);
        when(plugin.getLogger()).thenReturn(java.util.logging.Logger.getLogger(name));
        when(plugin.isEnabled()).thenReturn(true);
        return plugin;
    }

    private static Player mockPlayer(String name) {
        Player player = mock(Player.class);
        when(player.getName()).thenReturn(name);
        when(player.getUniqueId()).thenReturn(UUID.randomUUID());
        when(player.isOnline()).thenReturn(true);
        return player;
    }
}
