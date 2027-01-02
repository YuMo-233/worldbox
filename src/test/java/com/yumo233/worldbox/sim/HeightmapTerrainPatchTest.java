package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HeightmapTerrainPatchTest {
    private static final int SEA = 66;
    private static final int TOP = 70;
    private static final int CENTER = 12;
    private static final int FOREST = 3;
    private static final int SAND = 1;

    @Test
    void heightChangesAffectSlopePassFoodAndWater() {
        HeightmapTerrain terrain = new HeightmapTerrain(new FlatForest());
        assertFalse(SimRules.isPassTile(terrain, CENTER, CENTER));
        assertEquals(-1, terrain.siteResources(CENTER, CENTER).waterDistance());

        assertTrue(terrain.refreshColumn(CENTER - 2, CENTER, SEA - 1));
        assertTrue(terrain.refreshColumn(CENTER + 2, CENTER, TOP + 4));

        assertTrue(terrain.isSettleable(CENTER, CENTER));
        assertFalse(terrain.isSettleable(CENTER - 1, CENTER));
        assertFalse(terrain.isSettleable(CENTER + 1, CENTER));
        assertTrue(SimRules.isPassTile(terrain, CENTER, CENTER));
        assertTrue(terrain.isSurfaceAt(CENTER - 2, CENTER, SEA - 1));
        assertEquals(0.0d, terrain.foodYield(CENTER - 2, CENTER));
        assertEquals(2, terrain.siteResources(CENTER, CENTER).waterDistance());

        assertTrue(terrain.refreshColumn(CENTER - 2, CENTER, TOP));
        assertFalse(SimRules.isPassTile(terrain, CENTER, CENTER));
        assertEquals(-1, terrain.siteResources(CENTER, CENTER).waterDistance());
        assertFalse(terrain.refreshColumn(-1, CENTER, TOP));
    }

    @Test
    void sameHeightDamageReducesYieldAndInvalidatesNearbyResourceSamples() {
        FlatForest map = new FlatForest();
        HeightmapTerrain terrain = new HeightmapTerrain(map);
        SiteResources local = terrain.siteResources(CENTER, CENTER);
        SiteResources distant = terrain.siteResources(25, 25);
        double food = terrain.foodYield(CENTER, CENTER);
        assertEquals(100, local.woodlandPercent());
        assertTrue(terrain.pastureYield(CENTER, CENTER) > 0.0d);

        map.damaged = true;
        assertTrue(terrain.refreshSurface(CENTER, CENTER));
        assertFalse(terrain.refreshSurface(CENTER, CENTER));
        assertFalse(terrain.refreshColumn(CENTER, CENTER, TOP));
        assertTrue(terrain.isSettleable(CENTER, CENTER));
        assertEquals(food * 0.5d, terrain.foodYield(CENTER, CENTER));
        assertEquals(0.0d, terrain.pastureYield(CENTER, CENTER));
        assertTrue(terrain.siteResources(CENTER, CENTER).woodlandPercent() < local.woodlandPercent());
        assertSame(distant, terrain.siteResources(25, 25));

        map.damaged = false;
        assertTrue(terrain.refreshSurface(CENTER, CENTER));
        assertEquals(food, terrain.foodYield(CENTER, CENTER));
        assertEquals(local, terrain.siteResources(CENTER, CENTER));
    }

    @Test
    void forestConnectedAtTheSamplingEdgeInvalidatesFromSevenTilesAway() {
        FlatForest map = new FlatForest();
        map.edgeForestOnly = true;
        HeightmapTerrain terrain = new HeightmapTerrain(map);
        int siteX = CENTER - 7;
        // The first forest sample is just at the radius, and has no other forest neighbor.
        assertEquals(0, terrain.siteResources(siteX, CENTER).woodlandPercent());
        map.damaged = true;
        assertTrue(terrain.refreshSurface(CENTER, CENTER));
        SiteResources withoutNeighbor = terrain.siteResources(siteX, CENTER);

        map.damaged = false;
        assertTrue(terrain.refreshSurface(CENTER, CENTER));
        // A single forest tile rounds down to 0%, so test that the edge sample was recomputed.
        org.junit.jupiter.api.Assertions.assertNotSame(withoutNeighbor, terrain.siteResources(siteX, CENTER));
    }

    private static final class FlatForest implements SimHeightmap {
        private boolean damaged;
        private boolean edgeForestOnly;

        @Override public int size() { return 32; }
        @Override public int seaLevel() { return SEA; }
        @Override public int cellCount() { return size() * size(); }
        @Override public int topSolidAt(int x, int z) { return TOP; }
        @Override public int surfaceY(int x, int z) { return TOP + 1; }
        @Override public int overrideAt(int x, int z) { return 0; }
        @Override public boolean hasSurfaceOverride() { return false; }

        @Override
        public int colorAt(int x, int z) {
            return !edgeForestOnly || z == CENTER && (x == CENTER - 1 || x == CENTER) ? FOREST : SAND;
        }

        @Override
        public TerrainColumnPatch sampleColumn(int x, int z, int topSolid) {
            if (damaged && x == CENTER && z == CENTER) {
                return new TerrainColumnPatch(topSolid, SAND, false, true);
            }
            int color = topSolid < SEA ? 0 : colorAt(x, z);
            return new TerrainColumnPatch(topSolid, color, color == FOREST, false);
        }
    }
}
