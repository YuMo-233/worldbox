package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * 25 城改造前后的开销读数（工单 Item 166 验收 A 要求）。
 *
 * <p>刻意只用两代 {@link TerritoryClaim} 都有的 API（{@code build} / {@code claimedCells} /
 * {@code geometry}），这样同一份用例既能在当前分支跑（改造后），也能原样拿到 {@code master}
 * 上跑（改造前），两边数字才可比。</p>
 *
 * <p>读数口径：{@code build} 的总耗时（20 次取中位），加声称块数、四边形总数（填充 + 边界）、
 * 顶点数。旧版「采样格」就是 2 格一格、每格一个 quad，所以 quads 直接比块数。</p>
 */
class TerritoryBuildCostTest {

    private static final int SIZE = 1024;
    private static final int SEA_LEVEL = 66;
    private static final int CITIES = 25;
    private static final int REPEATS = 20;

    @Test
    void reportBuildCostForTwentyFiveCities() {
        List<SimSnapshot.PolityInfo> polities = new ArrayList<>();
        List<SimSnapshot.CityInfo> cities = new ArrayList<>();
        for (int i = 0; i < CITIES; i++) {
            int polityId = i % 8 + 1;
            polities.add(new SimSnapshot.PolityInfo(polityId, "国" + polityId,
                    0xFF3366CC, polityId, 1, 7));
            // 5×5 网格、间距 191 格（> 建城最小间距 100）、一级城半径 40：
            // 这是按 item86 G113「25 城 = 31217 采样格」反推的同一量级场景，便于前后对照。
            int x = 130 + i % 5 * 191;
            int z = 130 + (i / 5) * 191;
            int radius = 40;
            cities.add(new SimSnapshot.CityInfo(i + 1, polityId, "城" + (i + 1), x, z,
                    76, 100, 7, 60, 20, 4, 1, radius));
        }
        SimSnapshot snapshot = new SimSnapshot(0L, 0, SIZE, 0L, SimSnapshot.SELECT_NONE,
                0, true, true, true, true, polities, cities, List.of());
        TerritoryClaim.Height flat = (x, z) -> 100;

        // 预热：让 JIT 先把热路径编译完，再计时
        for (int i = 0; i < 5; i++) {
            TerritoryClaim.build(snapshot, flat, SIZE, SEA_LEVEL);
        }

        long[] times = new long[REPEATS];
        TerritoryClaim last = null;
        for (int i = 0; i < REPEATS; i++) {
            long start = System.nanoTime();
            last = TerritoryClaim.build(snapshot, flat, SIZE, SEA_LEVEL);
            times[i] = System.nanoTime() - start;
        }
        java.util.Arrays.sort(times);
        FarGeometry geometry = last.geometry();
        System.out.println("[G-item166] 25 城 build 读数：门 " + TerritoryClaim.CELL
                + " 格 / 城 " + CITIES
                + " | 声称块 = " + last.claimedCells()
                + "（" + (long) last.claimedCells() * TerritoryClaim.CELL * TerritoryClaim.CELL + " 方块）"
                + " | 四边形 = " + geometry.quadCount()
                + " | 顶点 = " + geometry.vertexCount()
                + " | 耗时中位 = " + times[times.length / 2] / 1_000_000 + " ms（" + REPEATS + " 次）");
    }
}