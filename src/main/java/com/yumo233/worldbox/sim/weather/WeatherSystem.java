package com.yumo233.worldbox.sim.weather;

import com.yumo233.worldbox.sim.internal.SimRandom;

/**
 * 确定性天气系统（Item 694 bucket：658）。
 *
 * <p>天气是「世界种子 + 第几天」的纯函数（{@link #weatherOn}），不吃帧率、同 seed 同结果。
 * 服务端每天调 {@link #onNewDay} 推进并缓存当前天气；客户端 / AI 用 {@link #forecast}
 * 看未来几天的天气（预警用）。</p>
 */
public final class WeatherSystem {

    /** 抽签用途号。 */
    private static final int PURPOSE = 0x694;

    private Weather cached = Weather.CLEAR;
    private int cachedDay = -1;

    /** 当前（最近一次 {@link #onNewDay} 缓存的）天气。 */
    public Weather current() {
        return this.cached;
    }

    /**
     * 第 {@code day} 天（从 0 起）的天气。纯函数、可回放。
     */
    public static Weather weatherOn(long seed, int day) {
        Weather w = Weather.CLEAR;
        int daysLeft = 0;
        for (int d = 0; d <= day; d++) {
            if (daysLeft <= 0) {
                w = roll(seed, d);
                daysLeft = duration(seed, d);
            }
            daysLeft--;
        }
        return w;
    }

    /**
     * 新的一天：推进并缓存天气。同一 {@code day} 重复调用是幂等的。
     *
     * @return 当天的天气
     */
    public Weather onNewDay(long seed, int day) {
        if (day == this.cachedDay) {
            return this.cached;
        }
        Weather w = weatherOn(seed, day);
        this.cached = w;
        this.cachedDay = day;
        return w;
    }

    /**
     * 未来 {@code horizon} 天的天气预报（含当天）。用于预警 / AI。
     */
    public static Weather[] forecast(long seed, int fromDay, int horizon) {
        Weather[] out = new Weather[Math.max(0, horizon)];
        for (int i = 0; i < out.length; i++) {
            out[i] = weatherOn(seed, fromDay + i);
        }
        return out;
    }

    /** 未来 {@code horizon} 天内是否会出现坏天气（雨 / 暴风雨 / 热浪）。 */
    public static boolean badWeatherAhead(long seed, int fromDay, int horizon) {
        for (int i = 0; i < horizon; i++) {
            Weather w = weatherOn(seed, fromDay + i);
            if (w == Weather.STORM || w == Weather.HEAT) {
                return true;
            }
        }
        return false;
    }

    private static Weather roll(long seed, int day) {
        double u = SimRandom.unit(seed, day, PURPOSE, 0);
        if (u < 0.45d) {
            return Weather.CLEAR;
        }
        if (u < 0.65d) {
            return Weather.RAIN;
        }
        if (u < 0.78d) {
            return Weather.STORM;
        }
        if (u < 0.88d) {
            return Weather.SNOW;
        }
        if (u < 0.95d) {
            return Weather.FOG;
        }
        return Weather.HEAT;
    }

    private static int duration(long seed, int day) {
        double d = SimRandom.unit(seed, day, PURPOSE, 1);
        return 1 + (int) (d * 3.0d); // 1..3 天
    }
}
