package com.yumo233.worldbox.sandbox;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * 交付 B §5 的纯 Java 单测：城市地坪那张抬高量表，以及「雕塑 → 城市」的合流顺序。
 *
 * <p>世界层（真进沙盘、两次广播 ≥5 秒、单次 ≤10 ms）走 GameTest，见
 * {@code CityPlateGameTest}；这里只钉纯逻辑：抬高量怎么算、重建怎么擦旧地、拆城怎么还地、
 * 雕塑答了城市不许盖。</p>
 */
class CityPlateTest {
    private static final int CITY_ID = 7;
    private static final int CENTER = 64;

    @AfterEach
    void restore() {
        HeightmapOverlay.clearAll();
    }

    @Test
    void plateAddsOnePlusDeltaToTheGeneratorHeight() {
        HeightmapOverlay.resize(128);
        // 3×3 的平台，中心列抬 5 格，外沿抬 2 格。
        int[][] delta = {{2, 2, 2}, {2, 5, 2}, {2, 2, 2}};
        HeightmapOverlay.put(CITY_ID, CENTER, CENTER, delta);

        // 口径：高度图存「最高固体方块 y」，delta 是相对 CityLayout.ground（第一格空气）的差，
        // 所以抬高量 = 1 + delta。
        assertEquals(1 + 2, HeightmapOverlay.topDelta(CENTER - 1, CENTER - 1));
        assertEquals(1 + 5, HeightmapOverlay.topDelta(CENTER, CENTER));
        // 3×3 只有正中一格抬 5，四角是外沿抬 2。
        assertEquals(1 + 2, HeightmapOverlay.topDelta(CENTER + 1, CENTER + 1));
        // 平台外一列没人管。
        assertEquals(HeightmapOverlay.NO_PLATE, HeightmapOverlay.topDelta(CENTER - 2, CENTER));
        // 棋盘外也当没人管（不许去改盘外那一圈）。
        assertEquals(HeightmapOverlay.NO_PLATE, HeightmapOverlay.topDelta(-1, 0));
        assertTrue(HeightmapOverlay.hasPending());
        assertEquals(1, HeightmapOverlay.pendingRects().size());
        assertEquals(1, HeightmapOverlay.cityCount());
    }

    @Test
    void rebuildingAChangedPlatformClearsTheOldFootprint() {
        HeightmapOverlay.resize(128);
        HeightmapOverlay.put(CITY_ID, CENTER, CENTER, new int[][]{{5}});
        assertEquals(1 + 5, HeightmapOverlay.topDelta(CENTER, CENTER));

        // 平台挪窝重建（新地坪在 CENTER+10）：旧那一格必须还回去，不能留一块「地坪幽灵」。
        HeightmapOverlay.put(CITY_ID, CENTER + 10, CENTER, new int[5][5]);
        assertEquals(HeightmapOverlay.NO_PLATE, HeightmapOverlay.topDelta(CENTER, CENTER));
        assertEquals(1 + 0, HeightmapOverlay.topDelta(CENTER + 10, CENTER));
        assertEquals(1, HeightmapOverlay.cityCount());
    }

    @Test
    void removingACityGivesTheColumnsBack() {
        HeightmapOverlay.resize(128);
        HeightmapOverlay.put(CITY_ID, CENTER, CENTER, new int[][]{{3, 3}, {3, 3}});
        assertTrue(HeightmapOverlay.hasPending());
        HeightmapOverlay.takeChanges();
        assertFalse(HeightmapOverlay.hasPending());

        HeightmapOverlay.remove(CITY_ID);
        assertEquals(HeightmapOverlay.NO_PLATE, HeightmapOverlay.topDelta(CENTER, CENTER));
        assertEquals(0, HeightmapOverlay.cityCount());
        // 拆城也要进重算队列，否则客户端那盘远景永远是旧地坪。
        assertTrue(HeightmapOverlay.hasPending());
    }

    @Test
    void noPlatformMeansNoPlate() {
        HeightmapOverlay.resize(128);
        HeightmapOverlay.remove(CITY_ID);
        assertEquals(0, HeightmapOverlay.cityCount());
        assertEquals(HeightmapOverlay.NO_PLATE, HeightmapOverlay.topDelta(CENTER, CENTER));
    }

    @Test
    void overlayFollowsTheBoardSize() {
        HeightmapOverlay.resize(128);
        HeightmapOverlay.put(CITY_ID, CENTER, CENTER, new int[][]{{4}});
        assertEquals(1 + 4, HeightmapOverlay.topDelta(CENTER, CENTER));

        // 棋盘换大了：旧那一列必须被清掉，免得写到越界的地方去。
        HeightmapOverlay.resize(256);
        assertEquals(HeightmapOverlay.NO_PLATE, HeightmapOverlay.topDelta(CENTER, CENTER));
        assertEquals(0, HeightmapOverlay.cityCount());
        HeightmapOverlay.put(CITY_ID, 200, 200, new int[][]{{4}});
        assertEquals(1 + 4, HeightmapOverlay.topDelta(200, 200));
        assertEquals(256, HeightmapOverlay.boardSize());
    }

    @Test
    void aCityHangingOffTheBoardIsClipped() {
        HeightmapOverlay.resize(128);
        // 平台压在棋盘边上：出界的列跳过，矩形裁到盘内。
        HeightmapOverlay.put(CITY_ID, 1, 1, new int[][]{{2, 2, 2}, {2, 2, 2}, {2, 2, 2}});
        assertEquals(1 + 2, HeightmapOverlay.topDelta(0, 0));
        assertEquals(HeightmapOverlay.NO_PLATE, HeightmapOverlay.topDelta(-1, 0));
        int[] rect = HeightmapOverlay.pendingRects().get(0);
        assertEquals(0, rect[0]);
        assertEquals(0, rect[1]);
    }

    @Test
    void chainOrderLetsSculptWinAndLetsCityFillTheGap() {
        // 雕塑答了的列：用雕塑给的绝对高度。
        assertEquals(123, HeightmapOverlay.resolveTop(50, 123, 1 + 4));
        // 雕塑不答、城市管：在生成器高度上加抬高量（1 + delta）。
        assertEquals(55, HeightmapOverlay.resolveTop(50, -1, 1 + 4));
        // 两个都不管：-1（保持生成器原值）。
        assertEquals(-1, HeightmapOverlay.resolveTop(50, -1, HeightmapOverlay.NO_PLATE));
        // 抬高量是负的也照样加（平台削过的列）。
        assertEquals(48, HeightmapOverlay.resolveTop(50, -1, 1 + (-3)));
    }

    @Test
    void aPlateNeverWritesRoofLikeValues() {
        // 地坪是 ground+delta；屋顶是 ground+delta+建筑高度。这里钉死「只有 +delta」这一笔，
        // 免得以后有人顺手把建筑高度也塞进高度图（那是 ADR 0010 像素精灵的活）。
        int generatorTop = 69; // 生成器地表（最高固体方块）
        int delta = 6;         // 城市把这块抬高 6 格
        int ground = generatorTop + 1; // 第一格空气
        assertEquals(ground + delta, HeightmapOverlay.resolveTop(generatorTop, -1, 1 + delta));
        assertNotEquals(ground + delta + 4, HeightmapOverlay.resolveTop(generatorTop, -1, 1 + delta));    }
}
