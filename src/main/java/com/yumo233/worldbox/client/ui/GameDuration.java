package com.yumo233.worldbox.client.ui;

/**
 * 单局时长换算（Item 298）：天数 ⇄ 现实分钟。纯算术，不碰 AUI / Minecraft 类型，单测就能钉死。
 *
 * <p>一条恒等式定全部：<b>1 天在 1× 下走 2 秒</b>（模拟核心 {@code TICKS_PER_DAY_AT_1X = 40}、
 * 每 tick 50 ms，合 2000 ms），所以</p>
 *
 * <pre>现实分钟 = 天数 × 2 ÷ 速度倍率 ÷ 60</pre>
 *
 * <p>反过来，服务端给的单局时长（{@code maxGameMinutes}，单位是现实分钟）能换算成这局能跑多少天：</p>
 *
 * <pre>天数 = 分钟 × 60 × 速度倍率 ÷ 2 = 分钟 × 30 × 速度倍率</pre>
 *
 * <p>例：默认 60 分钟、4× → 60 × 30 × 4 = 7200 天，按 {@link #DAYS_PER_YEAR} 折 20 年。</p>
 *
 * <p><b>两个「一年」不是一回事，别合并</b>：界面口径 1 年 = {@code 360} 天（与设置页时长卡同一常量，
 * 20 × 360 = 7200 正好对上默认值）；指令 {@code /worldbox time jump 1y} 走的是
 * {@code TimeJump.DAYS_PER_YEAR = 365}（那条是既有指令口径，带自己的单测，不动它）。
 * 界面上所有「年」都按 360 天算，免得同一个数字在屏幕上两种含义。</p>
 *
 * <p>天数常量与这条公式的最终归属是机制侧（Item 300）的常量接口；接口到位就把
 * {@link #DAYS_PER_YEAR} / {@link #SECONDS_PER_DAY_AT_1X} 换成那边的取值，本类的算术不用改。</p>
 */
public final class GameDuration {

    /** 界面口径：1 年 = 360 天（20 年 = 7200 天，对上默认 60 分钟 × 4×）。 */
    public static final int DAYS_PER_YEAR = 360;

    /** 1 天在 1× 下走多久（秒）：模拟核心 40 tick × 50 ms。 */
    public static final int SECONDS_PER_DAY_AT_1X = 2;

    /** {@code maxGameMinutes} 取这个值表示「不限时」。 */
    public static final int NO_LIMIT_MINUTES = 0;

    /** 一小时 60 分钟、一天 2 秒，合起来的换算系数（60 ÷ 2）。 */
    private static final int MINUTES_PER_DAY_UNIT = 60 / SECONDS_PER_DAY_AT_1X;

    private GameDuration() {}

    /** 这条时长是「不限」吗（0 分钟 = 不限，见 {@code GameRules.MAX_GAME_MINUTES_MIN}）。 */
    public static boolean limited(int maxGameMinutes) {
        return maxGameMinutes > NO_LIMIT_MINUTES;
    }

    /**
     * 这局一共能跑多少天。
     *
     * <p>不限时或速度不在有效档（{@code 0} = 暂停）时返回 {@code 0}：那不是「0 天」，
     * 是「换算不出来」，调用方按 {@link #limited} 与速度自己挑文案。</p>
     */
    public static long totalDays(int maxGameMinutes, int speed) {
        if (!limited(maxGameMinutes) || speed <= 0) {
            return 0L;
        }
        return (long) maxGameMinutes * MINUTES_PER_DAY_UNIT * speed;
    }

    /** 还剩多少天；不比已走的天数少（负数一律按 0）。 */
    public static long remainingDays(long day, int maxGameMinutes, int speed) {
        long total = totalDays(maxGameMinutes, speed);
        if (total <= 0L) {
            return 0L;
        }
        return Math.max(0L, total - Math.max(0L, day));
    }

    /**
     * 还剩多少分钟（现实时间，四舍五入到分钟）。
     *
     * <p>按当前速度外推已走的天数：速度中途被改过时这是个近似值（文案里写的是「约」）。
     * 暂停（{@code speed <= 0}）时现实时钟不走，剩余分钟原样返回。</p>
     */
    public static long remainingMinutes(long day, int maxGameMinutes, int speed) {
        if (!limited(maxGameMinutes)) {
            return 0L;
        }
        if (speed <= 0) {
            return maxGameMinutes;
        }
        double spent = Math.max(0L, day) * (double) SECONDS_PER_DAY_AT_1X / speed / 60.0d;
        return Math.max(0L, Math.round(maxGameMinutes - spent));
    }

    /** 天数折成「几年」（整除，余数由调用方按天显示）。 */
    public static long years(long days) {
        return Math.max(0L, days) / DAYS_PER_YEAR;
    }
}
