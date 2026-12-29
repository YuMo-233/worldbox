package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 王座顶栏与加冕演出的纯逻辑（Item 373 Phase 2B）。
 *
 * <p>年号从「承平」起算：开局那天（reignDays = 0）是承平元年，满 360 天进承平二年。
 * 兵 / 粮 / 民心三个数字只做读值夹取，不自己发明数据。</p>
 */
class RoyalCourtTest {

    @Test
    void resumeKeepsReignAndDoesNotReplayTheCoronation() {
        assertFalse(RoyalCourt.arrivingAtFounding(18, false, -1));
        assertTrue(RoyalCourt.arrivingAtFounding(0, false, -1));
        assertTrue(RoyalCourt.arrivingAtFounding(2, true, 0));
        assertTrue(RoyalCourt.arrivingAtFounding(1, false, 360));
        assertEquals(18, RoyalCourt.currentThrone("甲", 18, 12, 340, 62).reignDays());
        assertEquals("承平二年", RoyalCourt.currentThrone("甲", 360, 12, 340, 62).era());
    }

    @Test
    @DisplayName("年号：开局日是承平元年，满一年进二年，中文数字到九十九后回落阿拉伯数字")
    void eraNameFollowsReignDays() {
        assertEquals("承平元年", RoyalCourt.eraName(0));
        assertEquals("承平元年", RoyalCourt.eraName(359));
        assertEquals("承平二年", RoyalCourt.eraName(360));
        assertEquals("承平十年", RoyalCourt.eraName(360L * 9));
        assertEquals("承平十一年", RoyalCourt.eraName(360L * 10));
        assertEquals("承平二十年", RoyalCourt.eraName(360L * 19));
        assertEquals("承平二十一年", RoyalCourt.eraName(360L * 20));
        assertEquals("承平一百零一年", RoyalCourt.eraName(360L * 100));
        assertEquals("承平元年", RoyalCourt.eraName(-5), "负数按开局日算");
    }

    @Test
    @DisplayName("在位天数 = 当前日 − 开局日，负数夹到 0")
    void reignDaysIsDayMinusStartDay() {
        RoyalCourt.Throne t = RoyalCourt.throne("大周", 12, 3, 120, 340, 62);
        assertEquals("大周", t.nation());
        assertEquals(9, t.reignDays());
        assertEquals("承平元年", t.era());
        assertEquals(120, t.troops());
        assertEquals(340, t.food());
        assertEquals(62, t.mood());
        assertEquals(0, RoyalCourt.throne("大周", 2, 5, 1, 1, 1).reignDays(), "开局日之后不会比开局更早");
    }

    @Test
    @DisplayName("兵粮民心不做假数：负数夹 0，民心夹 0..100")
    void numbersAreClampedNotInvented() {
        RoyalCourt.Throne t = RoyalCourt.throne("", 0, 0, -3, -1, 180);
        assertEquals(0, t.troops());
        assertEquals(0, t.food());
        assertEquals(100, t.mood());
        assertEquals(0, RoyalCourt.throne("x", 0, 0, 0, 0, -9).mood());
    }

    @Test
    @DisplayName("加冕演出 ≤3 秒：0 显王座王冠、1 落印、2 四样同时在画面上，满时长后关掉")
    void coronationStagesFitInThreeSeconds() {
        assertTrue(RoyalCourt.CORONATION_MILLIS <= 3000L, "整场演出不超过 3 秒，实际 " + RoyalCourt.CORONATION_MILLIS);
        assertEquals(0, RoyalCourt.coronationStage(0));
        assertEquals(0, RoyalCourt.coronationStage(RoyalCourt.STAGE_CROWN_UNTIL - 1));
        assertEquals(1, RoyalCourt.coronationStage(RoyalCourt.STAGE_CROWN_UNTIL));
        assertEquals(1, RoyalCourt.coronationStage(RoyalCourt.STAGE_SEAL_UNTIL - 1));
        assertEquals(2, RoyalCourt.coronationStage(RoyalCourt.STAGE_SEAL_UNTIL));
        assertEquals(2, RoyalCourt.coronationStage(RoyalCourt.CORONATION_MILLIS - 1));
        assertEquals(-1, RoyalCourt.coronationStage(RoyalCourt.CORONATION_MILLIS));
        assertEquals(-1, RoyalCourt.coronationStage(99999));
        assertEquals(-1, RoyalCourt.coronationStage(-1));
    }

    @Test
    @DisplayName("加冕那句固定是「承平元年，你即位」，不写第二句也不带问号按钮")
    void coronationLineIsTheOnlyLine() {
        String line = RoyalCourt.CORONATION_LINE;
        assertEquals("承平元年，你即位", line);
        assertFalse(line.contains("?") || line.contains("？"), "不是提问");
        assertFalse(line.contains("→") || line.contains("•"), "不带待办") ;
    }
}
