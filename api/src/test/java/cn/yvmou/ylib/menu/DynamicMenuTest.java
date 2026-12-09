package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuItems;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.HandlerList;
import org.bukkit.event.Listener;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.bukkit.plugin.PluginManager;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class DynamicMenuTest {

    private static final class DynamicShopTemplate implements MenuTemplate {
        private final String id;
        private final String title;

        DynamicShopTemplate(String id, String title) {
            this.id = id;
            this.title = title;
        }

        @Override
        public String menuId() {
            return id;
        }

        @Override
        public String title() {
            return title;
        }

        @Override
        public String[] layout() {
            return new String[]{"a........"};
        }

        @Override
        public void declare(MenuBuilder b) {
            b.symbol('.', "bg").of(Items.filler());
            b.symbol('a', "btn").of(Items.of(Material.DIAMOND).name(title));
        }
    }

    @BeforeAll
    static void installTestServer() {
        TestServer.install();
    }

    @AfterEach
    void cleanup() {
        Menus.shutdownAll();
    }

    @Test
    void multipleInstancesOfSameClassHaveIsolatedDefinitionsAndSessions() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems);
            Plugin plugin = mock(Plugin.class);

            DynamicShopTemplate shopA = new DynamicShopTemplate("yshop:shop:a", "Shop A");
            DynamicShopTemplate shopB = new DynamicShopTemplate("yshop:shop:b", "Shop B");

            MenuDefinition defA = Menus.register(plugin, shopA);
            MenuDefinition defB = Menus.register(plugin, shopB);

            assertNotSame(defA, defB);
            assertEquals("yshop:shop:a", defA.key());
            assertEquals("yshop:shop:b", defB.key());
            assertSame(defA, Menus.definitionOf("yshop:shop:a"));
            assertSame(defB, Menus.definitionOf("yshop:shop:b"));
            assertSame(defA, Menus.definitionOf(shopA));
            assertSame(defB, Menus.definitionOf(shopB));

            Player viewer = mock(Player.class);
            when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());

            MenuSession sesA = Menus.open(shopA, viewer, Collections.singletonMap("x", "1"), s -> {
                s.page(2);
                s.put("tag", "alpha");
            });
            MenuSession sesB = Menus.open(shopB, viewer, Collections.singletonMap("x", "2"), s -> {
                s.page(5);
                s.put("tag", "beta");
            });

            assertNotSame(sesA, sesB);
            assertEquals(2, Menus.session(shopA, viewer).page());
            assertEquals("alpha", Menus.session("yshop:shop:a", viewer).get("tag"));
            assertEquals(5, Menus.session(shopB, viewer).page());
            assertEquals("beta", Menus.session("yshop:shop:b", viewer).get("tag"));

            MenuSession viaDef = Menus.open(defA, viewer, Collections.emptyMap(), s -> s.put("viaDef", "ok"));
            assertEquals("alpha", viaDef.get("tag"));
            assertEquals("ok", sesA.get("viaDef"));
            assertNull(sesB.get("viaDef"));
        }
    }

    @Test
    void unregisterRemovesDefinitionAndClosesOpenView() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            mockInventoryAndItems(bukkit, menuItems);
            Plugin plugin = mock(Plugin.class);

            DynamicShopTemplate shop = new DynamicShopTemplate("yshop:shop:temp", "Temp");
            Menus.register(plugin, shop);

            Player viewer = mock(Player.class);
            when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());
            Menus.open(shop, viewer);

            assertTrue(Menus.unregister(shop));
            assertNull(Menus.definitionOf(shop));
            assertNull(Menus.definitionOf("yshop:shop:temp"));
            assertFalse(Menus.unregister("yshop:shop:temp"));
            verify(viewer, times(1)).closeInventory();
        }
    }

    @Test
    void shutdownOnlyUnregistersMenuRegistryListenerNotWholePlugin() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<HandlerList> handlerList = mockStatic(HandlerList.class)) {
            PluginManager pm = mock(PluginManager.class);
            AtomicReference<Listener> registered = new AtomicReference<>();
            doAnswer(inv -> {
                registered.set(inv.getArgument(0));
                return null;
            }).when(pm).registerEvents(any(Listener.class), any(Plugin.class));
            bukkit.when(Bukkit::getPluginManager).thenReturn(pm);

            Plugin plugin = mock(Plugin.class);
            Menus.init(plugin);
            assertNotNull(registered.get());

            Menus.shutdown(plugin);

            handlerList.verify(() -> HandlerList.unregisterAll(registered.get()), times(1));
            handlerList.verify(() -> HandlerList.unregisterAll(plugin), never());
        }
    }

    private static void mockInventoryAndItems(MockedStatic<Bukkit> bukkit, MockedStatic<MenuItems> menuItems) {
        bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString()))
                .thenAnswer(call -> {
                    Inventory inv = mock(Inventory.class);
                    when(inv.getHolder()).thenReturn(call.getArgument(0));
                    return inv;
                });
        menuItems.when(() -> MenuItems.render(any(Material.class), any(), any()))
                .thenReturn(new ItemStack(Material.DIAMOND));
        menuItems.when(() -> MenuItems.decorate(any(ItemStack.class), any(), any()))
                .thenAnswer(call -> call.getArgument(0));
    }
}
