package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;

class TerrainPatchSavedDataTest {
    private static final int SEA = 66;
    private static final int TOP = 70;
    private static final int X = 12;
    private static final int Z = 14;
    private static final int FOREST = 3;
    private static final int SAND = 1;

    @Test
    void reloadAppliesEditsBeforeReadingTerrainAndResources() {
        var data = new TerrainPatchSavedData();
        var map = new ForestMap();
        var terrain = data.bind(map);
        SiteResources original = terrain.siteResources(X, Z);
        double originalFood = terrain.foodYield(X, Z);
        assertFalse(SimRules.isPassTile(terrain, X, Z));
        assertEquals(100, original.woodlandPercent());

        assertTrue(terrain.refreshColumn(X - 2, Z, SEA - 1));
        assertTrue(terrain.refreshColumn(X + 2, Z, TOP + 4));
        map.burned = true;
        assertTrue(terrain.refreshSurface(X, Z));
        assertTrue(data.isDirty());

        // Rebuild the terrain from a fresh generator view with no edited blocks available.
        var restoredData = reload(data);
        var restored = restoredData.bind(new ForestMap());
        assertFalse(restoredData.isDirty());
        assertEquals(new TerrainColumnPatch(TOP, SAND, false, true), restoredData.find(X, Z));
        assertTrue(SimRules.isPassTile(restored, X, Z));
        assertTrue(restored.isSettleable(X, Z));
        assertFalse(restored.isSettleable(X - 1, Z));
        assertFalse(restored.isSettleable(X + 1, Z));
        assertTrue(restored.isSurfaceAt(X - 2, Z, SEA - 1));
        assertEquals(0.0d, restored.foodYield(X - 2, Z));
        assertEquals(originalFood * 0.5d, restored.foodYield(X, Z));
        assertEquals(0.0d, restored.pastureYield(X, Z));
        assertEquals(2, restored.siteResources(X, Z).waterDistance());
        assertTrue(restored.siteResources(X, Z).woodlandPercent() < original.woodlandPercent());
    }

    @Test
    void revertingColumnToGeneratorSurfaceRemovesSavedPatch() {
        var data = new TerrainPatchSavedData();
        var map = new ForestMap();
        map.burned = true;
        assertTrue(data.bind(map).refreshSurface(X, Z));

        var restoredData = reload(data);
        var restored = restoredData.bind(new ForestMap());
        assertTrue(restored.refreshSurface(X, Z));
        assertTrue(restoredData.isDirty());
        assertFalse(restored.refreshSurface(X, Z));

        var reloadedAfterRecovery = reload(restoredData);
        assertNull(reloadedAfterRecovery.find(X, Z));
        assertEquals(100, reloadedAfterRecovery.bind(new ForestMap()).siteResources(X, Z).woodlandPercent());
    }

    private static TerrainPatchSavedData reload(TerrainPatchSavedData data) {
        return TerrainPatchSavedData.load(data.save(new CompoundTag(), null), null);
    }

    private static final class ForestMap implements SimHeightmap {
        private boolean burned;

        @Override public int size() { return 32; }
        @Override public int seaLevel() { return SEA; }
        @Override public int cellCount() { return size() * size(); }
        @Override public int topSolidAt(int x, int z) { return TOP; }
        @Override public int surfaceY(int x, int z) { return TOP + 1; }
        @Override public int colorAt(int x, int z) { return FOREST; }
        @Override public int overrideAt(int x, int z) { return 0; }
        @Override public boolean hasSurfaceOverride() { return false; }

        @Override
        public TerrainColumnPatch sampleColumn(int x, int z, int topSolid) {
            if (topSolid < SEA) return new TerrainColumnPatch(topSolid, 0, false, false);
            if (burned && x == X && z == Z) return new TerrainColumnPatch(topSolid, SAND, false, true);
            return SimHeightmap.super.sampleColumn(x, z, topSolid);
        }
    }
}
