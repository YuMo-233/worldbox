package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;

import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * {@link TerritoryClaim} 的纯 Java 测试：按格宣称、边界落在垂直平分线上、海面与山脊阻断、
 * 4 方块量化后的整块纯色、贴地高度、颜色 alpha。
 *
 * <p>顺带把工单门禁 M4-5b 的机器判据跑成真数字（Gradle 的 test 任务开了
 * {@code showStandardStreams}，输出会直接落到控制台 / {@code build/test-results}）。
 * M4-5b(a) 原判据是「每格亮度至少 3 级」—— Item 166 第 2 条要求删掉逐格抖动后，
 * 该判据反转为「同一王国内填充色只有 1 级」，见 {@link #gateM45bSingleColorAndVoronoi()}。</p>
 */
class TerritoryClaimTest {

    // 本类钉的是「填充 + 旧边界」的几何契约（顶点数、层级、贴地高度）。Item 308 的色盲辅助线型
    // 是叠在边界之上的另一层几何（更高的 AID_LIFT、近白近黑的线色），它有自己的一份测试
    // （{@link ColorBlindAidTest#aidLayerDrawsLuminousLinesOnBorders()}）。这里显式关掉，
    // 免得两套契约互相把对方的读数搅浑。
    @BeforeEach
    void aidOff() {
        ColorBlindAid.setEnabled(false);
    }

    @AfterEach
    void aidOn() {
        ColorBlindAid.setEnabled(true);
    }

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
        assertTrue(claim.geometry().quadCount() > 0, "要有填充几何");
    }

    @Test
    void everyClaimedTileIsOneFlatKingdomColor() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        int expected = TerritoryClaim.fillColor(0xFF3366CC, TerritoryClaim.ALPHA);
        int cells = 0;
        for (int gz = 0; gz < claim.gridHeight(); gz++) {
            for (int gx = 0; gx < claim.gridWidth(); gx++) {
                int color = claim.fillColorAt(gx, gz);
                if (color == 0) {
                    continue;
                }
                cells++;
                assertEquals(expected, color, "逐格亮度抖动已删：同一王国每块必须是同一个纯色 @"
                        + gx + "," + gz);
            }
        }
        assertEquals(claim.claimedCells(), cells);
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
            boolean fill = Math.abs(y - (80.0F + TerritoryClaim.LIFT)) < 0.02F;
            boolean border = Math.abs(y - (80.0F + TerritoryClaim.BORDER_LIFT)) < 0.02F;
            assertTrue(fill || border, "顶点必须贴地再抬 LIFT / BORDER_LIFT，实测 y=" + y);
        }
    }

    @Test
    void unknownHeightFallsBack() {
        SimSnapshot snapshot = snapshot(city(1, 1, 512, 512, SimRulesRadius.TIER2));
        // 按「列」给缺图：x/8 为偶数的格没高度（-1），为奇的格有高度（90）。
        // 格内采样点 4gx+1 / 4gx+3 的 x/8 恒等于 gx/2，所以「整列缺图」= 整格缺图：
        // gx/2 为偶的格子 tileTops 全部落到兜底 100，为奇的格子 tileTops = 90。
        TerritoryClaim.Height partial = (x, z) -> ((x / 8) % 2 == 0) ? -1 : 90;
        TerritoryClaim claim = TerritoryClaim.build(snapshot, partial, SIZE, SEA);
        FarGeometry geometry = claim.geometry();

        assertTrue(claim.claimedCells() > 0, "格中心有高度就能宣称");
        // Item 166 转角角片是唯一「四边形 x/z 跨度都小于一格」的几何：顶点在格内任意位置，
        // Item 509 起高度就是该格渲染顶面（tileTops）再抬 BORDER_LIFT：要么 90+，要么兜底 100+。
        boolean[] patchVertex = cornerPatchVertices(geometry);
        boolean sawFallback = false;
        for (int i = 0; i < geometry.vertexCount(); i++) {
            if (patchVertex[i]) {
                float y = geometry.positions[i * 3 + 1];
                assertTrue(Math.abs(y - (90.0F + TerritoryClaim.BORDER_LIFT)) < 0.02F
                                || Math.abs(y - (TerritoryClaim.FALLBACK_Y + TerritoryClaim.BORDER_LIFT)) < 0.02F,
                        "角片高度 = 该格渲染顶面 + BORDER_LIFT（90 或兜底 100），实测 y=" + y);
                continue;
            }
            float y = geometry.positions[i * 3 + 1];
            if (Math.abs(y - (TerritoryClaim.FALLBACK_Y + TerritoryClaim.LIFT)) < 0.02F
                    || Math.abs(y - (TerritoryClaim.FALLBACK_Y + TerritoryClaim.BORDER_LIFT)) < 0.02F) {
                sawFallback = true;
            } else {
                boolean fill = Math.abs(y - (90.0F + TerritoryClaim.LIFT)) < 0.02F;
                boolean border = Math.abs(y - (90.0F + TerritoryClaim.BORDER_LIFT)) < 0.02F;
                assertTrue(fill || border, "有高度的角必须用真值，实测 y=" + y);
            }
        }
        assertTrue(sawFallback, "没图的角必须落到兜底高度");
    }

    /** 标出转角角片的顶点：所在四边形 x/z 跨度都小于一格（窄条与填充面都正好跨一格或更长）。 */
    private static boolean[] cornerPatchVertices(FarGeometry geometry) {
        boolean[] patch = new boolean[geometry.vertexCount()];
        for (int q = 0; q < geometry.quadCount(); q++) {
            float minX = Float.MAX_VALUE;
            float maxX = -Float.MAX_VALUE;
            float minZ = Float.MAX_VALUE;
            float maxZ = -Float.MAX_VALUE;
            for (int k = 0; k < 4; k++) {
                int vertex = geometry.quadVerts[q * 4 + k];
                minX = Math.min(minX, geometry.positions[vertex * 3]);
                maxX = Math.max(maxX, geometry.positions[vertex * 3]);
                minZ = Math.min(minZ, geometry.positions[vertex * 3 + 2]);
                maxZ = Math.max(maxZ, geometry.positions[vertex * 3 + 2]);
            }
            if (maxX - minX < TerritoryClaim.CELL - 1e-3F && maxZ - minZ < TerritoryClaim.CELL - 1e-3F) {
                for (int k = 0; k < 4; k++) {
                    patch[geometry.quadVerts[q * 4 + k]] = true;
                }
            }
        }
        return patch;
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
    void rebuildIsDeterministic() {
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
    void gateM45bSingleColorAndVoronoi() {
        SimSnapshot snapshot = snapshot(
                city(1, 1, 400, 512, SimRulesRadius.TIER4),
                city(2, 2, 600, 512, SimRulesRadius.TIER4));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        // (a) 一片陆地的颜色级数（取交界附近 20×20 采样格，全在王国 1 内部）
        //     Item 166 第 2 条删掉逐格抖动后，判据反转：同一王国必须只剩 1 级颜色。
        Set<Integer> levels = new HashSet<>();
        int samples = 0;
        for (int gz = cell(492); gz < cell(532); gz++) {
            for (int gx = cell(452); gx < cell(492); gx++) {
                int color = claim.fillColorAt(gx, gz);
                if (color == 0) {
                    continue;
                }
                samples++;
                levels.add(color);
            }
        }
        assertTrue(samples > 0, "取样片里得有陆地");
        assertEquals(1, levels.size(), "同一王国只许 1 种填充色，实测 " + levels.size() + " 种");
        System.out.println("M4-5b(a) 陆地取样 " + samples + " 格，颜色级数 = " + levels.size() + " 种");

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
    void outlineModeDrawsBordersOnlyWithoutFill() {
        SimSnapshot snapshot = snapshot(
                city(1, 1, 400, 512, SimRulesRadius.TIER4),
                city(2, 2, 600, 512, SimRulesRadius.TIER4));
        TerritoryClaim claim = TerritoryClaim.build(snapshot, FLAT, SIZE, SEA);

        FarGeometry fill = claim.geometry();
        FarGeometry outline = claim.outlineGeometry();
        assertTrue(outline.quadCount() > 0, "最远视图也得画出王国界线");
        // 同色行合并后填充面已经很便宜，outline 省的是「所有填充面」；
        // 这里只判 outline 严格少于 fill（fill = 填充面 + 自己的双层边界），且填充面为 0。
        assertTrue(outline.quadCount() < fill.quadCount(),
                "只画边界必须比填充几何便宜（fill " + fill.quadCount() + " / outline " + outline.quadCount() + "）");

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
