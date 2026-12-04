package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * {@link TerritoryClaim} 的纯 Java 测试：按格宣称、边界落在垂直平分线上、海面与山脊阻断、
 * 每格亮度抖动、贴地高度、颜色 alpha。
 *
 * <p>顺带把工单门禁 M4-5b 的两条机器判据跑成真数字（Gradle 的 test 任务开了
 * {@code showStandardStreams}，输出会直接落到控制台 / {@code build/test-results}）。</p>
 */
class TerritoryClaimTest {

    private static final int SIZE = 1024;
    private static final int SEA = 66;
    /** 平地：沙盘地面钉在 100。 */
    private static final TerritoryClaim.Height FLAT = (x, z) -> 100;

    @Test
    void claimsCellsAroundCityAndLeavesWilderness() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER4));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        assertEquals(SIZE / TerritoryClaim.CELL, claim.gridWidth());
        assertTrue(claim.claimedCells() > 0, "城里得有疆域");
        assertEquals(1, claim.ownerAt(cell(512), cell(512)), "城中心那格必须归国 1");
        assertEquals(TerritoryClaim.UNCLAIMED, claim.ownerAt(0, 0), "远处荒野不许染色");
        assertTrue(claim.geometry().quadCount() >= claim.claimedCells(),
                "每格至少一个四边形（边界条只会更多）");
    }

    @Test
    void territoryIsPerCellQuadsNotOneBigPolygon() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        assertEquals(claim.claimedCells(), countFillQuads(claim),
                "填充四边形必须是一格一个，不许合并成大片");
    }

    @Test
    void boundaryFollowsPerpendicularBisector() {
        // 两座四级城（半径 130）相距 200：垂直平分线在 x=500，两城都盖得住
        SimSnapshot snapshot = snapshot(
                city(1, 1, 400, 512, SimRulesRadius.TIER4),
                city(2, 2, 600, 512, SimRulesRadius.TIER4));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        List<Integer> deviations = new ArrayList<>();
        // 取 20 行，z 全部落在两城半径内（最远 24 格 → 102.8 < 107 的噪声下限），只看交界位置
        for (int gz = cell(488); gz <= cell(536); gz++) {
            int crossing = -1;
            for (int gx = cell(270); gx < cell(730); gx++) {
                if (claim.ownerAt(gx, gz) == 2) {
                    crossing = gx;
                    break;
                }
            }
            assertTrue(crossing > 0, "z 格 " + gz + " 这一行没找到两个王国的交界");
            double cellCenterX = (crossing + 0.5) * TerritoryClaim.CELL;
            deviations.add((int) Math.round(Math.abs(cellCenterX - 500.0) / TerritoryClaim.CELL));
        }
        int max = deviations.stream().mapToInt(Integer::intValue).max().orElse(99);
        assertTrue(max <= 2, "交界必须贴着垂直平分线才算 Voronoi，实测最大偏差 " + max + " 格");
    }

    @Test
    void waterIsNeverClaimed() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER4));
        // 整片都是水面（高度正好等于海平面）
        TerritoryClaim claim = TerritoryClaim.build(snapshot, (x, z) -> SEA, SIZE, SEA);
        assertEquals(0, claim.claimedCells());
        assertEquals(0, claim.geometry().quadCount());
    }

    @Test
    void ridgeBlocksClaimButNearSideStillClaimed() {
        SimSnapshot snapshot = snapshot(city(1, 1, 400, 512, SimRulesRadius.TIER4));
        // x∈[470,474] 一道 20 格高的墙
        TerritoryClaim.Height walls = (x, z) -> (x >= 470 && x <= 474) ? 120 : 100;
        TerritoryClaim claim = TerritoryClaim.build(snapshot, walls, SIZE, SEA);

        assertEquals(1, claim.ownerAt(450 / TerritoryClaim.CELL, 512 / TerritoryClaim.CELL),
                "墙这一侧的近处必须归王国");
        assertEquals(TerritoryClaim.UNCLAIMED, claim.ownerAt(500 / TerritoryClaim.CELL, 512 / TerritoryClaim.CELL),
                "墙另一侧即使距离够近也要被山脊挡住");
    }

    @Test
    void edgeIsNoisyNotACircle() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        int min = Integer.MAX_VALUE;
        int max = Integer.MIN_VALUE;
        int centerCell = 512 / TerritoryClaim.CELL;
        // 沿 +x 方向量 32 行的宣称尽头
        for (int gz = centerCell - 16; gz < centerCell + 16; gz++) {
            int reach = 0;
            for (int gx = centerCell; gx < claim.gridWidth() && claim.ownerAt(gx, gz) == 1; gx++) {
                reach++;
            }
            min = Math.min(min, reach);
            max = Math.max(max, reach);
        }
        assertTrue(max - min >= 1, "外缘必须有噪声起伏，不能是圆弧（实测幅度 " + (max - min) + " 格）");
    }

    @Test
    void verticesSitOnTerrainPlusLift() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, (x, z) -> 80, SIZE, SEA);
        FarGeometry geometry = claim.geometry();

        for (int i = 0; i < geometry.vertexCount(); i++) {
            float y = geometry.positions[i * 3 + 1];
            assertEquals(80.0F + TerritoryClaim.LIFT, y, 0.02F, "顶点必须贴地再抬 0.08");
        }
    }

    @Test
    void unknownHeightFallsBack() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        // 采样格中心有高度（90），格子四角没图 → 顶点用兜底 100
        TerritoryClaim.Height partial = (x, z) -> (x % TerritoryClaim.CELL == 0 || z % TerritoryClaim.CELL == 0)
                ? -1 : 90;
        TerritoryClaim claim = TerritoryClaim.build(snapshot, partial, SIZE, SEA);
        FarGeometry geometry = claim.geometry();

        assertTrue(claim.claimedCells() > 0, "格中心有高度就能宣称");
        boolean sawFallback = false;
        for (int i = 0; i < geometry.vertexCount(); i++) {
            float y = geometry.positions[i * 3 + 1];
            if (Math.abs(y - (TerritoryClaim.FALLBACK_Y + TerritoryClaim.LIFT)) < 0.02F) {
                sawFallback = true;
            } else {
                assertEquals(90.0F + TerritoryClaim.LIFT, y, 0.02F, "有高度的角必须用真值");
            }
        }
        assertTrue(sawFallback, "没图的角必须落到兜底高度");
    }

    @Test
    void fillColorKeepsAlphaAndKingdomHue() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);
        int color = claim.fillColorAt(cell(512), cell(512));

        assertEquals(TerritoryClaim.ALPHA, (color >>> 24) & 0xFF, "alpha 必须正好 0.30");
        int red = color & 0xFF;
        assertTrue(red >= 0x33 * 0.9 && red <= 0x33 * 1.1, "红色通道必须还是王国色那条色系");
        assertEquals(0, claim.fillColorAt(0, 0), "无主格没有颜色");
    }

    @Test
    void jitterIsDeterministic() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        TerritoryClaim first = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);
        TerritoryClaim second = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);
        for (int gz = cell(500); gz < cell(524); gz++) {
            for (int gx = cell(500); gx < cell(524); gx++) {
                assertEquals(first.ownerAt(gx, gz), second.ownerAt(gx, gz));
                assertEquals(first.fillColorAt(gx, gz), second.fillColorAt(gx, gz),
                        "同一份快照重算必须一模一样，否则每次重建都闪");
            }
        }
    }

    @Test
    void emptyCitiesProduceNothing() {
        SimSnapshot empty = snapshot();
        TerritoryClaim claim = TerritoryClaim.build(empty, FLAT, SIZE, SEA);
        assertEquals(0, claim.claimedCells());
        assertEquals(0, claim.geometry().quadCount());

        TerritoryClaim zeroRadius = TerritoryClaim.build(
                snapshot(city(1, 1, 512, 512, 0)), FLAT, SIZE, SEA);
        assertEquals(0, zeroRadius.claimedCells(), "半径 0 的城不宣称");
    }

    // ------------------------------------------------------------------ M4-5b 门禁

    @Test
    void gateM45bJitterAndVoronoi() {
        SimSnapshot snapshot = snapshot(
                city(1, 1, 400, 512, SimRulesRadius.TIER4),
                city(2, 2, 600, 512, SimRulesRadius.TIER4));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        // (a) 一片陆地的亮度级数（取交界附近 20×20 采样格）
        Set<Integer> levels = new HashSet<>();
        int samples = 0;
        for (int gz = cell(492); gz < cell(532); gz++) {
            for (int gx = cell(452); gx < cell(492); gx++) {
                int color = claim.fillColorAt(gx, gz);
                if (color == 0) {
                    continue;
                }
                samples++;
                int red = color & 0xFF;
                int green = (color >>> 8) & 0xFF;
                int blue = (color >>> 16) & 0xFF;
                levels.add(red + green + blue);
            }
        }
        assertTrue(samples > 0, "取样片里得有陆地");
        assertTrue(levels.size() >= 3, "抖动 + 深浅两档必须造出至少 3 级亮度，实测 " + levels.size() + " 级");
        System.out.println("M4-5b(a) 陆地取样 " + samples + " 格，亮度级数 = " + levels.size() + " 种");

        // (b) 20 个相邻格对，交界位置与「两城垂直平分线 x=500」的偏差
        List<Integer> deviations = new ArrayList<>();
        for (int gz = cell(488); gz <= cell(536); gz++) {
            int crossing = -1;
            for (int gx = cell(270); gx < cell(730); gx++) {
                if (claim.ownerAt(gx, gz) == 2) {
                    crossing = gx;
                    break;
                }
            }
            assertNotEquals(-1, crossing, "找不到交界");
            double cellCenterX = (crossing + 0.5) * TerritoryClaim.CELL;
            int deviation = (int) Math.round(Math.abs(cellCenterX - 500.0) / TerritoryClaim.CELL);
            deviations.add(deviation);
            // 跳变点两侧必须真的不同国
            assertEquals(1, claim.ownerAt(crossing - 1, gz));
            assertEquals(2, claim.ownerAt(crossing, gz));
        }
        deviations.sort(Integer::compareTo);
        double median = (deviations.get(9) + deviations.get(10)) / 2.0;
        assertTrue(median <= 2.0, "交界与垂直平分线的偏差中位数必须 ≤ 2 采样格，实测 " + median);
        System.out.println("M4-5b(b) " + deviations.size() + " 个交界格对，偏差中位数 = " + median
                + " 采样格（上限 2），最大 " + deviations.get(deviations.size() - 1));
    }

    @Test
    void toneBandsSplitKingdomIntoLightAndDark() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        int light = 0;
        int dark = 0;
        for (int gz = cell(480); gz < cell(544); gz++) {
            for (int gx = cell(480); gx < cell(544); gx++) {
                int color = claim.fillColorAt(gx, gz);
                if (color == 0) {
                    continue;
                }
                int sum = (color & 0xFF) + ((color >>> 8) & 0xFF) + ((color >>> 16) & 0xFF);
                // 王国色 0xFF3366CC → 深色基准 0x33+0x66+0xCC = 0x165 = 357（±4% 抖动）
                if (sum > 357 * 1.08F) {
                    light++;
                } else {
                    dark++;
                }
            }
        }
        assertTrue(light > 0 && dark > 0, "同王国必须有深浅两档（浅 " + light + " / 深 " + dark + "）");
        double share = light / (double) (light + dark);
        assertTrue(share > 0.10 && share < 0.30,
                "浅色（已宣称未同化）约占 1/5，实测 " + Math.round(share * 100) + "%");
        System.out.println("M4-5b(c) 深浅两档：浅 " + light + " 格 / 深 " + dark + " 格，浅色占比 "
                + Math.round(share * 100) + "%");
    }

    @Test
    void outlineModeDrawsBordersOnlyWithoutFill() {
        SimSnapshot snapshot = snapshot(
                city(1, 1, 400, 512, SimRulesRadius.TIER4),
                city(2, 2, 600, 512, SimRulesRadius.TIER4));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        FarGeometry fill = claim.geometry();
        FarGeometry outline = claim.outlineGeometry();
        assertTrue(outline.quadCount() > 0, "最远视图也得画出王国界线");
        assertTrue(outline.quadCount() * 4 < fill.quadCount(),
                "只画边界必须明显省顶点（fill " + fill.quadCount() + " / outline " + outline.quadCount() + "）");

        int fillQuads = countFillQuads(claim);
        assertEquals(0, countFillQuads(outline), "outline 里不许出现填充面");
        assertTrue(fill.quadCount() > fillQuads, "fill 里必须同时有填充面和边界条");
    }

    // ------------------------------------------------------------------ 工具

    /** 填充四边形数 = 四边形总数 − 边界条数；用顶点色 alpha 区分两类。 */
    private static int countFillQuads(TerritoryClaim claim) {
        return countFillQuads(claim.geometry());
    }

    private static int countFillQuads(FarGeometry geometry) {
        int fill = 0;
        for (int q = 0; q < geometry.quadCount(); q++) {
            int vertex = geometry.quadVerts[q * 4];
            int alpha = (geometry.colors[vertex] >>> 24) & 0xFF;
            if (alpha == TerritoryClaim.ALPHA) {
                fill++;
            }
        }
        return fill;
    }

    /** 方块坐标 → 采样格下标（取该坐标落进的那一格）。 */
    private static int cell(int block) {
        return block / TerritoryClaim.CELL;
    }

    private static SimSnapshot snapshot(SimSnapshot.CityInfo... cities) {
        List<SimSnapshot.PolityInfo> polities = List.of(
                new SimSnapshot.PolityInfo(1, "赤", 0xFF3366CC, 1, 1, 7),
                new SimSnapshot.PolityInfo(2, "青", 0xFFCC6633, 2, 1, 7));
        List<SimSnapshot.ArmyInfo> armies = List.of();
        return new SimSnapshot(0L, 0, SIZE, 0L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                polities, List.of(cities), armies);
    }

    private static SimSnapshot.CityInfo city(int id, int polityId, int x, int z, int radius) {
        return new SimSnapshot.CityInfo(id, polityId, "城" + id, x, z, 76, 100, 7, 60, 20, 4, 1, radius);
    }

    /** 方便读：和 SimRules.territoryRadiusForTier 对齐的半径常量。 */
    private static final class SimRulesRadius {
        static final int TIER2 = 60;
        static final int TIER4 = 130;
    }
}
