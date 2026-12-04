package cn.yvmou.ylib;

import org.junit.jupiter.api.Test;

import java.util.Arrays;
import java.util.Collections;
import java.util.HashSet;
import java.util.Set;

import static org.junit.jupiter.api.Assertions.*;

class ServerTypeTest {

    @Test
    void detectsModernPaperWithoutLegacyPaperConfig() {
        Set<String> present = new HashSet<String>(Arrays.asList(
                "io.papermc.paper.configuration.GlobalConfiguration",
                "org.spigotmc.SpigotConfig"
        ));
        assertEquals(ServerType.PAPER, ServerType.detectServerType(present::contains));

        Set<String> presentAlt = new HashSet<String>(Arrays.asList(
                "io.papermc.paper.configuration.Configuration",
                "org.spigotmc.SpigotConfig"
        ));
        assertEquals(ServerType.PAPER, ServerType.detectServerType(presentAlt::contains));
    }

    @Test
    void detectsLegacyPaperSpigotFoliaCanvasPriority() {
        Set<String> legacyPaper = new HashSet<String>(Arrays.asList(
                "com.destroystokyo.paper.PaperConfig",
                "org.spigotmc.SpigotConfig"
        ));
        assertEquals(ServerType.PAPER, ServerType.detectServerType(legacyPaper::contains));

        Set<String> spigotOnly = Collections.singleton("org.spigotmc.SpigotConfig");
        assertEquals(ServerType.SPIGOT, ServerType.detectServerType(spigotOnly::contains));

        Set<String> folia = new HashSet<String>(Arrays.asList(
                "io.papermc.paper.threadedregions.RegionizedServer",
                "io.papermc.paper.configuration.GlobalConfiguration"
        ));
        assertEquals(ServerType.FOLIA, ServerType.detectServerType(folia::contains));

        Set<String> canvas = new HashSet<String>(Arrays.asList(
                "io.canvasmc.canvas.region.RegionThreadingTickManager",
                "io.papermc.paper.threadedregions.RegionizedServer",
                "io.papermc.paper.configuration.GlobalConfiguration"
        ));
        assertEquals(ServerType.CANVAS, ServerType.detectServerType(canvas::contains));

        assertEquals(ServerType.UNKNOWN, ServerType.detectServerType(name -> false));
    }
}
