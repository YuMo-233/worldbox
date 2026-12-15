package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.SimRules;

/**
 * 单局时长（Item 298 / 300）：规则字段 {@code maxGameDays} 直接给天数，
 * {@code 现实分钟 = 天数 × 2 ÷ 速度倍率 ÷ 60}，1 年 = 360 天。
 *
 * <p>钉死的数：默认 7200 天 = 20 年，4× 下 60 分钟、1× 下 240 分钟、8× 下 30 分钟；
 * 不限时（0 天）不算天数、也不显示剩余分钟；暂停（速度 0）换算不出分钟，已走的天数照扣。</p>
 */
class GameDurationTest {

    @Test
    void default_is_twenty_years_and_7200_days() {
        assertEquals(7200L, GameDuration.totalDays(7200));
        assertEquals(20L, GameDuration.years(7200L));
        assertEquals(GameDuration.DAYS_PER_YEAR * 20L, GameDuration.totalDays(7200),
                "20 年 × 360 天 必须正好等于默认值 7200 天");
        assertEquals(7200L, GameDuration.remainingDays(0L, 7200), "一天没走，剩余就是总天数");
    }

    @Test
    void constants_come_from_the_mechanism_side() {
        assertEquals(360, GameDuration.DAYS_PER_YEAR);
        assertEquals(2, GameDuration.SECONDS_PER_DAY_AT_1X);
        assertEquals(0, GameDuration.NO_LIMIT_DAYS);
        assertEquals(GameDuration.DAYS_PER_YEAR, SimRules.DAYS_PER_YEAR);
        assertEquals(GameDuration.SECONDS_PER_DAY_AT_1X, SimRules.SECONDS_PER_DAY_AT_1X);
        assertEquals(GameDuration.NO_LIMIT_DAYS, SimRules.GAME_DAYS_UNLIMITED);
    }

    @Test
    void formula_is_days_times_two_seconds_over_speed() {
        // 天数不随速度变：同一局 7200 天，4× 60 分钟、1× 240 分钟、8× 30 分钟
        assertEquals(60L, GameDuration.totalMinutes(7200, 4));
        assertEquals(240L, GameDuration.totalMinutes(7200, 1));
        assertEquals(30L, GameDuration.totalMinutes(7200, 8));
        // 走掉一半：剩 3600 天，按速度折现实分钟
        assertEquals(3600L, GameDuration.remainingDays(3600L, 7200));
        assertEquals(30L, GameDuration.remainingMinutes(3600L, 7200, 4));
        assertEquals(120L, GameDuration.remainingMinutes(3600L, 7200, 1));
        assertEquals(15L, GameDuration.remainingMinutes(3600L, 7200, 8));
    }

    @Test
    void remaining_counts_down_and_stops_at_zero() {
        assertEquals(3600L, GameDuration.remainingDays(3600L, 7200));
        assertEquals(0L, GameDuration.remainingDays(9999L, 7200), "走过头按 0，不出现负数");
        assertEquals(0L, GameDuration.remainingMinutes(9999L, 7200, 4));
        assertEquals(7200L, GameDuration.remainingDays(-5L, 7200), "负数天数按 0 计");
    }

    @Test
    void unlimited_and_paused_are_not_zero_days() {
        assertFalse(GameDuration.limited(0));
        assertTrue(GameDuration.limited(7200));
        assertEquals(0L, GameDuration.totalDays(0), "不限时没有天数上限，调用方走「不限」文案");
        assertEquals(0L, GameDuration.totalMinutes(0, 4));
        assertEquals(0L, GameDuration.totalMinutes(7200, 0), "暂停（倍速 0）换算不出分钟");
        assertEquals(0L, GameDuration.remainingMinutes(100L, 7200, 0), "暂停时不算现实分钟，界面写「暂停中」");
        assertEquals(7100L, GameDuration.remainingDays(100L, 7200), "已走的天数照样扣");
    }
}
