package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid;
import org.junit.jupiter.api.Test;

/**
 * 海洋纳入模拟域（Item 424）：边界 = 世界域（2 × 棋盘、中心不动），海洋格按水体语义——
 * 不能建城、肥力 0、路径不可通行；探针 / 路径落在海洋区不报错。
 */
class OceanDomainProbeTest {

    private static final int SIZE = 256; // 世界域 [-128, 384)
    private static final long SEED = 7L;

    /** 水体语义地形：棋盘 [0,size) 是陆地（肥力 1.0），棋盘外（含世界域内的海洋环）是水（不可建、肥力 0）。 */
    private static final class OceanTerrain implements SimTerrain {
        private final int size;

        OceanTerrain(int size) {
            this.size = size;
        }

        @Override
        public boolean isSettleable(int x, int z) {
            return x >= 0 && z >= 0 && x < size && z < size;
        }

        @Override
        public double foodYield(int x, int z) {
            return isSettleable(x, z) ? 1.0d : 0.0d;
        }
    }

    /** 世界域公式与 {@code SandboxParams} 逐位一致（sim 不 import sandbox，靠这条单测锁死）。 */
    @Test
    void simWorldDomainAgreesWithSandboxParams() {
        int[] sizes = {128, 512, 1024, 2048};
        for (int size : sizes) {
            assertEquals(SandboxParams.worldSize(size), SandboxSim.worldSize(size), "size=" + size + " 的边长");
            assertEquals(SandboxParams.worldMinBlock(size), SandboxSim.worldMinBlock(size), "size=" + size + " 的下界");
            assertEquals(SandboxParams.worldMaxBlock(size), SandboxSim.worldMaxBlock(size), "size=" + size + " 的上界");
            assertEquals(SandboxSim.worldMaxBlock(size) - SandboxSim.worldMinBlock(size), SandboxSim.worldSize(size),
                    "size=" + size + " 的世界域跨度该等于边长");
        }
    }

    /** 模拟域边界 = 世界域：边长 2 × 棋盘、中心 = size / 2。 */
    @Test
    void simWorldDomainIsTwiceTheBoardAndSharesItsCenter() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        assertEquals(SIZE * 2, sim.worldSize(), "世界域边长该是棋盘边长的 2 倍");
        assertEquals(-SIZE / 2, sim.worldMinBlock(), "世界域下界该是 center - size");
        assertEquals(SIZE + SIZE / 2, sim.worldMaxBlock(), "世界域上界该是 center + size");
        assertEquals(SIZE / 2.0d, (sim.worldMinBlock() + sim.worldMaxBlock()) / 2.0d, 1.0e-9d, "中心该与棋盘中心重合");
        assertEquals(sim.size() / 2, (sim.worldMinBlock() + sim.worldMaxBlock()) / 2, "中心该与棋盘中心重合");
    }

    /** 海洋格 = 水体：不能建城、肥力 0；棋盘内照常。 */
    @Test
    void oceanCellsAreWaterNotBuildableAndNoFood() {
        SimTerrain terrain = new OceanTerrain(SIZE);
        SandboxSim sim = new SandboxSim(SEED, SIZE, terrain);
        // 棋盘内：照旧能建、肥力 1.0
        assertTrue(sim.isSettleable(SIZE / 2, SIZE / 2), "棋盘中心该能建城");
        assertEquals(1.0d, sim.foodYieldAt(SIZE / 2, SIZE / 2), 1.0e-9d);
        // 海洋环（世界域内、棋盘外）：不可建、肥力 0
        assertFalse(sim.isSettleable(-100, SIZE / 2), "棋盘外海洋格不能建城");
        assertFalse(sim.isSettleable(SIZE + 100, SIZE / 2), "棋盘外海洋格不能建城");
        assertEquals(0.0d, sim.foodYieldAt(-100, SIZE / 2), 1.0e-9d, "海洋格肥力该是 0");
        assertEquals(0.0d, sim.foodYieldAt(SIZE / 2, SIZE + 100), 1.0e-9d, "海洋格肥力该是 0");
        // 世界域之外一样按水体处理，不报错
        assertFalse(sim.isSettleable(-2000, SIZE / 2), "世界域外取不到地形，不能建");
        assertEquals(0.0d, sim.foodYieldAt(-2000, SIZE / 2), 1.0e-9d, "世界域外肥力按 0 算");
        assertEquals(0.0d, sim.foodYieldAt(SIZE / 2, 3000), 1.0e-9d, "世界域外肥力按 0 算");
    }

    /** 海洋不可通行：隘口判定否掉海洋格；寻路网格在棋盘外走不通、棋盘内照通。 */
    @Test
    void oceanIsNotPassableForPaths() {
        SimTerrain terrain = new OceanTerrain(SIZE);
        assertFalse(SimRules.isPassTile(terrain, -100, SIZE / 2), "海洋格不该算可通行格");
        assertFalse(SimRules.isPassTile(terrain, SIZE / 2, SIZE + 100), "海洋格不该算可通行格");
        SimPathGrid boardGrid = SimPathGrid.boardDomain(SIZE);
        assertTrue(boardGrid.find(10.5, 10.5, 20.5, 20.5).size() >= 2, "棋盘内该照常寻路");
        assertTrue(boardGrid.find(-100.5, SIZE / 2.0 + 0.5, -50.5, SIZE / 2.0 + 0.5).isEmpty(),
                "海洋格里起终点都不可通行 → 无解，不报错");
        assertTrue(boardGrid.find(10.5, 10.5, -50.5, 10.5).isEmpty(), "终点落在海洋里 → 无解");
        // 旧的「全通」默认网格不变（单测与旧调用依赖它）
        assertFalse(new SimPathGrid().find(-100.5, SIZE / 2.0 + 0.5, -50.5, SIZE / 2.0 + 0.5).isEmpty(),
                "无参 SimPathGrid 仍是全通（旧语义不变）");
    }
}
