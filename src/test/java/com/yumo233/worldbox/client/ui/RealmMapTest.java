package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import org.junit.jupiter.api.Test;

class RealmMapTest {
    @Test void siteReadsWaterAndResourcesAtTheEdge() {
        short[] heights = new short[32 * 32];
        Arrays.fill(heights, (short) 65);
        heights[3 * 32] = 59;
        byte[] colors = new byte[heights.length];
        Arrays.fill(colors, (byte) TerrainPalette.FOREST);
        var map = new SandboxHeightmap(32, 63, heights, colors);
        assertTrue(RealmMap.site(map, 0, 3).water());
        assertFalse(RealmMap.site(map, 3, 0).water());
        assertEquals(20, RealmMap.site(map, 0, 0).foodGain());
        assertEquals(10, RealmMap.site(map, 0, 8).foodGain());
        assertEquals(0, RealmMap.site(map, 0, 10).foodGain());
        assertTrue(RealmMap.site(map, 0, 0).resources().hasAbundantWoodland());
    }
}
