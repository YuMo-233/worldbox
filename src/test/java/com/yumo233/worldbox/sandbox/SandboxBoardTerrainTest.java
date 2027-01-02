package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;

class SandboxBoardTerrainTest {
    private static final long[] SEEDS = {0L, 1L, 44620261210L, Long.MIN_VALUE + 1};

    @Test
    void eachBoardKeepsTheRiverAndLakesConnectedAndLeavesRoomToCrossByLand() {
        for (int size : new int[] {128, 129, 512, 1024, 2048}) {
            for (long seed : SEEDS) {
                String board = "边长=" + size + " 种子=" + seed;
                SandboxBoardTerrain terrain = new SandboxBoardTerrain(seed, size);
                boolean[] water = new boolean[size * size];
                short[] heights = new short[water.length];
                int waterCount = 0;
                for (int z = 0; z < size; z++) {
                    for (int x = 0; x < size; x++) {
                        int top = terrain.topSolidAt(x, z);
                        heights[z * size + x] = (short) top;
                        water[z * size + x] = top < SandboxParams.SEA_LEVEL;
                        if (top < SandboxParams.SEA_LEVEL) {
                            waterCount++;
                            assertTrue(top <= SandboxParams.SEA_LEVEL - 2, board);
                            assertTrue(x > 0 && x < size - 1 && z > 0 && z < size - 1, board);
                        }
                    }
                }

                assertTrue(waterCount >= water.length * 0.05 && waterCount <= water.length * 0.21,
                        board + " 水域面积=" + waterCount);
                assertTrue(largestComponent(water, size, true) >= waterCount * 0.995, board + " 出现散碎水格");
                assertTrue(largestComponent(water, size, false) >= (water.length - waterCount) * 0.99,
                        board + " 陆地被水切断");
                assertTrue(largestComponent(settleable(heights, size), size, true) >= (water.length - waterCount) * 0.80,
                        board + " 缓坡陆地不足，无法跨区行军");
            }
        }
    }

    @Test
    void eachSeedGivesSixSubstantialLandBiomesAndChangesTheMapRepeatably() {
        for (int size : new int[] {512, 1024}) {
            long prior = Long.MIN_VALUE;
            for (long seed : SEEDS) {
                SandboxBoardTerrain terrain = new SandboxBoardTerrain(seed, size);
                SandboxBoardTerrain same = new SandboxBoardTerrain(seed, size);
                int[] regions = new int[SandboxBoardTerrain.Biome.values().length];
                int quarts = size / 4;
                byte[] biomeGrid = new byte[quarts * quarts];
                long fingerprint = 1;
                long repeated = 1;
                for (int z = 2; z < size; z += 4) {
                    for (int x = 2; x < size; x += 4) {
                        var biome = terrain.biomeAtQuart(x >> 2, z >> 2);
                        regions[biome.ordinal()]++;
                        biomeGrid[(z >> 2) * quarts + (x >> 2)] = (byte) biome.ordinal();
                        fingerprint = fingerprint * 31 + terrain.topSolidAt(x, z) * 7L + biome.ordinal();
                        repeated = repeated * 31 + same.topSolidAt(x, z) * 7L + same.biomeAtQuart(x >> 2, z >> 2).ordinal();
                    }
                }
                for (var biome : SandboxBoardTerrain.Biome.values()) {
                    String kind = "边长=" + size + " 种子=" + seed + " 群系=" + biome;
                    int area = regions[biome.ordinal()];
                    assertTrue(area >= biomeGrid.length * 0.04, kind + " 面积=" + area);
                    boolean[] mask = new boolean[biomeGrid.length];
                    for (int i = 0; i < biomeGrid.length; i++) {
                        mask[i] = biomeGrid[i] == biome.ordinal();
                    }
                    assertTrue(largestComponent(mask, quarts, true) >= area * 0.70, kind + " 群系过碎");
                }
                assertEquals(fingerprint, repeated);
                assertNotEquals(prior, fingerprint);
                prior = fingerprint;
            }
        }
    }

    @Test
    void cachedBiomesMatchOriginalSamplingIncludingBoardEdges() {
        int[] sizes = {128, 129, 130, 131, 2048};
        long[] seeds = {0L, 44620261210L};
        // 缓存前按行扫描群系得到的指纹，包含两侧边界采样。
        long[][] original = {
                {-8809914209843642856L, 6547844154767329743L},
                {-5079048169362126406L, 6574720350355655522L},
                {3422038529650648203L, -447882810021417510L},
                {-3139942438519320805L, -480755338062062317L},
                {2602149034945851030L, -8747589783044405919L}
        };
        for (int i = 0; i < sizes.length; i++) {
            int edge = sizes[i] / 4;
            for (int j = 0; j < seeds.length; j++) {
                var terrain = new SandboxBoardTerrain(seeds[j], sizes[i]);
                long fingerprint = 1;
                for (int z = -1; z <= edge; z++) {
                    for (int x = -1; x <= edge; x++) {
                        fingerprint = 31 * fingerprint + terrain.biomeAtQuart(x, z).ordinal();
                    }
                }
                assertEquals(original[i][j], fingerprint, "边长=" + sizes[i] + " 种子=" + seeds[j]);
                for (int quart = -1; quart <= edge; quart++) {
                    assertEquals(terrain.biomeAtQuart(-1, quart), terrain.biomeAtQuart(Integer.MIN_VALUE, quart));
                    assertEquals(terrain.biomeAtQuart(edge, quart), terrain.biomeAtQuart(Integer.MAX_VALUE, quart));
                    assertEquals(terrain.biomeAtQuart(quart, -1), terrain.biomeAtQuart(quart, Integer.MIN_VALUE));
                    assertEquals(terrain.biomeAtQuart(quart, edge), terrain.biomeAtQuart(quart, Integer.MAX_VALUE));
                }
            }
        }
    }

    private static boolean[] settleable(short[] heights, int size) {
        boolean[] result = new boolean[heights.length];
        int slope = SimRules.MAX_SLOPE_STEP;
        for (int i = 0; i < heights.length; i++) {
            int top = heights[i];
            result[i] = top >= SandboxParams.SEA_LEVEL
                    && (i % size == 0 || Math.abs(top - heights[i - 1]) < slope)
                    && (i % size == size - 1 || Math.abs(top - heights[i + 1]) < slope)
                    && (i < size || Math.abs(top - heights[i - size]) < slope)
                    && (i >= heights.length - size || Math.abs(top - heights[i + size]) < slope);
        }
        return result;
    }

    private static int largestComponent(boolean[] water, int size, boolean wet) {
        boolean[] visited = new boolean[water.length];
        int[] queue = new int[water.length];
        int largest = 0;
        for (int start = 0; start < water.length; start++) {
            if (visited[start] || water[start] != wet) {
                continue;
            }
            int count = enqueue(water, visited, wet, queue, 0, start);
            for (int head = 0; head < count; head++) {
                int index = queue[head];
                if (index % size > 0) {
                    count = enqueue(water, visited, wet, queue, count, index - 1);
                }
                if (index % size < size - 1) {
                    count = enqueue(water, visited, wet, queue, count, index + 1);
                }
                if (index >= size) {
                    count = enqueue(water, visited, wet, queue, count, index - size);
                }
                if (index < water.length - size) {
                    count = enqueue(water, visited, wet, queue, count, index + size);
                }
            }
            largest = Math.max(largest, count);
        }
        return largest;
    }

    private static int enqueue(boolean[] water, boolean[] visited, boolean wet, int[] queue, int count, int index) {
        if (visited[index] || water[index] != wet) {
            return count;
        }
        visited[index] = true;
        queue[count] = index;
        return count + 1;
    }
}
