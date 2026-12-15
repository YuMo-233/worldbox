package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.sim.SimRules;

/**
 * 单局时长换算：天数 ⇄ 现实分钟。纯算术，不碰 AUI / Minecraft 类型，单测就能钉死。
 *
 * <p>单位是<b>天</b>：规则字段 {@code maxGameDays}（{@code GameRules.Field.MAX_GAME_DAYS}）直接给天数，
 * 速度不进这个字段 —— 一局 7200 天，1× 要 240 现实分钟、4× 只要 60 分钟，天数本身不变。
 * 天数常量与折算公式的权威出处在机制侧 {@link SimRules}，本类只转发，别在这里另立一份。</p>
 *
 * <pre>现实分钟 = 天数 × 2 ÷ 速度倍率 ÷ 60</pre>
 *
 * <p>例：默认 7200 天 = 20 年，4× 下约 60 分钟。</p>
 *
 * <p><b>两个「一年」不是一回事，别合并</b>：界面口径 1 年 = {@code 360} 天
 * （{@link SimRules#DAYS_PER_YEAR}）；指令 {@code /worldbox time jump 1y} 走的是
 * {@code TimeJump.DAYS_PER_YEAR = 365}（那条是既有指令口径，带自己的单测，不动它）。</p>
 */
public final class GameDuration {

    /** 界面口径：1 年 = 360 天。 */
    public static final int DAYS_PER_YEAR = SimRules.DAYS_PER_YEAR;

    /** 1 天在 1× 下走多久（秒）：模拟核心 40 tick × 50 ms。 */
    public static final int SECONDS_PER_DAY_AT_1X = SimRules.SECONDS_PER_DAY_AT_1X;

    /** {@code maxGameDays} 取这个值表示「不限时」。 */
    public static final int NO_LIMIT_DAYS = SimRules.GAME_DAYS_UNLIMITED;

    private GameDuration() {}

    /** 这条时长是「不限」吗（0 天 = 不限，见 {@code GameRules.MAX_GAME_DAYS_MIN}）。 */
    public static boolean limited(int maxGameDays) {
        return maxGameDays > NO_LIMIT_DAYS;
    }

    /**
     * 这局一共能跑多少天：天数就是天数，跟速度无关。
     *
     * <p>不限时返回 {@code 0}：那不是「0 天」，调用方按 {@link #limited} 自己挑文案。</p>
     */
    public static long totalDays(int maxGameDays) {
        return limited(maxGameDays) ? maxGameDays : 0L;
    }

    /**
     * 还剩多少天。
     *
     * <p>已走的天数在暂停时不涨（{@code SimView.day()} 冻结），所以剩余天数自然也不会往下掉 ——
     * 「暂停不推进单局计时」这条语义就是这么来的，不需要另记一个墙钟。</p>
     */
    public static long remainingDays(long day, int maxGameDays) {
        long total = totalDays(maxGameDays);
        if (total <= 0L) {
            return 0L;
        }
        return Math.max(0L, total - Math.max(0L, day));
    }

    /** 整局天数折现实分钟（四舍五入）；不限时或暂停（{@code speed <= 0}）返回 0。 */
    public static long totalMinutes(int maxGameDays, int speed) {
        return SimRules.minutesForDays(totalDays(maxGameDays), speed);
    }

    /** 剩余天数折现实分钟（四舍五入）；不限时或暂停（{@code speed <= 0}）返回 0。 */
    public static long remainingMinutes(long day, int maxGameDays, int speed) {
        return SimRules.minutesForDays(remainingDays(day, maxGameDays), speed);
    }

    /** 天数折成「几年」（整除，余数由调用方按天显示）。 */
    public static long years(long days) {
        return SimRules.yearsForDays(days);
    }
}
