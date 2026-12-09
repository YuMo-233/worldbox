package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.TerritoryClaim;
import com.yumo233.worldbox.far.FarGeometry;
import com.yumo233.worldbox.net.SimSnapshot;

/**
 * {@link WarArtGeometry} 的纯 Java 测试（item 104）：战线只画交战双方接壤段、
 * 血迹按生存期淡出、行军虚线真的断开。
 */
class WarArtGeometryTest {

    private static final int SIZE = 512;
    private static final int SEA = 0;
    private static final TerritoryClaim.Height FLAT = (x, z) -> 100;
    private static final long LIFETIME = 10_000_000_000L;

    private static final List<SimSnapshot.PolityInfo> POLITIES = List.of(
            new SimSnapshot.PolityInfo(1, "甲", 0xFF3366CC, 10, 1, 100),
            new SimSnapshot.PolityInfo(2, "乙", 0xFFCC6633, 11, 1, 100),
            new SimSnapshot.PolityInfo(3, "丙", 0xFF33CC66, 12, 1, 100));

    private static SimSnapshot snapshot(List<SimSnapshot.WarInfo> wars) {
        return new SimSnapshot(1L, 1, SIZE, 10L,
                SimSnapshot.SELECT_NONE, 0, true, true, true, true, true, true, true, true, 1,
                POLITIES,
                List.of(new SimSnapshot.CityInfo(10, 1, "甲城", 60, 60, 100, 100, 50, 60, 1, 1, 0, 160),
                        new SimSnapshot.CityInfo(11, 2, "乙城", 156, 60, 100, 100, 50, 60, 1, 1, 0, 160)),
                List.of(), List.of(), 0, List.of(), wars, List.of());
    }

    @Test
    void frontlineOnlyBetweenWarringNeighbours() {
        TerritoryClaim claim = TerritoryClaim.build(snapshot(List.of()), FLAT, SIZE, SEA);
        assertTrue(claim.claimedCells() > 0, "两座城的疆域必须先算出来");

        FarGeometry peace = WarArtGeometry.frontline(snapshot(List.of()), claim, FLAT);
        assertEquals(0, peace.quadCount(), "没有交战对就没有战线");

        SimSnapshot war = snapshot(List.of(new SimSnapshot.WarInfo(1, 2)));
        FarGeometry frontline = WarArtGeometry.frontline(war, claim, FLAT);
        assertTrue(frontline.quadCount() > 0, "交战的甲乙接壤处必须描红");

        // 战线必须在两国势力交界附近（x 约 108，两城中点），不能跑遍全图
        float minX = Float.MAX_VALUE;
        float maxX = -Float.MAX_VALUE;
        for (int i = 0; i < frontline.positions.length; i += 3) {
            minX = Math.min(minX, frontline.positions[i]);
            maxX = Math.max(maxX, frontline.positions[i]);
        }
        assertTrue(minX > 80.0F && maxX < 136.0F,
                "战线只能落在两国边界附近，实测 x ∈ [" + minX + ", " + maxX + "]");

        SimSnapshot unrelated = snapshot(List.of(new SimSnapshot.WarInfo(1, 3)));
        assertEquals(0, WarArtGeometry.frontline(unrelated, claim, FLAT).quadCount(),
                "交战的是甲丙、甲乙不接壤时不许描红");
    }

    @Test
    void bloodFadesOutWithinLifetime() {
        long born = 1_000_000_000L;
        WarArtGeometry.Trace trace = new WarArtGeometry.Trace(1L, 60, 60, born, false);

        FarGeometry fresh = WarArtGeometry.blood(List.of(trace), born, LIFETIME, FLAT);
        assertEquals(35, fresh.quadCount(), "每场战斗 3 大 + 32 小 = 35 个血点");
        int freshAlpha = fresh.colors[0] >>> 24;
        assertTrue(freshAlpha > 180, "刚打完的血迹要够浓：" + freshAlpha);

        FarGeometry half = WarArtGeometry.blood(List.of(trace), born + LIFETIME / 2, LIFETIME, FLAT);
        int halfAlpha = half.colors[0] >>> 24;
        assertTrue(halfAlpha > 60 && halfAlpha < freshAlpha, "5 秒时半淡：" + halfAlpha);

        FarGeometry expired = WarArtGeometry.blood(List.of(trace), born + LIFETIME, LIFETIME, FLAT);
        assertEquals(0, expired.quadCount(), "满 10 秒血迹必须归零");
    }

    /** 取证开关（Item 104 z-fight）：钉住衰减时钟后，同一个痕迹在不同 nowNanos 下 alpha 必须一致；
     *  解冻后必须重新随真实时刻变淡 —— 否则「两帧对比」测的是时间差而不是空间抖动。 */
    @Test
    void frozenClockKeepsAlphaStable() {
        long born = 1_000_000_000L;
        WarArtGeometry.Trace trace = new WarArtGeometry.Trace(4L, 60, 60, born, false);
        try {
            WarArtGeometry.setFrozenClock(born + LIFETIME / 4);
            FarGeometry a = WarArtGeometry.blood(List.of(trace), born + LIFETIME / 4, LIFETIME, FLAT);
            FarGeometry b = WarArtGeometry.blood(List.of(trace), born + LIFETIME / 2, LIFETIME, FLAT);
            assertEquals(a.quadCount(), b.quadCount(), "冻结后四边形数不该变");
            assertTrue(a.quadCount() > 0, "冻结时刻的血迹还看得见，才谈得上测抖动");
            for (int i = 0; i < a.colors.length; i++) {
                assertEquals(a.colors[i], b.colors[i],
                        "冻结后不同 nowNanos 的顶点色必须完全一致（第 " + i + " 个顶点）");
            }
        } finally {
            WarArtGeometry.clearFrozenClock();
        }
        assertFalse(WarArtGeometry.clockFrozen(), "解冻后开关必须归位");
        int a1 = WarArtGeometry.blood(List.of(trace), born + LIFETIME / 4, LIFETIME, FLAT).colors[0];
        int a2 = WarArtGeometry.blood(List.of(trace), born + LIFETIME / 2, LIFETIME, FLAT).colors[0];
        assertTrue((a1 >>> 24) > (a2 >>> 24), "解冻后越往后越淡：" + (a1 >>> 24) + " vs " + (a2 >>> 24));
    }

    @Test
    void capturedBattleAddsFlames() {
        long born = 1_000_000_000L;
        WarArtGeometry.Trace captured = new WarArtGeometry.Trace(2L, 60, 60, born, true);
        WarArtGeometry.BattleArt art = WarArtGeometry.bloodArt(List.of(captured), born, LIFETIME, FLAT);
        assertEquals(35, art.blood().quadCount(), "血迹本身仍是 3 大 + 32 小 = 35 个四边形");
        assertEquals(10, art.flames().quadCount(), "破城 5 处火苗 × 十字交叉 2 片 = 10 个四边形");
    }

    @Test
    void flamesAreVerticalCrossedQuads() {
        long born = 2_000_000_000L;
        WarArtGeometry.Trace captured = new WarArtGeometry.Trace(3L, 60, 60, born, true);
        FarGeometry flames = WarArtGeometry.bloodArt(List.of(captured), born, LIFETIME, FLAT).flames();
        assertEquals(10, flames.quadCount(), "5 处火苗 × 2 片");

        boolean sawXPlane = false;
        boolean sawZPlane = false;
        for (int q = 0; q < flames.quadCount(); q++) {
            int i0 = flames.quadVerts[q * 4];
            int i1 = flames.quadVerts[q * 4 + 1];
            int i2 = flames.quadVerts[q * 4 + 2];
            int i3 = flames.quadVerts[q * 4 + 3];
            float y0 = flames.positions[i0 * 3 + 1];
            float y1 = flames.positions[i1 * 3 + 1];
            float y2 = flames.positions[i2 * 3 + 1];
            float y3 = flames.positions[i3 * 3 + 1];
            // 下边两个顶点贴地、上边两个顶点抬 FLAME_HEIGHT：竖片，不是平贴地面
            assertEquals(y0, y1, 1.0E-4F, "下边必须水平");
            assertEquals(y2, y3, 1.0E-4F, "上边必须水平");
            assertEquals(WarArtGeometry.FLAME_HEIGHT, y2 - y0, 1.0E-4F, "火苗高 2 格");

            float z0 = flames.positions[i0 * 3 + 2];
            float z1 = flames.positions[i1 * 3 + 2];
            if (Math.abs(z0 - z1) < 1.0E-4F) {
                sawXPlane = true;   // 沿 X 展开（同 z）
            }
            float x0 = flames.positions[i0 * 3];
            float x1 = flames.positions[i1 * 3];
            if (Math.abs(x0 - x1) < 1.0E-4F) {
                sawZPlane = true;   // 沿 Z 展开（同 x）
            }
        }
        assertTrue(sawXPlane && sawZPlane, "每个火苗都要有沿 X、沿 Z 两片，任一水平朝向都看得见");
    }

    @Test
    void marchLineIsDashed() {
        // 70 格长：段长 8、间隔 6 → 5 个实段，每段 2 格一采样 → 约 20 个四边形
        FarGeometry line = WarArtGeometry.marchLines(
                List.of(new WarArtGeometry.March(0, 0, 70, 0, WarArtGeometry.MARCH_COLOR_ARGB)), FLAT);
        int quads = line.quadCount();
        assertTrue(quads >= 15 && quads <= 25,
                "70 格虚线应在 15..25 个四边形（实段 8 + 空段 6），实测 " + quads);

        boolean vertexInGap = false;
        for (int q = 0; q < quads; q++) {
            int vertex = line.quadVerts[q * 4];
            float x = line.positions[vertex * 3];
            if (x > 8.1F && x < 13.9F) {
                vertexInGap = true;
            }
        }
        assertFalse(vertexInGap, "8..14 格之间必须空着，不然就是实线不是虚线");

        // Item 166 第 9 条：行军虚线改纯白（原先跟自家领土同色，叠在上面等于零对比度）。
        assertEquals(TerritoryClaim.packColor(0xFFFFFFFF, WarArtGeometry.MARCH_ALPHA), line.colors[0],
                "行军虚线必须是纯白（alpha=MARCH_ALPHA）");
        assertEquals(WarArtGeometry.MARCH_COLOR_ARGB, 0xFFFFFFFF, "颜色源固定纯白");
    }

    @Test
    void nearHeightUsesRealBlocksOnlyWhenTheyLineUpWithFarMesh() {
        // 真方块顶面和远景网格对得上（差 ≤4）→ 用真方块，血点才能吃上主帧缓冲那套深度
        assertEquals(70, WarArtGeometry.nearSurfaceY(70, -64, 69.4F),
                "差 0.6 格，该用真方块顶面 70");
        assertEquals(72, WarArtGeometry.nearSurfaceY(72, -64, 69.4F),
                "差 2.6 格仍在容差内，用真方块顶面 72");
        // 对不上（沙盘只有 y≈-6 的平台，地形是远景网格铺的）→ 必须退回远景高度，不能把血点埋进地下
        assertEquals(69, WarArtGeometry.nearSurfaceY(-5, -64, 69.4F),
                "真方块在 -5、远景在 69.4，差 74 格 → 退回 69（四舍五入）");
        assertEquals(69, WarArtGeometry.nearSurfaceY(80, -64, 69.4F),
                "差 10 格超容差，也退回远景高度");
        // 空列（heightmap 就是 minBuildHeight）同样退回远景高度
        assertEquals(69, WarArtGeometry.nearSurfaceY(-64, -64, 69.4F));
    }
}
