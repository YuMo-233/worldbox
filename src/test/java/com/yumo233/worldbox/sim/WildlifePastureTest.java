package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class WildlifePastureTest {
    @Test
    void sheepOnlyRepopulateOnGrassBearingGround() {
        assertEquals(0, sheepAfterRepopulation(TerrainPalette.SAND));
        assertEquals(0, sheepAfterRepopulation(TerrainPalette.ROCK));
        assertEquals(0, sheepAfterRepopulation(TerrainPalette.SNOW));
        assertTrue(sheepAfterRepopulation(TerrainPalette.GRASS) > 0);
        assertTrue(sheepAfterRepopulation(TerrainPalette.FOREST) > 0);
    }

    private static int sheepAfterRepopulation(int color) {
        var terrain = new HeightmapTerrain(new FlatSurface(color));
        assertTrue(terrain.foodYield(256, 256) > 0);
        var sim = new SandboxSim(71, 512, terrain);
        sim.creatures().dailyRespawn(sim, 2, 32, 2);
        return sim.creatures().countOf(CreatureSpecies.SHEEP.key());
    }

    private record FlatSurface(int color) implements SimHeightmap {
        @Override public int size() { return 512; }
        @Override public int seaLevel() { return 64; }
        @Override public int cellCount() { return size() * size(); }
        @Override public int topSolidAt(int x, int z) { return 70; }
        @Override public int surfaceY(int x, int z) { return topSolidAt(x, z) + 1; }
        @Override public int colorAt(int x, int z) { return color; }
        @Override public int overrideAt(int x, int z) { return 0; }
        @Override public boolean hasSurfaceOverride() { return false; }
    }
}
