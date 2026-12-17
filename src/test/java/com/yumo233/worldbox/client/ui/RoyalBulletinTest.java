package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 战报演出（Item 373 Phase 2B）：只打胜仗读兵数，出征 / 归家靠客户端自己记的出行兵力对出来。
 */
class RoyalBulletinTest {

    private static final int SELF = 1;
    private static final int FOE = 2;

    @Test
    @DisplayName("打胜仗：出征 = 行军时记下的兵力，归家 = 出征 − 折损")
    void attackerWinReportsMarchAndReturn() {
        RoyalBulletin.Tracker t = new RoyalBulletin.Tracker(SELF);
        List<RoyalBulletin.Army> armies = List.of(
                new RoyalBulletin.Army(7, SELF, 300, true),
                new RoyalBulletin.Army(8, SELF, 120, false));
        assertTrue(t.observe(armies, List.of(), 0).isEmpty(), "还没打完不出战报");
        List<RoyalBulletin.Report> out = t.observe(armies, List.of(
                new RoyalBulletin.Battle(501L, 10L, SELF, FOE, 80, 200, true)), 0);
        assertEquals(1, out.size());
        RoyalBulletin.Report r = out.get(0);
        assertFalse(r.defended());
        assertEquals(300, r.sent());
        assertEquals(220, r.returned());
        assertEquals(80, r.ownLoss());
        assertEquals(200, r.foeLoss());
    }

    @Test
    @DisplayName("打输了、别人互打都不出战报；同一场战役重复出现在事件窗口里只报一次")
    void onlyWinsOnce() {
        RoyalBulletin.Tracker t = new RoyalBulletin.Tracker(SELF);
        List<RoyalBulletin.Army> armies = List.of(new RoyalBulletin.Army(7, SELF, 200, true));
        RoyalBulletin.Battle lost = new RoyalBulletin.Battle(502L, 11L, SELF, FOE, 180, 40, false);
        assertTrue(t.observe(armies, List.of(lost), 0).isEmpty(), "败仗不出战报");
        assertTrue(t.observe(armies, List.of(lost), 0).isEmpty(), "同上一条事件再来一遍也不报");
        RoyalBulletin.Battle others = new RoyalBulletin.Battle(503L, 11L, FOE, 3, 10, 20, true);
        assertTrue(t.observe(armies, List.of(others), 0).isEmpty(), "别国之间的仗不关陛下的事");
        RoyalBulletin.Battle win = new RoyalBulletin.Battle(504L, 11L, SELF, FOE, 30, 150, true);
        assertEquals(1, t.observe(armies, List.of(win), 0).size());
        assertTrue(t.observe(armies, List.of(win), 0).isEmpty(), "同一场胜仗只报一次");
    }

    @Test
    @DisplayName("守城打赢：报守军折损与敌军折损，不硬凑出征归家")
    void defenderWinReportsGarrison() {
        RoyalBulletin.Tracker t = new RoyalBulletin.Tracker(SELF);
        List<RoyalBulletin.Report> out = t.observe(List.of(), List.of(
                new RoyalBulletin.Battle(505L, 12L, FOE, SELF, 210, 45, false)), 0);
        assertEquals(1, out.size());
        RoyalBulletin.Report r = out.get(0);
        assertTrue(r.defended());
        assertEquals(45, r.ownLoss());
        assertEquals(210, r.foeLoss());
    }

    @Test
    @DisplayName("没记到行军兵力时用折损 + 现存兵力兜底，数字不出现负数")
    void fallbackNumbersStayNonNegative() {
        RoyalBulletin.Tracker t = new RoyalBulletin.Tracker(SELF);
        t.observe(List.of(new RoyalBulletin.Army(9, SELF, 150, false)), List.of(), 0);
        List<RoyalBulletin.Report> out = t.observe(
                List.of(new RoyalBulletin.Army(9, SELF, 150, false)),
                List.of(new RoyalBulletin.Battle(506L, 13L, SELF, FOE, 60, 90, true)), 150);
        assertEquals(1, out.size());
        assertEquals(210, out.get(0).sent(), "兜底 = 折损 60 + 现存 150");
        assertEquals(150, out.get(0).returned());
        RoyalBulletin.Tracker empty = new RoyalBulletin.Tracker(SELF);
        List<RoyalBulletin.Report> out2 = empty.observe(List.of(), List.of(
                new RoyalBulletin.Battle(507L, 13L, SELF, FOE, 40, 50, true)), 0);
        assertEquals(FOE, out.get(0).foeId());
        assertEquals(1, out2.size());
        assertTrue(out2.get(0).returned() >= 0, "归家兵力不会是负的");
    }
}
