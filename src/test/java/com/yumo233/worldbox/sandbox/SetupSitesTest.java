package com.yumo233.worldbox.sandbox;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.SimRules;

/**
 * 选点合法性的纯逻辑测试（M6-3）。
 *
 * <p>全部不碰 Minecraft：地形用 {@code int[]} 假数据，城市用扁平 {@code {x0,z0,x1,z1,…}} 数组。
 * 五种原因码各一条，外加工单点名的两个边界值：正好 {@code settleMinDistance} 不算太近，
 * 正好 {@code MAX_SLOPE_STEP} 不算陡。</p>
 */
class SetupSitesTest {

    private static final int SIZE = 64;
    private static final int SEA = 66;
    private static final int SPACING = 100;

    /** 一整片平地（全部 y=70），没有城。 */
    private static int[] flat() {
        int[] heights = new int[SIZE * SIZE];
        java.util.Arrays.fill(heights, 70);
        return heights;
    }

    private static int[] cities(int... coords) {
        return coords;
    }

    // ---------------------------------------------------------------- 五种原因码

    @Test
    void ok_on_flat_ground() {
        assertEquals(SetupSites.Reason.OK,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(flat()), cities()));
    }

    @Test
    void out_of_bounds() {
        assertEquals(SetupSites.Reason.OUT_OF_BOUNDS,
                SetupSites.classify(-1, 20, SIZE, SEA, SPACING, height(flat()), cities()));
        assertEquals(SetupSites.Reason.OUT_OF_BOUNDS,
                SetupSites.classify(20, SIZE, SIZE, SEA, SPACING, height(flat()), cities()));
    }

    @Test
    void water_is_below_sea_level() {
        int[] heights = flat();
        heights[20 * SIZE + 20] = SEA - 1;
        assertEquals(SetupSites.Reason.WATER,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(heights), cities()));
        // 正好等于海平面算陆地（工单口径：水 = 低于海平面）。
        // 注意四邻还是 70，得把邻格一起压到 66，否则先撞 TOO_STEEP 这条分支。
        heights[20 * SIZE + 20] = SEA;
        for (int[] nb : new int[][]{{21, 20}, {19, 20}, {20, 21}, {20, 19}}) {
            heights[nb[1] * SIZE + nb[0]] = SEA;
        }
        assertEquals(SetupSites.Reason.OK,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(heights), cities()));
    }

    @Test
    void too_steep_when_neighbour_delta_exceeds_step() {
        int[] heights = flat();
        // 东邻比这儿高 4 格 → 陡
        heights[20 * SIZE + 21] = 70 + SimRules.MAX_SLOPE_STEP + 1;
        assertEquals(SetupSites.Reason.TOO_STEEP,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(heights), cities()));
    }

    @Test
    void too_near_to_existing_city() {
        // 城在 (100,20)，落点 (20,20)：距离 80 < 100 → 太近
        assertEquals(SetupSites.Reason.TOO_NEAR,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(flat()), cities(100, 20)));
    }

    // ---------------------------------------------------------------- 边界值

    @Test
    void exactly_settle_min_distance_is_legal() {
        // 距离正好 100：平方距 = 10000，不小于 10000，所以不算太近
        int[] heights = flat();
        assertEquals(SetupSites.Reason.OK,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(heights), cities(120, 20)));
        // 差一格就太近
        assertEquals(SetupSites.Reason.TOO_NEAR,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(heights), cities(119, 20)));
    }

    @Test
    void exactly_max_slope_step_is_legal() {
        int[] heights = flat();
        heights[20 * SIZE + 21] = 70 + SimRules.MAX_SLOPE_STEP;
        assertEquals(SetupSites.Reason.OK,
                SetupSites.classify(20, 20, SIZE, SEA, SPACING, height(heights), cities()),
                "高差正好 " + SimRules.MAX_SLOPE_STEP + " 要算合法（工单 M6-3 边界值）");
    }

    @Test
    void edge_cell_does_not_become_steep_because_of_out_of_sandbox_neighbour() {
        assertEquals(SetupSites.Reason.OK,
                SetupSites.classify(0, 0, SIZE, SEA, SPACING, height(flat()), cities()),
                "沙盘边上的格子没有西/北邻，不该因此判成坡太陡");
    }

    // ---------------------------------------------------------------- 栅格

    @Test
    void grid_size_matches_sample_step() {
        SetupSites.Grid grid = SetupSites.buildGrid(1024, SEA, SPACING, new int[1024 * 1024], cities());
        assertEquals(128, grid.width(), "1024 盘每 8 格采样 = 128×128");
        assertEquals(128 * 128, grid.cells().length);
        assertEquals(0.0D, grid.legalFraction(), 1e-9, "全 0 高度都是水，合法格应为 0");
    }

    @Test
    void grid_reason_at_round_trips_world_coordinates() {
        int[] heights = flat();
        SetupSites.Grid grid = SetupSites.buildGrid(SIZE, SEA, SPACING, heights, cities());
        assertEquals(SetupSites.Reason.OK, grid.reasonAt(16, 24));
        assertEquals(SetupSites.Reason.OUT_OF_BOUNDS, grid.reasonAt(-1, 0));
        assertEquals(SetupSites.Reason.OUT_OF_BOUNDS, grid.reasonAt(SIZE, 0));
        assertEquals(1.0D, grid.legalFraction(), 1e-9);
    }

    // ---------------------------------------------------------------- 三国选址

    @Test
    void plan_triangle_is_deterministic_for_same_seed() {
        SetupSites.Grid grid = SetupSites.buildGrid(1024, SEA, SPACING, flat1024(), cities());
        int[][] a = SetupSites.planTriangle(12345L, grid, 3, SPACING);
        int[][] b = SetupSites.planTriangle(12345L, grid, 3, SPACING);
        assertNotNull(a);
        assertNotNull(b);
        for (int i = 0; i < 3; i++) {
            assertEquals(a[i][0], b[i][0], "同 seed 第 " + i + " 座的 x 必须一致");
            assertEquals(a[i][1], b[i][1], "同 seed 第 " + i + " 座的 z 必须一致");
        }
    }

    @Test
    void plan_triangle_spacing_and_legality_for_many_seeds() {
        SetupSites.Grid grid = SetupSites.buildGrid(1024, SEA, SPACING, flat1024(), cities());
        long[] seeds = {12345L, 1L, 2L, 777L, 20261205L, -9L, 0x57424D32L};
        for (long seed : seeds) {
            int[][] sites = SetupSites.planTriangle(seed, grid, 3, SPACING);
            assertNotNull(sites, "seed " + seed + " 应当能放下 3 座城");
            for (int i = 0; i < sites.length; i++) {
                assertEquals(SetupSites.Reason.OK, grid.reasonAt(sites[i][0], sites[i][1]),
                        "seed " + seed + " 第 " + i + " 座必须落在合法格上");
                for (int j = i + 1; j < sites.length; j++) {
                    double distance = Math.hypot(sites[i][0] - sites[j][0], sites[i][1] - sites[j][1]);
                    assertTrue(distance >= SPACING,
                            "seed " + seed + " 第 " + i + "/" + j + " 座只隔了 " + distance + " 格");
                }
            }
        }
    }

    @Test
    void plan_triangle_returns_null_when_board_too_small() {
        // 128 盘、间距 500：不可能放下 3 座
        int[] heights = new int[128 * 128];
        java.util.Arrays.fill(heights, 70);
        SetupSites.Grid grid = SetupSites.buildGrid(128, SEA, 500, heights, cities());
        assertNull(SetupSites.planTriangle(12345L, grid, 3, 500));
    }

    // ---------------------------------------------------------------- 提示文案

    @Test
    void hints_cover_all_reasons() {
        // item 175：这里只认键（译文在语言文件里，客户端才解析），五种原因一个不少
        assertEquals("worldbox.setup.hint.ok", SetupSites.hintKey(SetupSites.Reason.OK));
        assertEquals("worldbox.setup.hint.out_of_bounds", SetupSites.hintKey(SetupSites.Reason.OUT_OF_BOUNDS));
        assertEquals("worldbox.setup.hint.water", SetupSites.hintKey(SetupSites.Reason.WATER));
        assertEquals("worldbox.setup.hint.too_steep", SetupSites.hintKey(SetupSites.Reason.TOO_STEEP));
        assertEquals("worldbox.setup.hint.too_near", SetupSites.hintKey(SetupSites.Reason.TOO_NEAR));
        assertEquals(37, SetupSites.hintDistance(37, SPACING));
        assertEquals(SPACING, SetupSites.hintDistance(-1, SPACING));
    }

    // ---------------------------------------------------------------- 工具

    /** 把行优先的 int[] 包成 {@link SetupSites.Height}；越界返回 -1（深水）。 */
    private static SetupSites.Height height(int[] topSolid) {
        return (x, z) -> (x < 0 || z < 0 || x >= SIZE || z >= SIZE) ? -1 : topSolid[z * SIZE + x];
    }

    private static int[] flat1024() {
        int[] heights = new int[1024 * 1024];
        java.util.Arrays.fill(heights, 70);
        return heights;
    }
}
