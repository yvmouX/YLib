package cn.yvmou.ylib.utils;

import org.bukkit.Bukkit;
import org.junit.jupiter.api.Test;
import org.mockito.MockedStatic;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mockStatic;

class VersionUtilsTest {

    @Test
    void comparesVersionsAcross1_16Through26_x() {
        assertTrue(VersionUtils.compareVersions("1.16.5", "1.16") > 0);
        assertEquals(0, VersionUtils.compareVersions("1.19.4-R0.1-SNAPSHOT", "1.19.4"));
        assertEquals(0, VersionUtils.compareVersions("1.20", "1.20.0"));
        assertTrue(VersionUtils.compareVersions("1.21.11", "1.21.4") > 0);
        assertTrue(VersionUtils.compareVersions("26.1", "1.21.11") > 0);
        assertEquals(0, VersionUtils.compareVersions("26.3.build.263-stable", "26.3"));
        assertEquals(0, VersionUtils.compareVersions("26.3-build.1043", "26.3.0"));
        assertTrue(VersionUtils.compareVersions("26.3.1", "26.3.build.263-stable") > 0);
        assertEquals(0, VersionUtils.compareVersions("git-Paper-318 (MC: 1.19.4)", "1.19.4"));
        assertEquals(0, VersionUtils.compareVersions("git-Canvas-1043 (MC: 26.3)", "26.3"));
    }

    @Test
    void isAtLeastAndCompatibilityWorkWithMockedServerVersion() {
        try (MockedStatic<Bukkit> bukkit = mockStatic(Bukkit.class)) {
            bukkit.when(Bukkit::getBukkitVersion).thenReturn("1.16.5-R0.1-SNAPSHOT");
            assertEquals("1.16.5", VersionUtils.getMinecraftVersion());
            assertTrue(VersionUtils.isAtLeast("1.16"));
            assertTrue(VersionUtils.isAtLeast(1, 16, 5));
            assertFalse(VersionUtils.isAtLeast(1, 17));
            assertFalse(VersionUtils.is1_19Plus());
            assertTrue(VersionUtils.isVersionCompatible("1.16", "26.3"));

            bukkit.when(Bukkit::getBukkitVersion).thenReturn("26.3.build.263-stable");
            assertEquals("26.3", VersionUtils.getMinecraftVersion());
            assertTrue(VersionUtils.isAtLeast("1.21.11"));
            assertTrue(VersionUtils.isAtLeast(26, 3));
            assertTrue(VersionUtils.isAtLeast(26, 3, 0));
            assertFalse(VersionUtils.isAtLeast(26, 3, 1));
            assertTrue(VersionUtils.is1_19Plus());
            assertTrue(VersionUtils.is1_20Plus());
            assertTrue(VersionUtils.isVersionCompatible("1.16", "26.3"));
        }
    }
}
