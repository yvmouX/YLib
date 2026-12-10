package cn.yvmou.ylib.menu;

import org.bukkit.Material;
import org.bukkit.NamespacedKey;
import org.bukkit.inventory.ItemStack;
import org.bukkit.inventory.meta.ItemMeta;
import org.bukkit.persistence.PersistentDataContainer;
import org.bukkit.persistence.PersistentDataType;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

final class UiItemMarkerTest {

    @BeforeAll
    static void installServer() {
        TestServer.install();
    }

    @Test
    void uiItemKeyUsesYlibNamespace() {
        assertNotNull(Items.UI_ITEM_KEY);
        assertEquals("ylib:ui_item", Items.UI_ITEM_KEY.toString());
    }

    @Test
    void markUiItemWritesByteMarkerToMetaPdc() {
        ItemMeta meta = mock(ItemMeta.class);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(meta.getPersistentDataContainer()).thenReturn(pdc);

        Items.markUiItem(meta);

        verify(pdc).set(Items.UI_ITEM_KEY, PersistentDataType.BYTE, Byte.valueOf((byte) 1));
    }

    @Test
    void isUiItemChecksPdcFlagSafely() {
        assumeTrue(TestServer.ready());
        assertFalse(Items.isUiItem(null));
        assertNull(Items.markUiItem((ItemStack) null));

        ItemStack stack = mock(ItemStack.class);
        ItemMeta meta = mock(ItemMeta.class);
        PersistentDataContainer pdc = mock(PersistentDataContainer.class);
        when(stack.getType()).thenReturn(Material.ARROW);
        when(stack.hasItemMeta()).thenReturn(true);
        when(stack.getItemMeta()).thenReturn(meta);
        when(meta.getPersistentDataContainer()).thenReturn(pdc);
        when(pdc.has(Items.UI_ITEM_KEY, PersistentDataType.BYTE)).thenReturn(true);

        assertTrue(Items.isUiItem(stack));

        when(pdc.has(Items.UI_ITEM_KEY, PersistentDataType.BYTE)).thenReturn(false);
        assertFalse(Items.isUiItem(stack));
    }

    @Test
    void realItemFlagPropagatesAcrossBuildAndMerge() {
        assumeTrue(TestServer.ready());
        Items defaultItem = Items.of(Material.ARROW).name("&f下一页").build();
        assertFalse(defaultItem.isRealItem());

        Items realItem = Items.of(Material.DIAMOND_SWORD).realItem().build();
        assertTrue(realItem.isRealItem());

        Items overrideNameOnly = Items.of(Material.DIAMOND_SWORD).name("&b展示").build();
        Items merged = Items.merge(realItem, overrideNameOnly);
        assertTrue(merged.isRealItem());

        Items mergedReverse = Items.merge(defaultItem, realItem);
        assertTrue(mergedReverse.isRealItem());

        assertEquals(NamespacedKey.fromString("ylib:ui_item"), Items.UI_ITEM_KEY);
    }
}
