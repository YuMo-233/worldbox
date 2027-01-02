package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** Item 409：底部收纳条 / 3 倍感应区 / 速度方向预测 / 动效时长口径。 */
class GodDockTest {

    private static final int VW = 640;
    private static final int VH = 400;
    private static final GodPanelLayout.Box PLACED =
            new GodPanelLayout.Box(222, VH - 2 - 34, 196, 34);

    @Test
    void collapsedStripMovesToTheFreeSideOfTheCityCard() {
        var strip = new GodPanelLayout.Box(515, 454, 128, 24);
        var city = new GodPanelLayout.Box(562, 234, 214, 242);
        var moved = GodDock.avoidCard(strip, city, 854);
        assertEquals(city.x() - GodPanelLayout.GAP, moved.right());
        assertFalse(moved.overlaps(city));
        assertEquals(strip, GodDock.avoidCard(strip, null, 854));
        assertEquals(224 + GodPanelLayout.GAP, GodDock.avoidCard(
                new GodPanelLayout.Box(160, 454, 128, 24), new GodPanelLayout.Box(10, 234, 214, 242), 500).x());
    }

    @Test
    void openPanelOwnsGapsAndSettingsButNotTheMapAfterSlidingDown() {
        var panel = new GodPanelLayout.Box(61.5, 170, 304, 68);
        var strip = GodDock.stripBox(panel, 427, 240);
        assertFalse(GodDock.inHotZone(70, 211, strip, 240));
        assertTrue(GodDock.overPanel(70, 211, panel, 1));
        assertTrue(GodDock.overPanel(355, 205, panel, 1));
        assertFalse(GodDock.overPanel(370, 205, panel, 1));
        assertFalse(GodDock.overPanel(70, 211, panel, 0));
        assertFalse(GodDock.overPanel(213, 176, panel, 0.75));
        assertTrue(GodDock.overPanel(213, 230, panel, 0.75));
        assertTrue(GodDock.overPanel(80, 72, new GodPanelLayout.Box(61.5, 40, 304, 198), 1));
        assertFalse(GodDock.overPanel(80, 72, null, 1));
    }

    @Test
    void stripSitsAtBottomAndClampsInsideViewport() {
        GodPanelLayout.Box strip = GodDock.stripBox(PLACED, VW, VH);
        assertEquals(GodDock.STRIP_WIDTH, strip.w(), 1e-9);
        assertEquals(GodDock.STRIP_HEIGHT, strip.h(), 1e-9);
        assertEquals(VH - GodPanelLayout.BOTTOM_INSET - GodDock.STRIP_HEIGHT, strip.y(), 1e-9);
        assertEquals(PLACED.centerX(), strip.centerX(), 1e-9);
        // 面板贴右边时条子仍留在视口里
        GodPanelLayout.Box edge = GodDock.stripBox(new GodPanelLayout.Box(630, 300, 196, 34), VW, VH);
        assertTrue(edge.right() <= VW - GodPanelLayout.EDGE + 1e-9);
        assertTrue(edge.x() >= GodPanelLayout.EDGE - 1e-9);
    }

    @Test
    void hotZoneIsThreeTimesStripHeight() {
        GodPanelLayout.Box strip = GodDock.stripBox(PLACED, VW, VH);
        GodPanelLayout.Box hot = GodDock.hotZone(strip, VH);
        assertEquals(GodDock.STRIP_HEIGHT * 3.0, hot.h(), 1e-9);
        assertEquals(GodDock.HOT_ZONE_HEIGHT, hot.h(), 1e-9);
        assertEquals(VH, hot.bottom(), 1e-9);
        assertEquals(strip.x() - GodDock.HOT_ZONE_SIDE_PAD, hot.x(), 1e-9);
        assertTrue(GodDock.HOT_ZONE_MULT >= 2.0 && GodDock.HOT_ZONE_MULT <= 3.0);
    }

    @Test
    void approachZoneIsSixTimesStripHeight() {
        GodPanelLayout.Box strip = GodDock.stripBox(PLACED, VW, VH);
        GodPanelLayout.Box zone = GodDock.approachZone(strip, VH);
        assertEquals(GodDock.STRIP_HEIGHT * 6.0, zone.h(), 1e-9);
        assertEquals(VH, zone.bottom(), 1e-9);
        assertTrue(zone.y() < GodDock.hotZone(strip, VH).y());
    }

    @Test
    void hoverInsideHotZoneOpensButAboveItDoesNot() {
        GodPanelLayout.Box strip = GodDock.stripBox(PLACED, VW, VH);
        assertTrue(GodDock.inHotZone(strip.centerX(), strip.y() + strip.h() / 2.0, strip, VH));
        assertTrue(GodDock.inHotZone(strip.centerX(), VH - GodDock.HOT_ZONE_HEIGHT, strip, VH));
        assertFalse(GodDock.inHotZone(strip.centerX(), VH - GodDock.HOT_ZONE_HEIGHT - 1.0, strip, VH));
        assertFalse(GodDock.inHotZone(strip.x() - GodDock.HOT_ZONE_SIDE_PAD - 1.0,
                strip.y() + strip.h() / 2.0, strip, VH));
    }

    @Test
    void fastDownwardApproachAboveStripPredictsOpen() {
        GodPanelLayout.Box strip = GodDock.stripBox(PLACED, VW, VH);
        double px = strip.centerX();
        double py = strip.y() - 60.0; // 普通感应区上方，但在 6 倍走廊内
        assertFalse(GodDock.inHotZone(px, py, strip, VH));
        assertTrue(GodDock.inApproachZone(px, py, strip, VH));
        assertTrue(GodDock.predictsApproach(px, py, 0.0, 600.0, strip, VH));
        // 略斜但朝小条也能触发
        assertTrue(GodDock.predictsApproach(px, py, 80.0, 500.0, strip, VH));
    }

    @Test
    void staticPointerDoesNotTrigger() {
        GodPanelLayout.Box strip = GodDock.stripBox(PLACED, VW, VH);
        double px = strip.centerX();
        double py = strip.y() - 60.0;
        assertFalse(GodDock.predictsApproach(px, py, 0.0, 0.0, strip, VH));
        assertFalse(GodDock.predictsApproach(px, py, 0.0, 20.0, strip, VH));
    }

    @Test
    void movingAwayOrPassingByDoesNotTrigger() {
        GodPanelLayout.Box strip = GodDock.stripBox(PLACED, VW, VH);
        double px = strip.centerX();
        double py = strip.y() - 60.0;
        // 移开（向上，vy<0）
        assertFalse(GodDock.predictsApproach(px, py, 0.0, -600.0, strip, VH));
        // 横向路过：几乎没有向下分量
        assertFalse(GodDock.predictsApproach(px, py, 600.0, 0.0, strip, VH));
        // 斜着横穿，水平分量压过垂直分量
        assertFalse(GodDock.predictsApproach(px, py, 900.0, 300.0, strip, VH));
        // 太慢：到小条超过 350ms
        assertFalse(GodDock.predictsApproach(px, strip.y() - 80.0, 0.0, 190.0, strip, VH));
        // 走廊外
        assertFalse(GodDock.predictsApproach(strip.x() - GodDock.APPROACH_LANE_PAD - 30.0,
                py, 0.0, 600.0, strip, VH));
        // 已在普通感应区里不重复预测
        assertFalse(GodDock.predictsApproach(px, VH - 20.0, 0.0, 600.0, strip, VH));
    }

    @Test
    void motionTimingsStayWithinDesignLanguageBounds() {
        assertTrue(GodDock.OPEN_MS >= 80 && GodDock.OPEN_MS <= 150);
        assertTrue(GodDock.CLOSE_MS >= 80 && GodDock.CLOSE_MS <= 150);
        assertTrue(GodDock.OPEN_MS <= GodDock.HARD_CAP_MS);
        assertTrue(GodDock.CLOSE_MS <= GodDock.HARD_CAP_MS);
        assertEquals(200, GodDock.HARD_CAP_MS);
    }

    @Test
    void easeOutIsMonotonicAndNeverOvershoots() {
        double prev = -1.0;
        for (int i = 0; i <= 100; i++) {
            double t = i / 100.0;
            double p = GodDock.easeOutCubic(t);
            assertTrue(p >= prev - 1e-12);
            assertTrue(p >= 0.0 && p <= 1.0);
            prev = p;
        }
        assertEquals(0.0, GodDock.easeOutCubic(0.0), 1e-12);
        assertEquals(1.0, GodDock.easeOutCubic(1.0), 1e-12);
        // ease-out：前半段跑得比线性快
        assertTrue(GodDock.easeOutCubic(0.5) > 0.5);
        // 超过 duration 精确到目标，不回弹
        assertEquals(1.0, GodDock.progressAt(0.0, 1.0, 999, GodDock.OPEN_MS, true), 1e-12);
        assertEquals(0.0, GodDock.progressAt(1.0, 0.0, 999, GodDock.CLOSE_MS, true), 1e-12);
    }

    @Test
    void reducedMotionSwitchesInstantly() {
        assertEquals(1.0, GodDock.progressAt(0.0, 1.0, 0.0, GodDock.OPEN_MS, false), 1e-12);
        assertEquals(0.0, GodDock.progressAt(1.0, 0.0, 0.0, GodDock.CLOSE_MS, false), 1e-12);
        assertTrue(GodDock.motionComplete(0, GodDock.OPEN_MS, false));
        assertFalse(GodDock.motionComplete(10, GodDock.OPEN_MS, true));
    }

    @Test
    void chatAboveBottomDoesNotLeaveAHiddenToolbarOnTheMap() {
        var placed = new GodPanelLayout.Box(32, 214, 310, 214);
        double bottom = 480 - placed.bottom();
        assertTrue(480 - GodDock.bottomOffset(bottom, 0, placed.h()) - placed.h() >= 480);
        double top = 480 - GodDock.bottomOffset(bottom, 0.5, placed.h()) - placed.h();
        assertTrue(GodDock.overPanel(150, top + 1, placed, 0.5, bottom));
        assertFalse(GodDock.overPanel(150, top - 1, placed, 0.5, bottom));
    }

    @Test
    void dockShiftMovesPanelFullyOffscreenWhenClosed() {
        double h = PLACED.h();
        double baseBottom = VH - PLACED.bottom();
        assertEquals(baseBottom, GodDock.bottomOffset(baseBottom, 1.0, h), 1e-9);
        double closedBottom = GodDock.bottomOffset(baseBottom, 0.0, h);
        assertEquals(baseBottom - h - GodDock.HIDE_CLEARANCE, closedBottom, 1e-9);
        // 收起时根节点顶部 = vh - closedBottom - h = vh + clearance，整块在屏外
        double top = VH - closedBottom - h;
        assertTrue(top >= VH);
        assertFalse(GodDock.stripVisible(true, 1.0));
        assertFalse(GodDock.stripVisible(true, 0.5));
        assertTrue(GodDock.stripVisible(true, 0.15));
        assertTrue(GodDock.stripVisible(true, 0.0));
        assertFalse(GodDock.stripVisible(false, 0.0));
    }
}
