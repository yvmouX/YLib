package cn.yvmou.ylib.menu;

import cn.yvmou.ylib.menu.internal.MenuItems;
import cn.yvmou.ylib.menu.internal.MenuRegistry;
import cn.yvmou.ylib.menu.internal.MenuScheduler;
import net.kyori.adventure.text.Component;
import org.bukkit.Bukkit;
import org.bukkit.Material;
import org.bukkit.entity.Player;
import org.bukkit.event.inventory.ClickType;
import org.bukkit.event.inventory.InventoryAction;
import org.bukkit.event.inventory.InventoryClickEvent;
import org.bukkit.inventory.Inventory;
import org.bukkit.inventory.InventoryHolder;
import org.bukkit.inventory.InventoryView;
import org.bukkit.inventory.ItemStack;
import org.bukkit.plugin.Plugin;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import java.lang.reflect.Constructor;
import java.util.Collections;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.*;

class MenuEnhancementsTest {

    @BeforeAll
    static void installTestServer() {
        TestServer.install();
    }

    @AfterEach
    void cleanup() {
        Menus.shutdownAll();
    }

    @Test
    void entitySchedulerRoutesDelayedRefreshToTargetPlayer() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            Inventory inv = mock(Inventory.class);
            AtomicReference<InventoryHolder> holderRef = new AtomicReference<>();
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString()))
                    .thenAnswer(call -> {
                        holderRef.set(call.getArgument(0));
                        when(inv.getHolder()).thenReturn(holderRef.get());
                        return inv;
                    });
            menuItems.when(() -> MenuItems.render(any(Material.class), any(), any()))
                    .thenReturn(new ItemStack(Material.GRAY_STAINED_GLASS_PANE));
            menuItems.when(() -> MenuItems.decorate(any(ItemStack.class), any(), any()))
                    .thenAnswer(call -> call.getArgument(0));

            Player viewer = mock(Player.class);
            when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());

            Plugin plugin = mock(Plugin.class);
            AtomicReference<Player> routedPlayer = new AtomicReference<>();
            AtomicInteger drawCount = new AtomicInteger();

            Menus.entityScheduler(plugin, (player, task) -> {
                routedPlayer.set(player);
                task.run();
            });

            MenuTemplate template = new MenuTemplate() {
                @Override
                public String[] layout() {
                    return new String[]{"a........"};
                }

                @Override
                public Component componentTitle(Player v, Map<String, String> titleVars) {
                    return Component.text("Component标题");
                }

                @Override
                public void declare(MenuBuilder b) {
                    b.delayedRefresh(true);
                    b.symbol('.', "bg").of(Items.filler());
                    b.symbol('a', "item").of(Items.ofStack(ctx -> {
                        drawCount.incrementAndGet();
                        return new ItemStack(Material.DIAMOND);
                    }).name("&a钻石"));
                }
            };

            MenuDefinition def = Menus.register(plugin, template);
            Menus.open(def, viewer);
            MenuView view = MenuRegistry.viewOf(viewer);
            assertEquals(1, drawCount.get());
            assertEquals(Material.DIAMOND, view.renderedAt(0).stack().getType());

            view.refresh();
            assertSame(viewer, routedPlayer.get(), "delayedRefresh 必须路由到目标玩家实体调度器");
            assertEquals(2, drawCount.get());
        }
    }

    @Test
    void readOnlyCancelsCollectToCursorFromPlayerInventory() throws Exception {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class);
             MockedStatic<MenuItems> menuItems = mockStatic(MenuItems.class)) {
            Inventory inv = mock(Inventory.class);
            bukkit.when(() -> Bukkit.createInventory(any(InventoryHolder.class), anyInt(), anyString()))
                    .thenAnswer(call -> {
                        InventoryHolder holder = call.getArgument(0);
                        when(inv.getHolder()).thenReturn(holder);
                        return inv;
                    });
            menuItems.when(() -> MenuItems.render(any(Material.class), any(), any()))
                    .thenReturn(new ItemStack(Material.EMERALD));

            Player viewer = mock(Player.class);
            when(viewer.getUniqueId()).thenReturn(UUID.randomUUID());

            MenuTemplate template = new MenuTemplate() {
                @Override
                public String[] layout() {
                    return new String[]{"a........"};
                }

                @Override
                public void declare(MenuBuilder b) {
                    b.symbol('.', "bg").of(Items.filler());
                    b.symbol('a', "item").of(Items.of(Material.EMERALD).name("&a按钮"));
                }
            };
            MenuBuilder builder = new MenuBuilder();
            template.declare(builder);
            MenuDefinition def = builder.build(template, null);
            MenuView view = MenuView.create(def, viewer, MenuSession.of("ro", viewer, 1800L), Collections.emptyMap());

            Inventory bottom = mock(Inventory.class);
            InventoryView invView = mock(InventoryView.class);
            when(invView.getTopInventory()).thenReturn(view.inventory());

            InventoryClickEvent event = mock(InventoryClickEvent.class);
            when(event.getView()).thenReturn(invView);
            when(event.getClickedInventory()).thenReturn(bottom);
            when(event.getClick()).thenReturn(ClickType.DOUBLE_CLICK);
            when(event.getAction()).thenReturn(InventoryAction.COLLECT_TO_CURSOR);
            when(event.isShiftClick()).thenReturn(false);

            Constructor<MenuRegistry> ctor = MenuRegistry.class.getDeclaredConstructor(Plugin.class);
            ctor.setAccessible(true);
            ctor.newInstance((Plugin) null).onClick(event);

            verify(event).setCancelled(true);
            MenuScheduler.reset();
        }
    }
}
