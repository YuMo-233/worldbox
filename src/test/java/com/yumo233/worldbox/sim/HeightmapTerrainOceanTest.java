package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 真实地形实现（{@link HeightmapTerrain}）的海洋水体语义（Item 424）：
 * 棋盘外 → 不能建、肥力 0.0（旧口径是 1.0 兜底）；世界域外同样取 0.0；探针不报错。
 */
class HeightmapTerrainOceanTest {

    private static final int SIZE = 256;
    private static final int SEA = 66;
    private static final int LAND_TOP = 70;

    /** 一整块平地：棋盘内全高处海平面 4 格，没有湖。 */
    private static final class FlatHeightmap implements SimHeightmap {
        @Override public int size() { return SIZE; }
        @Override public int seaLevel() { return SEA; }
        @Override public int cellCount() { return SIZE * SIZE; }
        @Override public int topSolidAt(int x, int z) { return LAND_TOP; }
        @Override public int surfaceY(int x, int z) { return LAND_TOP + 1; }
        @Override public int colorAt(int x, int z) { return 0; }
        @Override public int overrideAt(int x, int z) { return 0; }
        @Override public boolean hasSurfaceOverride() { return false; }
    }

    @Test
    void landInsideTheBoardIsUnchanged() {
        HeightmapTerrain terrain = new HeightmapTerrain(new FlatHeightmap());
        assertTrue(terrain.isSettleable(SIZE / 2, SIZE / 2), "平地棋盘内该能建城");
        assertEquals(SimRules.terrainFoodYield(LAND_TOP - SEA), terrain.foodYield(SIZE / 2, SIZE / 2), 1.0e-9d,
                "棋盘内肥力该按高出海平面几格分档");
        assertEquals(1.15d, terrain.foodYield(SIZE / 2, SIZE / 2), 1.0e-9d, "高出 4 格落在 4~12 格缓坡档 1.15");
    }

    @Test
    void oceanOutsideTheBoardIsWaterWithZeroFood() {
        HeightmapTerrain terrain = new HeightmapTerrain(new FlatHeightmap());
        // 棋盘外紧贴棋盘那几格（世界域内的海洋环）
        assertFalse(terrain.isSettleable(-1, SIZE / 2), "棋盘外海洋格不能建城");
        assertFalse(terrain.isSettleable(SIZE, SIZE / 2), "棋盘外海洋格不能建城");
        assertEquals(0.0d, terrain.foodYield(-1, SIZE / 2), 1.0e-9d, "海洋格肥力该是 0.0，不再用 1.0 兜底");
        assertEquals(0.0d, terrain.foodYield(SIZE, SIZE / 2), 1.0e-9d, "海洋格肥力该是 0.0");
        assertEquals(0.0d, terrain.foodYield(SIZE / 2, -50), 1.0e-9d, "海洋格肥力该是 0.0");
        // 世界域外（探针探远）一样按水算，不抛异常
        assertEquals(0.0d, terrain.foodYield(-5000, -5000), 1.0e-9d, "世界域外肥力按 0 算");
        assertFalse(terrain.isSettleable(99999, 99999), "世界域外取不到高度，不能建");
        // 海洋格过不了隘口判定 → 路径不可通行
        assertFalse(SimRules.isPassTile(terrain, -1, SIZE / 2), "海洋格不该算可通行格");
    }
}
