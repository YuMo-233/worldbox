package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 终局界面的让位算式（{@link EndingHudSlot}）：成就列表往哪让、提示挂几行 / 挪多远。
 *
 * <p>这些数字全是从云端两档视口的实测矩形里来的：640×360 下建城放置框占 (414,235,220,70)、
 * 成就列表默认在 (458..634, 176..256) —— 纵向叠了 21px，那张截图里三行成就是被框压住的；
 * 854×480 下放置框 (628,352,220,73)、成就列表 (672..848, 224..304)，靠纵向错开，本来就不撞。</p>
 */
class EndingHudSlotTest {

    @Test
    void keepsNotificationsClearOfAdvisorHintAtDoubleScale() {
        var hint = new GodPanelLayout.Box(10, 315, 240, 19);
        double[] slot = EndingHudSlot.toastSlot(640, 360, EndingToastBand.PANEL_TOP,
                EndingToastBand.panelMaxHeight(360), List.of(hint));
        assertNotNull(slot);
        assertEquals(3, slot[1]);
        assertTrue(slot[0] >= hint.right() + EndingHudSlot.GAP);
        assertTrue(slot[0] + EndingHudSlot.TOAST_WIDTH <= 640 - EndingHudSlot.GAP);
    }

    /** 640×360 档的建城放置框（云端实测逻辑矩形）。 */
    private static final GodPanelLayout.Box PLACE_640 = new GodPanelLayout.Box(414, 235, 220, 70);

    /** 854×480 档的建城放置框。 */
    private static final GodPanelLayout.Box PLACE_854 = new GodPanelLayout.Box(628, 352, 220, 73);

    /** 640×360 档的选中信息面板（CSS 上限：top 26 + 40vh）。 */
    private static final GodPanelLayout.Box SEL_640 = new GodPanelLayout.Box(458, 26, 176, 144);

    @Test
    @DisplayName("成就列表撞上放置框就往上让：640×360 从 176 让到 149（框上沿 235 再留 6 缝）")
    void achievementMovesAbovePlacer() {
        double top = EndingHudSlot.achTop(640, 360, 176, 80, List.of(PLACE_640));
        assertEquals(149.0, top, 0.001, "235 - 6 - 80 = 149，正好贴在框上面");
        assertFalse(EndingHudSlot.hit(640 - 6 - 176, top, 176, 80, List.of(PLACE_640)),
                "让完之后不许再和放置框相交");
        assertTrue(top >= EndingHudSlot.ACH_TOP_MIN, "别让到状态条 / 横幅上去");
    }

    @Test
    @DisplayName("没遮挡就是 CSS 那句默认位置：640×360 176、854×480 224")
    void achievementKeepsDefaultTopWithoutBlocker() {
        assertEquals(176.0, EndingHudSlot.achTop(640, 360, 176, 80, List.of()), 0.001);
        assertEquals(224.0, EndingHudSlot.achTop(854, 480, 176, 80, List.of()), 0.001);
    }

    @Test
    @DisplayName("854×480 靠纵向错开，本来就不撞：加了放置框也不动")
    void achievementStaysAt854() {
        assertEquals(224.0, EndingHudSlot.achTop(854, 480, 176, 80, List.of(PLACE_854)), 0.001);
    }

    @Test
    @DisplayName("上下都被占死就让不开：返回 NaN，调用方整块收起而不是叠着画")
    void achievementGivesUpWhenNothingFits() {
        double top = EndingHudSlot.achTop(640, 360, 176, 80, List.of(SEL_640, PLACE_640));
        assertTrue(Double.isNaN(top), "上面是选中面板、下面是放置框，无解就该收起");
    }

    @Test
    @DisplayName("成就提示撞上放置框就横向顺移：640×360 从居中 210 挪到 188，还是三条")
    void toastSlidesAwayFromPlacer() {
        double[] slot = EndingHudSlot.toastSlot(640, 360, EndingPanel.PANEL_TOP,
                EndingToastBand.panelMaxHeight(360), List.of(PLACE_640));
        assertNotNull(slot, "这条带子放得下");
        assertEquals(3.0, slot[1], 0.001, "面板收矮了，三条都挂得上");
        assertEquals(188.0, slot[0], 0.001, "414 - 6 - 220 = 188，贴着框左边");
        double height = slot[1] * EndingToastBand.ROW_PITCH;
        assertFalse(EndingHudSlot.hit(slot[0], 360 - EndingHudSlot.TOAST_BOTTOM - height,
                EndingHudSlot.TOAST_WIDTH, height, List.of(PLACE_640)), "挪完不许再压框");
    }

    @Test
    @DisplayName("854×480 没遮挡就居中，三条")
    void toastCenteredAt854() {
        double[] slot = EndingHudSlot.toastSlot(854, 480, EndingPanel.PANEL_TOP,
                EndingToastBand.panelMaxHeight(480), List.of(PLACE_854));
        assertNotNull(slot);
        assertEquals(3.0, slot[1], 0.001);
        assertEquals(317.0, slot[0], 0.001, "(854 - 220) / 2 取整");
    }

    @Test
    @DisplayName("横向全占满就少挂一行，还不成就整块不画（返回 null）")
    void toastDropsRowsWhenNoRoomAtAll() {
        GodPanelLayout.Box full = new GodPanelLayout.Box(0, 300, 640, 60);
        double[] slot = EndingHudSlot.toastSlot(640, 360, EndingPanel.PANEL_TOP,
                EndingToastBand.panelMaxHeight(360), List.of(full));
        assertTrue(slot == null || slot[1] < 3, "被挡的时候不许硬挂三条");
        GodPanelLayout.Box everything = new GodPanelLayout.Box(0, 0, 640, 360);
        assertEquals(null, EndingHudSlot.toastSlot(640, 360, EndingPanel.PANEL_TOP,
                EndingToastBand.panelMaxHeight(360), List.of(everything)), "整屏都被占就一条都不画");
    }
}
