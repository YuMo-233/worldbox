package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.SimControl;

/**
 * 居民在世界里的位置（A2 的简化版）。
 *
 * <p>A2 的名册只存「这个人归哪座城」，没存坐标（那是 A3 的事）。为了让居民先能被画出来，
 * 这里按 <b>(cityId, residentId) 的哈希</b>在城中心周围撒一个<b>固定点</b>：同一个人每次读出来的
 * 位置完全一样（客户端每帧算也不会抖），不会因为帧率或存档往返而变。</p>
 *
 * <p>撒点半径是 {@code min(12, 城疆域半径 × 0.3)} 格，落在城里而不是城墙外。纯 Java，
 * 不依赖 Minecraft，单测可以直接验「同一组 id 位置稳定、不同 id 不重叠成一坨」。</p>
 */
public final class ResidentPlacement {

    /** 撒点半径上限（格）。城再大也只在城中心 12 格内撒，人不会站到城墙根外边去。 */
    public static final double MAX_OFFSET = 12.0;

    /** 撒点半径取城疆域半径的多少倍。 */
    public static final double RADIUS_FRACTION = 0.3;

    private ResidentPlacement() {
    }

    /** 这座城撒点用的半径：{@code min(12, territoryRadius * 0.3)}。 */
    public static double radius(int territoryRadius) {
        return Math.min(MAX_OFFSET, Math.max(0, territoryRadius) * RADIUS_FRACTION);
    }

    /** 居民的世界 X（格，浮点）。 */
    public static float x(int cityId, int residentId, double cityX, int territoryRadius) {
        double r = radius(territoryRadius);
        double angle = unit(cityId, residentId, 0) * Math.PI * 2.0;
        return (float) (cityX + Math.cos(angle) * offset(r, cityId, residentId));
    }

    /** 居民的世界 Z（格，浮点）。 */
    public static float z(int cityId, int residentId, double cityZ, int territoryRadius) {
        double r = radius(territoryRadius);
        double angle = unit(cityId, residentId, 0) * Math.PI * 2.0;
        return (float) (cityZ + Math.sin(angle) * offset(r, cityId, residentId));
    }

    /** 住宅落成前，同户居民在城中心以外的同一片空地各有落脚点。 */
    public static SimControl.Point neighborhood(int cityId, int family, int residentId,
                                                int x, int z, int territoryRadius) {
        double radius = radius(territoryRadius);
        double direction = unit(cityId, family, 0) * 2 * Math.PI;
        double distance = radius * (0.45 + unit(cityId, family, 1) * 0.40);
        double offset = radius * 0.15 * unit(cityId, residentId, 2);
        double angle = unit(cityId, residentId, 3) * 2 * Math.PI;
        return new SimControl.Point(x + Math.cos(direction) * distance + Math.cos(angle) * offset,
                z + Math.sin(direction) * distance + Math.sin(angle) * offset);
    }

    /** 圆盘内均匀分布：半径按 sqrt 取，否则人都挤在城中心。 */
    private static double offset(double radius, int cityId, int residentId) {
        return radius * Math.sqrt(unit(cityId, residentId, 1));
    }

    /** 由 (cityId, residentId, 用途) 得出 [0,1) 的稳定小数。 */
    static double unit(int cityId, int residentId, int which) {
        long h = mix(cityId * 0x9E3779B97F4A7C15L ^ ((long) residentId * 0xC2B2AE3D27D4EB4FL)
                ^ ((long) which * 0x165667B19E3779F9L));
        // 取高 53 位当 [0,1)
        long bits = h >>> 11;
        return bits / (double) (1L << 53);
    }

    private static long mix(long value) {
        long v = value;
        v = (v ^ (v >>> 33)) * 0xFF51AFD7ED558CCDL;
        v = (v ^ (v >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return v ^ (v >>> 33);
    }
}
