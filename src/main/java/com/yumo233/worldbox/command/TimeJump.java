package com.yumo233.worldbox.command;

import java.util.Locale;

/**
 * {@code /worldbox time jump <duration>} 的时间参数解析，纯 Java，方便单测。
 *
 * <p>接受的写法（大小写不敏感）：{@code 3}、{@code 3d}、{@code 2y}、{@code 3天}、{@code 2年}。
 * 不带单位按天算；1 年固定 365 天，一次最多 {@link #MAX_DAYS} 天（10 年）。</p>
 */
public final class TimeJump {

    /** 游戏内一年按 365 天算（和原版 WorldBox 的节奏换算一致）。 */
    public static final int DAYS_PER_YEAR = 365;

    /** 一条指令一次最多跳 10 年：再大已经没信息量，只会白烧 CPU。 */
    public static final int MAX_DAYS = DAYS_PER_YEAR * 10;

    private TimeJump() {
    }

    /**
     * 解析天数。只认整数，拒收负数、小数、空串和超上限。
     *
     * @throws IllegalArgumentException 参数不合法，{@code getMessage()} 是可以直接回给玩家的中文说明
     */
    public static int parseDays(String raw) {
        if (raw == null || raw.isBlank()) {
            throw new IllegalArgumentException("要写跳多久，例如 30d、1y 或 3天");
        }
        String text = raw.trim().toLowerCase(Locale.ROOT);

        long multiplier;
        if (text.endsWith("天")) {
            multiplier = 1L;
            text = text.substring(0, text.length() - 1);
        } else if (text.endsWith("年")) {
            multiplier = DAYS_PER_YEAR;
            text = text.substring(0, text.length() - 1);
        } else if (text.endsWith("d")) {
            multiplier = 1L;
            text = text.substring(0, text.length() - 1);
        } else if (text.endsWith("y")) {
            multiplier = DAYS_PER_YEAR;
            text = text.substring(0, text.length() - 1);
        } else {
            multiplier = 1L;
        }

        text = text.trim();
        if (text.isEmpty()) {
            throw new IllegalArgumentException("单位前面缺数字，例如 30d、1y");
        }
        if (text.length() > 6) {
            throw new IllegalArgumentException("一次最多跳 " + MAX_DAYS + " 天（" + (MAX_DAYS / DAYS_PER_YEAR) + " 年）");
        }
        long value = 0L;
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c < '0' || c > '9') {
                throw new IllegalArgumentException("只认整数天数，例如 30d、1y（收到 " + raw.trim() + "）");
            }
            value = value * 10L + (c - '0');
        }

        long days = value * multiplier;
        if (days <= 0L) {
            throw new IllegalArgumentException("跳的天数必须大于 0");
        }
        if (days > MAX_DAYS) {
            throw new IllegalArgumentException("一次最多跳 " + MAX_DAYS + " 天（" + (MAX_DAYS / DAYS_PER_YEAR) + " 年）");
        }
        return (int) days;
    }

    /** 给反馈文案用：{@code 400 → "400 天（约 1 年 35 天）"}。 */
    public static String describe(int days) {
        if (days < DAYS_PER_YEAR) {
            return days + " 天";
        }
        int years = days / DAYS_PER_YEAR;
        int rest = days % DAYS_PER_YEAR;
        return rest == 0
                ? days + " 天（" + years + " 年）"
                : days + " 天（约 " + years + " 年 " + rest + " 天）";
    }
}
