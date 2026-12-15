package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * Item 298 的时长换算：{@code 现实分钟 = 天数 × 2 ÷ 速度倍率 ÷ 60}，1 年 = 360 天。
 *
 * <p>钉死的三组数：默认 60 分钟在 4× 下 = 7200 天 = 20 年；1× 下 = 1800 天（5 年）；
 * 不限时（0 分钟）不算天数、也不显示剩余分钟。</p>
 */
class GameDurationTest {

    @Test
    void default_sixty_minutes_at_four_times_is_twenty_years() {
        assertEquals(7200L, GameDuration.totalDays(60, 4));
        assertEquals(20L, GameDuration.years(GameDuration.totalDays(60, 4)));
        assertEquals(GameDuration.DAYS_PER_YEAR * 20L, GameDuration.totalDays(60, 4),
                "20 年 × 360 天 必须正好等于默认值换算出来的 7200 天");
    }

    @Test
    void formula_is_days_times_two_seconds_over_speed() {
        // 360 天在 1× 下 = 360 × 2 秒 = 12 分钟；同一段现实时间在 4× 下能跑 1440 天
        assertEquals(360L, GameDuration.totalDays(12, 1));
        assertEquals(1440L, GameDuration.totalDays(12, 4));
        assertEquals(0L, GameDuration.remainingMinutes(360L, 12, 1), "走满一年正好用完 12 分钟");
        assertEquals(6L, GameDuration.remainingMinutes(180L, 12, 1), "走半天剩一半");
        assertEquals(9L, GameDuration.remainingMinutes(180L, 12, 2), "速度翻倍，走同样天数只花一半时间，剩下更多");
    }

    @Test
    void remaining_counts_down_and_stops_at_zero() {
        assertEquals(7200L, GameDuration.remainingDays(0L, 60, 4));
        assertEquals(3600L, GameDuration.remainingDays(3600L, 60, 4));
        assertEquals(0L, GameDuration.remainingDays(9999L, 60, 4), "走过头按 0，不出现负数");
        assertEquals(0L, GameDuration.remainingMinutes(9999L, 60, 4));
    }

    @Test
    void unlimited_and_paused_are_not_zero_days() {
        assertFalse(GameDuration.limited(0));
        assertTrue(GameDuration.limited(60));
        assertEquals(0L, GameDuration.totalDays(0, 4), "不限时换算不出天数，调用方走「不限」文案");
        assertEquals(0L, GameDuration.totalDays(60, 0), "暂停时倍速为 0，同样换算不出来");
        assertEquals(60L, GameDuration.remainingMinutes(100L, 60, 0), "暂停时现实时钟不走，剩余分钟不动");
    }
}
