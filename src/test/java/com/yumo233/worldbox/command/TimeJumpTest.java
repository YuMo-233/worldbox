package com.yumo233.worldbox.command;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** {@link TimeJump} 的参数解析：{@code 30d} / {@code 1y} / {@code 3天} / {@code 2年}。 */
class TimeJumpTest {

    @Test
    void parses_days_and_years() {
        assertEquals(30, TimeJump.parseDays("30d"));
        assertEquals(30, TimeJump.parseDays("30"));
        assertEquals(7, TimeJump.parseDays("7D"), "单位大小写不敏感");
        assertEquals(365, TimeJump.parseDays("1y"));
        assertEquals(730, TimeJump.parseDays("2Y"));
        assertEquals(3, TimeJump.parseDays("3天"));
        assertEquals(365, TimeJump.parseDays("1年"));
        assertEquals(3650, TimeJump.parseDays("10y"), "刚好上限要能过");
        assertEquals(3650, TimeJump.parseDays("10年"));
        assertEquals(1, TimeJump.parseDays(" 1d "), "两头空格可以忽略");
    }

    @Test
    void rejects_nonsense() {
        for (String bad : new String[]{null, "", "  ", "d", "y", "0d", "0", "-1d", "1.5d", "abc", "1e3", "1 2d"}) {
            assertThrows(IllegalArgumentException.class, () -> TimeJump.parseDays(bad),
                    "参数 " + bad + " 应该被拒");
        }
    }

    @Test
    void rejects_over_the_cap() {
        IllegalArgumentException e = assertThrows(IllegalArgumentException.class,
                () -> TimeJump.parseDays("11y"));
        assertTrue(e.getMessage().contains("3650"), "超上限的提示要写清最多多少天：" + e.getMessage());
        assertThrows(IllegalArgumentException.class, () -> TimeJump.parseDays("3651d"));
        assertThrows(IllegalArgumentException.class, () -> TimeJump.parseDays("99999999d"));
    }

    @Test
    void describes_days_and_years() {
        assertEquals("30 天", TimeJump.describe(30));
        assertEquals("365 天（1 年）", TimeJump.describe(365));
        assertTrue(TimeJump.describe(400).contains("1 年 35 天"), TimeJump.describe(400));
    }
}