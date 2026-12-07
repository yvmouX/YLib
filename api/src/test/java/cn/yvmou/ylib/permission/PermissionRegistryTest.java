package cn.yvmou.ylib.permission;

import cn.yvmou.ylib.scheduler.UniversalScheduler;
import org.bukkit.Bukkit;
import org.bukkit.Server;
import org.bukkit.entity.Entity;
import org.bukkit.entity.Player;
import org.bukkit.permissions.Permission;
import org.bukkit.permissions.PermissionDefault;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;

import java.lang.reflect.Field;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.mockito.ArgumentMatchers.any;
import static org.mockito.ArgumentMatchers.anyString;
import static org.mockito.Mockito.doAnswer;
import static org.mockito.Mockito.doReturn;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.never;
import static org.mockito.Mockito.times;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

class PermissionRegistryTest {

    private static void setBukkitServer(Server server) {
        try {
            Field f = Bukkit.class.getDeclaredField("server");
            f.setAccessible(true);
            f.set(null, server);
        } catch (ReflectiveOperationException e) {
            throw new RuntimeException(e);
        }
    }

    @AfterEach
    void resetBukkitServer() {
        setBukkitServer(null);
    }

    private static final class MockEnv {
        final Plugin plugin = mock(Plugin.class);
        final Server server = mock(Server.class);
        final PluginManager pm = mock(PluginManager.class);
        final Map<String, Permission> store = new HashMap<String, Permission>();

        MockEnv() {
            when(plugin.isEnabled()).thenReturn(true);
            when(plugin.getServer()).thenReturn(server);
            when(server.getPluginManager()).thenReturn(pm);
            when(server.getLogger()).thenReturn(java.util.logging.Logger.getLogger("PermissionRegistryTest"));
            doReturn(Collections.emptyList()).when(server).getOnlinePlayers();
            setBukkitServer(server);

            when(pm.getPermission(anyString())).thenAnswer(inv -> {
                String name = inv.getArgument(0);
                return store.get(name.toLowerCase(Locale.ROOT));
            });
            when(pm.getPermissions()).thenAnswer(inv -> new HashSet<Permission>(store.values()));
            doAnswer(inv -> {
                Permission p = inv.getArgument(0);
                store.put(p.getName().toLowerCase(Locale.ROOT), p);
                return null;
            }).when(pm).addPermission(any(Permission.class));
            doAnswer(inv -> {
                Permission p = inv.getArgument(0);
                store.remove(p.getName().toLowerCase(Locale.ROOT));
                return null;
            }).when(pm).removePermission(any(Permission.class));
        }
    }

    @Test
    void syncWildcardRegistersParentAndChildrenAndHandlesHotReloadDiff() {
        MockEnv env = new MockEnv();
        // 预先模拟一个外部 / plugin.yml 声明的权限，确保不会误删
        Permission preExisting = new Permission("myplugin.vfx.builtin", PermissionDefault.TRUE);
        env.store.put("myplugin.vfx.builtin", preExisting);

        PermissionRegistry registry = new PermissionRegistry(env.plugin, null, env.server);
        int count = registry.syncWildcard(
                "myplugin.vfx.*",
                PermissionDefault.OP,
                Arrays.asList("myplugin.vfx.ice", "myplugin.vfx.soul", "myplugin.vfx.builtin", "  ", "myplugin.vfx.ice"),
                PermissionDefault.FALSE
        );

        assertEquals(3, count);
        Permission parent = env.store.get("myplugin.vfx.*");
        assertNotNull(parent);
        assertEquals(PermissionDefault.OP, parent.getDefault());
        assertEquals(Boolean.TRUE, parent.getChildren().get("myplugin.vfx.ice"));
        assertEquals(Boolean.TRUE, parent.getChildren().get("myplugin.vfx.soul"));
        assertEquals(Boolean.TRUE, parent.getChildren().get("myplugin.vfx.builtin"));
        assertEquals(PermissionDefault.FALSE, env.store.get("myplugin.vfx.ice").getDefault());
        assertEquals(PermissionDefault.TRUE, env.store.get("myplugin.vfx.builtin").getDefault());

        // 热重载：去掉 ice 与 builtin，新增 dragon
        int reloaded = registry.syncWildcard(
                "myplugin.vfx.*",
                PermissionDefault.OP,
                Arrays.asList("myplugin.vfx.soul", "myplugin.vfx.dragon"),
                PermissionDefault.FALSE
        );

        assertEquals(2, reloaded);
        assertNull(parent.getChildren().get("myplugin.vfx.ice"));
        assertNull(parent.getChildren().get("myplugin.vfx.builtin"));
        assertNull(env.store.get("myplugin.vfx.ice"));           // 本注册器创建的已移除
        assertNotNull(env.store.get("myplugin.vfx.builtin"));    // 外部声明的保留不删
        assertNotNull(env.store.get("myplugin.vfx.dragon"));     // 新增已注册
        assertEquals(Boolean.TRUE, parent.getChildren().get("myplugin.vfx.dragon"));

        Set<String> managed = registry.getManagedChildren("myplugin.vfx.*");
        assertTrue(managed.contains("myplugin.vfx.soul"));
        assertTrue(managed.contains("myplugin.vfx.dragon"));
        assertFalse(managed.contains("myplugin.vfx.ice"));

        // 卸载清理：自己创建的全部移除，外部权限仍完好
        registry.unregisterAll();
        assertNull(env.store.get("myplugin.vfx.*"));
        assertNull(env.store.get("myplugin.vfx.soul"));
        assertNull(env.store.get("myplugin.vfx.dragon"));
        assertNotNull(env.store.get("myplugin.vfx.builtin"));
    }

    @Test
    void foliaRecalculateDispatchesOnEntityScheduler() {
        MockEnv env = new MockEnv();
        Player player = mock(Player.class);
        when(player.isOnline()).thenReturn(true);
        doReturn(Collections.singletonList(player)).when(env.server).getOnlinePlayers();

        UniversalScheduler scheduler = mock(UniversalScheduler.class);
        when(scheduler.isFolia()).thenReturn(true);

        PermissionRegistry registry = new PermissionRegistry(env.plugin, () -> scheduler, env.server);
        registry.syncWildcard(
                "myplugin.vfx.*",
                PermissionDefault.OP,
                Collections.singletonList("myplugin.vfx.soul"),
                PermissionDefault.FALSE
        );

        // Folia 模式下不直接调用，而是投递到玩家实体线程
        verify(player, never()).recalculatePermissions();
        ArgumentCaptor<Runnable> captor = ArgumentCaptor.forClass(Runnable.class);
        verify(scheduler, times(1)).runTask(any(Plugin.class), any(Entity.class), captor.capture());

        captor.getValue().run();
        verify(player, times(1)).recalculatePermissions();
    }
}
