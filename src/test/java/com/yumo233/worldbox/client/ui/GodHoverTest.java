package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 俯瞰段悬停名的摆放（Item 245）：名字牌贴在能力格上方，越界要退让，
 * 而且<b>永远整块留在视口里</b>（贴顶的格子翻到下方）。
 */
class GodHoverTest {

    private static final double EPS = 1e-9;

    private static GodPanelLayout.Box cell(double x, double y) {
        return new GodPanelLayout.Box(x, y, 40.0, 18.0);
    }

    private static void assertInsideViewport(GodPanelLayout.Box tip, double vw, double vh) {
        assertTrue(tip.x() >= GodHover.EDGE - EPS, "牌左边界出界：" + tip);
        assertTrue(tip.y() >= GodHover.EDGE - EPS, "牌上边界出界：" + tip);
        assertTrue(tip.right() <= vw - GodHover.EDGE + EPS, "牌右边界出界：" + tip);
        assertTrue(tip.bottom() <= vh - GodHover.EDGE + EPS, "牌下边界出界：" + tip);
    }

    @Test
    void aimLabelAvoidsRingAndToolbarOnSmallScreen() {
        var brush = new GodPanelLayout.Box(190, 72, 46, 46);
        var tip = GodHover.aimBox(brush, 186, 43, 427, 240, 170);
        assertInsideViewport(tip, 427, 240);
        assertTrue(tip.y() > brush.bottom() && tip.bottom() < 170);
        var tight = new GodPanelLayout.Box(179, 78, 51, 51);
        var left = GodHover.aimBox(tight, 159, 46, 427, 240, 170);
        assertInsideViewport(left, 427, 240);
        assertTrue(left.right() < tight.x() && left.y() > 68 && left.bottom() < 170);
        var tall = new GodPanelLayout.Box(38, 12, 108, 181);
        var side = GodHover.aimBox(tall, 180, 42, 427, 240, 170);
        assertInsideViewport(side, 427, 240);
        assertTrue(side.x() > tall.right());
    }

    @Test
    @DisplayName("常规情况：贴在格子上方、水平居中对齐格心")
    void tipSitsAboveAndCentered() {
        GodPanelLayout.Box tip = GodHover.tipBox(cell(100.0, 100.0), 30.0, 12.0, 400.0, 300.0);
        assertNotNull(tip);
        assertEquals(30.0, tip.w(), EPS);
        assertEquals(12.0, tip.h(), EPS);
        assertEquals(100.0 + 20.0 - 15.0, tip.x(), EPS);
        assertEquals(100.0 - 12.0 - GodHover.GAP, tip.y(), EPS);
        assertInsideViewport(tip, 400.0, 300.0);
    }

    @Test
    @DisplayName("贴右边的格子：牌往左收，右边界留 EDGE")
    void clampsAtRightEdge() {
        GodPanelLayout.Box tip = GodHover.tipBox(cell(378.0, 100.0), 30.0, 12.0, 400.0, 300.0);
        assertNotNull(tip);
        assertEquals(400.0 - 30.0 - GodHover.EDGE, tip.x(), EPS);
        assertInsideViewport(tip, 400.0, 300.0);
    }

    @Test
    @DisplayName("格心跑到视口左缘之外（极端情况）：牌推回 EDGE")
    void clampsAtLeftEdge() {
        // 真实面板永远在 EDGE 里面，所以这个分支只能拿「格心在视口左缘之外」来验。
        GodPanelLayout.Box tip = GodHover.tipBox(cell(-12.0, 100.0), 30.0, 12.0, 400.0, 300.0);
        assertNotNull(tip);
        assertEquals(GodHover.EDGE, tip.x(), EPS);
        assertInsideViewport(tip, 400.0, 300.0);
    }

    @Test
    @DisplayName("格子贴顶（上面放不下）：翻到格子下方")
    void flipsBelowWhenNoRoomAbove() {
        GodPanelLayout.Box target = cell(100.0, 1.0);
        GodPanelLayout.Box tip = GodHover.tipBox(target, 30.0, 12.0, 400.0, 300.0);
        assertNotNull(tip);
        assertEquals(target.bottom() + GodHover.GAP, tip.y(), EPS);
        assertInsideViewport(tip, 400.0, 300.0);
    }

    @Test
    @DisplayName("翻到下方也顶到底：仍夹回视口内，不出画")
    void keepsInsideWhenNeitherSideFits() {
        // 视口只有 20 高、牌就 12 高：上方下方都放不下，只能夹在 EDGE 附近。
        GodPanelLayout.Box target = cell(100.0, 1.0);
        GodPanelLayout.Box tip = GodHover.tipBox(target, 30.0, 12.0, 400.0, 20.0);
        assertNotNull(tip);
        assertInsideViewport(tip, 400.0, 20.0);
    }

    @Test
    @DisplayName("量不到牌宽高（AUI 还没排版）时给 0 也不炸，只是水平靠在格心")
    void zeroSizeIsSafe() {
        GodPanelLayout.Box tip = GodHover.tipBox(cell(100.0, 100.0), 0.0, 0.0, 400.0, 300.0);
        assertNotNull(tip);
        assertEquals(120.0, tip.x(), EPS);
        assertEquals(100.0 - GodHover.GAP, tip.y(), EPS);
        assertEquals(0.0, tip.w(), EPS);
        assertEquals(0.0, tip.h(), EPS);
    }

    @Test
    @DisplayName("参数不合法返回 null（调用方据此不画）")
    void invalidInputYieldsNull() {
        assertNull(GodHover.tipBox(null, 30.0, 12.0, 400.0, 300.0));
        assertNull(GodHover.tipBox(cell(100.0, 100.0), 30.0, 12.0, 0.0, 300.0));
        assertNull(GodHover.tipBox(cell(100.0, 100.0), 30.0, 12.0, 400.0, 0.0));
    }

    @Test
    @DisplayName("负数宽高按 0 处理，不出现负尺寸的牌")
    void negativeSizeClampsToZero() {
        GodPanelLayout.Box tip = GodHover.tipBox(cell(100.0, 100.0), -30.0, -12.0, 400.0, 300.0);
        assertNotNull(tip);
        assertEquals(0.0, tip.w(), EPS);
        assertEquals(0.0, tip.h(), EPS);
        assertInsideViewport(tip, 400.0, 300.0);
    }
}
