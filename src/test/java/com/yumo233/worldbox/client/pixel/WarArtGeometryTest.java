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

    @Test
    void capturedBattleAddsFlames() {
        long born = 1_000_000_000L;
        WarArtGeometry.Trace captured = new WarArtGeometry.Trace(2L, 60, 60, born, true);
        FarGeometry flames = WarArtGeometry.blood(List.of(captured), born, LIFETIME, FLAT);
        assertEquals(40, flames.quadCount(), "破城再加 5 个火焰像素");
    }

    @Test
    void marchLineIsDashed() {
        // 70 格长：段长 8、间隔 6 → 5 个实段，每段 2 格一采样 → 约 20 个四边形
        FarGeometry line = WarArtGeometry.marchLines(
                List.of(new WarArtGeometry.March(0, 0, 70, 0, 0xFF3366CC)), FLAT);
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
