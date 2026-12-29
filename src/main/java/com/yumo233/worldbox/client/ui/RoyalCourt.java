package com.yumo233.worldbox.client.ui;

/**
 * Item 373 Phase 2B：王座栏与加冕演出的纯计算（不碰 net.minecraft / AUI，便于 JUnit 直测）。
 *
 * <p>口径（任务钉死，不许自创）：</p>
 * <ul>
 *   <li>年号「承平」，开局日为元年：{@code year = 在位天数 / 360 + 1}，1 年写「元」，其余写中文数字。</li>
 *   <li>在位天数 = 当前 day − 开局 day（开局 day = 第一次进入 RUNNING 的快照日）。</li>
  *   <li>加冕演出总长 {@link #CORONATION_MILLIS} = 2600ms（硬性上限 3 秒，留出 tick 粒度余量）。</li>
 *   <li>加冕那一句固定为「承平元年，你即位」。</li>
 * </ul>
 */
public final class RoyalCourt {

    /** 年号（任务固定）。 */
    public static final String ERA_NAME = "承平";

    /** 一年按 360 天算（与原版沙盘「1 年 = 360 天」口径一致）。 */
    public static final long DAYS_PER_YEAR = 360L;

    /** 加冕演出总时长（毫秒）。任务上限 ≤3s，这里取 2600 留出低帧率下 tick 粒度的余量。 */
    public static final long CORONATION_MILLIS = 2600L;

    /**
      * 阶段切点：0..600 王座/王冠，600..1200 国号落印，1200..2600 定格一句。
     * 阶段 2 起四样（王座横条 / 王冠 / 国号印 / 一句）同时在场，留 1.6 秒给截图门禁抓全。
     */
    public static final long STAGE_CROWN_UNTIL = 600L;
    public static final long STAGE_SEAL_UNTIL = 1200L;

    /** 加冕那一句（任务原文）。 */
    public static final String CORONATION_LINE = "承平元年，你即位";

    private static final String[] CN_DIGITS = {"零", "一", "二", "三", "四", "五", "六", "七", "八", "九"};

    /**
     * 王座栏的一份读数：国号、年号、在位天数、兵 / 粮 / 民心（常驻数字只有这三个）。
     */
    public record Throne(String nation, String era, long reignDays, int troops, int food, int mood) {}

    private RoyalCourt() {}

    static boolean arrivingAtFounding(long day, boolean fromPlacement, long previousDay) {
        return day == 0 || fromPlacement || (previousDay >= 0 && day < previousDay);
    }

    /** 正式局从第零天开始，读档和重新连接只会改变客户端收到第一份快照的日期。 */
    static Throne currentThrone(String nation, long day, int troops, int food, int mood) {
        return throne(nation, day, 0L, troops, food, mood);
    }

    /** 开局起算的在位天数（day 比开局日早时钳到 0，不出现负数）。 */
    public static long reignDays(long day, long startDay) {
        if (startDay < 0L) {
            return 0L;
        }
        return Math.max(0L, day - startDay);
    }

    /** 年号写法：第 1 年 = 承平元年，第 2 年 = 承平二年，……，1000 年起退成阿拉伯数字。 */
    public static String eraName(long reignDays) {
        long year = Math.max(1L, Math.max(0L, reignDays) / DAYS_PER_YEAR + 1L);
        return ERA_NAME + (year == 1L ? "元" : chineseNumber(year)) + "年";
    }

    /** 1..999 写中文数字（十 / 十一 / 二十 / 一百零一），再往上直接用阿拉伯数字。 */
    static String chineseNumber(long n) {
        if (n < 1L || n > 999L) {
            return Long.toString(n);
        }
        if (n < 10L) {
            return CN_DIGITS[(int) n];
        }
        int hundreds = (int) (n / 100L);
        int tens = (int) ((n / 10L) % 10L);
        int ones = (int) (n % 10L);
        StringBuilder sb = new StringBuilder();
        if (hundreds > 0) {
            sb.append(CN_DIGITS[hundreds]).append("百");
            if (tens == 0 && ones > 0) {
                sb.append("零");
            }
        }
        if (tens > 0) {
            if (!(hundreds == 0 && tens == 1)) {
                sb.append(CN_DIGITS[tens]);
            }
            sb.append("十");
        }
        if (ones > 0) {
            sb.append(CN_DIGITS[ones]);
        }
        return sb.toString();
    }

    /** 把快照里的原始读数收成一份王座栏读数；缺省/越界一律钳到合法区间。 */
    public static Throne throne(String nation, long day, long startDay, int troops, int food, int mood) {
        long reign = reignDays(day, startDay);
        return new Throne(
                nation == null ? "" : nation,
                eraName(reign),
                reign,
                Math.max(0, troops),
                Math.max(0, food),
                Math.max(0, Math.min(100, mood)));
    }

    /**
     * 加冕演出当前阶段：0 = 王座 / 王冠，1 = 国号落印，2 = 定格一句（三样都在画面上）；
     * -1 = 演出已结束（调用方该收场了）。
     */
    public static int coronationStage(long elapsedMillis) {
        if (elapsedMillis < 0L || elapsedMillis >= CORONATION_MILLIS) {
            return -1;
        }
        if (elapsedMillis < STAGE_CROWN_UNTIL) {
            return 0;
        }
        if (elapsedMillis < STAGE_SEAL_UNTIL) {
            return 1;
        }
        return 2;
    }
}
