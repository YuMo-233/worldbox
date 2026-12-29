package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.*;

import java.util.Arrays;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import org.junit.jupiter.api.Test;

class RealmMapTest {
    @Test void mapsAndButtonsFitOnAllThreeScales() {
        for (int[] size : new int[][] {{320, 240}, {427, 240}, {640, 360}, {854, 480}, {1280, 720}}) {
            var rect = RealmMap.fit(size[0], size[1]);
            assertTrue(rect.side() >= 128 && rect.panel() >= 146);
            assertTrue(rect.left() >= 9 && rect.header() >= 9);
            assertTrue(rect.column() + rect.panel() <= size[0] - 9);
            assertTrue(rect.footer() <= size[1] - 9 && rect.footer() - rect.header() >= 216);
            assertTrue(rect.contains(rect.left(), rect.top()));
            assertFalse(rect.contains(rect.left() + rect.side(), rect.top()));
            assertFalse(rect.contains(rect.left(), rect.bottom()));
            assertFalse(rect.contains(rect.column(), rect.footer() - 14));
        }
    }

    @Test void zoomKeepsTheCellUnderTheMouseAndClampsAtBothEnds() {
        for (int size : new int[] {128, 512, 1024, 2048}) {
            for (double u : new double[] {0, 23.4, 105, 215.99}) {
                double v = 215.99 - u;
                var full = new RealmMap(size);
                var view = full;
                for (int i = 0; i < 7; i++) {
                    view = view.zoom(u, v, 216, true);
                    assertEquals(full.cell(u, 216), view.x() + view.cell(u, 216));
                    assertEquals(full.cell(v, 216), view.z() + view.cell(v, 216));
                }
                assertEquals(64, view.span());
                assertTrue(view.reveal(0, 0).visible(0, 0));
                assertTrue(view.reveal(size - 1, size - 1).visible(size - 1, size - 1));
                for (int i = 0; i < 7; i++) view = view.zoom(u, v, 216, false);
                assertEquals(full, view);
            }
        }
    }

    @Test void northIsUpAndMarkersUseTheSameCellsAsTheTerrain() {
        var view = new RealmMap(1024, 480, 640, 64);
        for (int i = 0; i < 64; i++) {
            assertEquals(i, view.cell(view.pixel(i, 216) + 0.5, 216));
        }
        assertFalse(view.visible(544, 640));
        assertFalse(view.visible(480, 704));
        assertTrue(view.visible(480, 640));
    }

    @Test void siteAndTerrainReadTheSameWaterAndResourcesAtTheEdge() {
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
        assertEquals(1, RealmMap.site(map, 0, 0).resources().wallBonus());
        assertNotEquals(RealmMap.terrain(map, 0, 3), RealmMap.terrain(map, 3, 0));
    }
}
