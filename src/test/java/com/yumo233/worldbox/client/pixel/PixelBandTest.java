package com.yumo233.worldbox.client.pixel;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.pixel.PixelBand.Band;

/**
 * 像素档位的纯函数门禁（工单 item167 验收 A）：六个切点 239/240/241 与 399/400/401、
 * 迟滞不抖、1024 地图的中远 / 最远段画布 = 1024。
 *
 * <p>不碰 GL、不碰 Minecraft：{@link PixelBand} 是纯算术。</p>
 */
class PixelBandTest {

    private static final double NEAR_MAX = PixelBand.DEFAULT_NEAR_MAX;
    private static final double MID_MAX = PixelBand.DEFAULT_MID_MAX;
    private static final double H = PixelBand.DEFAULT_HYSTERESIS;
    private static final double EPS = 1.0E-9;

    // ------------------------------------------------------------ 六个切点（裸切点口径）

    @Test
    void nearBoundary239isNear() {
        assertEquals(Band.NEAR, PixelBand.raw(239.0, NEAR_MAX, MID_MAX));
    }

    @Test
    void nearBoundary240isStillNear() {
        assertEquals(Band.NEAR, PixelBand.raw(240.0, NEAR_MAX, MID_MAX));
    }

    @Test
    void nearBoundary241isMid() {
        assertEquals(Band.MID, PixelBand.raw(241.0, NEAR_MAX, MID_MAX));
    }

    @Test
    void midBoundary399isMid() {
        assertEquals(Band.MID, PixelBand.raw(399.0, NEAR_MAX, MID_MAX));
    }

    @Test
    void midBoundary400isStillMid() {
        assertEquals(Band.MID, PixelBand.raw(400.0, NEAR_MAX, MID_MAX));
    }

    @Test
    void midBoundary401isFar() {
        assertEquals(Band.FAR, PixelBand.raw(401.0, NEAR_MAX, MID_MAX));
    }

    /** 六个切点也走一遍带迟滞的入口：第一次算（previous = null）必须和裸切点一致。 */
    @Test
    void firstCallMatchesRawThresholds() {
        double[] values = {239.0, 240.0, 241.0, 399.0, 400.0, 401.0};
        Band[] expected = {Band.NEAR, Band.NEAR, Band.MID, Band.MID, Band.MID, Band.FAR};
        for (int i = 0; i < values.length; i++) {
            assertEquals(expected[i], PixelBand.resolve(values[i], null, NEAR_MAX, MID_MAX, H),
                    "vhh=" + values[i]);
        }
    }

    // ------------------------------------------------------------ 迟滞：切点附近来回抖不翻档

    @Test
    void hysteresisHoldsNearBandJustAboveCut() {
        // 近段时，241 落在 240×(1+8%) = 259.2 以内，应该还留在近段
        assertEquals(Band.NEAR, PixelBand.resolve(241.0, Band.NEAR, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.NEAR, PixelBand.resolve(NEAR_MAX * (1.0 + H) - EPS, Band.NEAR, NEAR_MAX, MID_MAX, H));
    }

    @Test
    void hysteresisEntersMidOnlyPastWidenedCut() {
        assertEquals(Band.MID, PixelBand.resolve(NEAR_MAX * (1.0 + H) + EPS, Band.NEAR, NEAR_MAX, MID_MAX, H));
    }

    @Test
    void hysteresisHoldsMidBandJustBelowCut() {
        assertEquals(Band.MID, PixelBand.resolve(239.0, Band.MID, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.MID, PixelBand.resolve(NEAR_MAX * (1.0 - H) + EPS, Band.MID, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.NEAR, PixelBand.resolve(NEAR_MAX * (1.0 - H) - EPS, Band.MID, NEAR_MAX, MID_MAX, H));
    }

    @Test
    void hysteresisHoldsMidBandJustBelowFarCut() {
        assertEquals(Band.MID, PixelBand.resolve(401.0, Band.MID, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.MID, PixelBand.resolve(MID_MAX * (1.0 + H) - EPS, Band.MID, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.FAR, PixelBand.resolve(MID_MAX * (1.0 + H) + EPS, Band.MID, NEAR_MAX, MID_MAX, H));
    }

    @Test
    void hysteresisHoldsFarBandJustAboveCut() {
        assertEquals(Band.FAR, PixelBand.resolve(399.0, Band.FAR, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.FAR, PixelBand.resolve(MID_MAX * (1.0 - H) + EPS, Band.FAR, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.MID, PixelBand.resolve(MID_MAX * (1.0 - H) - EPS, Band.FAR, NEAR_MAX, MID_MAX, H));
    }

    /** 相机在近段切点上下抖 ±3 格，连喂 200 帧，档位一次都不许变。 */
    @Test
    void jitterAroundNearCutNeverFlips() {
        PixelBand.Tracker tracker = new PixelBand.Tracker();
        Band first = tracker.update(NEAR_MAX - 3.0, NEAR_MAX, MID_MAX, H);
        assertEquals(Band.NEAR, first);
        for (int i = 0; i < 200; i++) {
            double vhh = (i % 2 == 0) ? NEAR_MAX + 3.0 : NEAR_MAX - 3.0;
            assertEquals(Band.NEAR, tracker.update(vhh, NEAR_MAX, MID_MAX, H), "第 " + i + " 帧");
        }
    }

    /** 相机在中远段上切点上下抖 ±3 格，连喂 200 帧，档位一次都不许变。 */
    @Test
    void jitterAroundMidCutNeverFlips() {
        PixelBand.Tracker tracker = new PixelBand.Tracker();
        assertEquals(Band.MID, tracker.update(MID_MAX - 3.0, NEAR_MAX, MID_MAX, H));
        for (int i = 0; i < 200; i++) {
            double vhh = (i % 2 == 0) ? MID_MAX + 3.0 : MID_MAX - 3.0;
            assertEquals(Band.MID, tracker.update(vhh, NEAR_MAX, MID_MAX, H), "第 " + i + " 帧");
        }
    }

    /** 迟滞只挡「切点附近的小抖」，真拉远到 600 格必须升到最远段。 */
    @Test
    void trackerStillFollowsRealZoomOut() {
        PixelBand.Tracker tracker = new PixelBand.Tracker();
        assertEquals(Band.NEAR, tracker.update(150.0, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.MID, tracker.update(320.0, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.FAR, tracker.update(600.0, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.MID, tracker.update(320.0, NEAR_MAX, MID_MAX, H));
        assertEquals(Band.NEAR, tracker.update(150.0, NEAR_MAX, MID_MAX, H));
    }

    @Test
    void trackerResetGoesBackToRaw() {
        PixelBand.Tracker tracker = new PixelBand.Tracker();
        tracker.update(600.0, NEAR_MAX, MID_MAX, H);
        assertEquals(Band.FAR, tracker.current());
        tracker.reset();
        assertNull(tracker.current());
        assertEquals(Band.NEAR, tracker.update(150.0, NEAR_MAX, MID_MAX, H));
    }

    /** 滞回带配 0 时退回裸切点（配置项写 0 的语义）。 */
    @Test
    void zeroHysteresisBehavesLikeRaw() {
        assertEquals(Band.MID, PixelBand.resolve(241.0, Band.NEAR, NEAR_MAX, MID_MAX, 0.0));
        assertEquals(Band.NEAR, PixelBand.resolve(239.0, Band.MID, NEAR_MAX, MID_MAX, 0.0));
    }

    /** 配置项写飞了（负数 / 超大）也不许把切点顺序搞反。 */
    @Test
    void hysteresisIsClampedToHalf() {
        // 负数夹成 0：退回裸切点，300 已过 240 → 中远段
        assertEquals(Band.MID, PixelBand.resolve(300.0, Band.NEAR, NEAR_MAX, MID_MAX, -1.0));
        // 0.5 是上限：240×1.5 = 360，300 还没到，所以留在近段
        assertEquals(Band.NEAR, PixelBand.resolve(300.0, Band.NEAR, NEAR_MAX, MID_MAX, 9.0));
        assertEquals(Band.MID, PixelBand.resolve(361.0, Band.NEAR, NEAR_MAX, MID_MAX, 9.0));
    }

    // ------------------------------------------------------------ 画布尺寸（验收 A 的 1024 一条）

    @Test
    void midAndFarCanvasFollowBoardSize() {
        assertEquals(1024, PixelBand.worldLockedCanvas(1024));
        assertEquals(1024, PixelBand.worldLockedCanvas(1024));
        // 别硬写 1024：512 / 2048 的棋盘也跟着走
        assertEquals(512, PixelBand.worldLockedCanvas(512));
        assertEquals(2048, PixelBand.worldLockedCanvas(2048));
    }

    @Test
    void worldLockedIsMidOrFarOnly() {
        assertFalse(PixelBand.worldLocked(Band.NEAR));
        assertTrue(PixelBand.worldLocked(Band.MID));
        assertTrue(PixelBand.worldLocked(Band.FAR));
    }

    @Test
    void nearCanvasIsScreenOverScale() {
        assertEquals(480, PixelBand.screenCanvas(1920, 4));
        assertEquals(270, PixelBand.screenCanvas(1080, 4));
        assertEquals(1080, PixelBand.screenCanvas(1080, 1));
        // 缩放写 0 / 负数时按 1 兜底，不许除零
        assertEquals(1080, PixelBand.screenCanvas(1080, 0));
    }

    // ------------------------------------------------------------ 一格投影 / 平滑 / 精灵开关

    @Test
    void pixelsPerCellMatchesOrthoSpan() {
        // 屏幕高 1080，正交半高 270 → 纵向 540 格 → 一格 2 像素
        assertEquals(2.0, PixelBand.pixelsPerCell(1080.0, 270.0), 1.0E-9);
        // 半高 600 → 纵向 1200 格 → 一格 0.9 像素（最远段该平滑）
        assertEquals(0.9, PixelBand.pixelsPerCell(1080.0, 600.0), 1.0E-9);
        assertEquals(0.0, PixelBand.pixelsPerCell(1080.0, 0.0), 1.0E-9);
    }

    @Test
    void farBandGoesSmoothWhenCellSmallerThanPixel() {
        assertTrue(PixelBand.smooth(Band.FAR, 0.9));
        assertFalse(PixelBand.smooth(Band.FAR, 1.0));
        assertFalse(PixelBand.smooth(Band.MID, 0.9));
        assertFalse(PixelBand.smooth(Band.NEAR, 0.9));
    }

    @Test
    void spritesAreOffOnlyInFarBand() {
        assertTrue(PixelBand.spritesVisible(Band.NEAR));
        assertTrue(PixelBand.spritesVisible(Band.MID));
        assertFalse(PixelBand.spritesVisible(Band.FAR));
    }

    @Test
    void defaultsMatchOriginalWorldBox() {
        assertEquals(240.0, PixelBand.DEFAULT_NEAR_MAX, 1.0E-9);
        assertEquals(400.0, PixelBand.DEFAULT_MID_MAX, 1.0E-9);
        assertEquals(Band.NEAR, PixelBand.raw(150.0, NEAR_MAX, MID_MAX));
        assertEquals(Band.MID, PixelBand.raw(320.0, NEAR_MAX, MID_MAX));
        assertEquals(Band.FAR, PixelBand.raw(600.0, NEAR_MAX, MID_MAX));
    }
}
