package com.yumo233.worldbox.sim.internal.behaviour;

import com.yumo233.worldbox.sim.SimRules;

/**
 * 城级锚点：家点 / 工作点 / 食物点（ADR 0023 决定第 2 节「回家 / 求职 / 进食」的落点）。
 *
 * <p>sim 层原本没有这些坐标，A3 补一份<b>最简的城级锚点</b>：全部由 (世界种子, 城 id, 城中心)
 * 确定性派生，同存档重放得到同一组点，<b>不引入任何新经济系统</b>——它们只是「往哪走」的目的地，
 * 不产生资源、不改人口、不改战斗。</p>
 *
 * <p>三个点的取法（都在城的疆域半径内，人不会走到城墙外）：</p>
 * <ul>
 *   <li><b>家点</b>：每个居民各自一个（由居民 id 派生），落在城中心附近一圈——这样「回家」是回自己的家，
 *       而不是全城人挤同一个点。</li>
 *   <li><b>工作点</b>：每座城一个（由城 id 派生），落在城中心偏一侧。</li>
 *   <li><b>食物点</b>：每座城一个（由城 id 派生），落在城中心偏另一侧。</li>
 * </ul>
 *
 * <p>纯 Java，不碰 Minecraft，单测直接验「同参数同坐标、落在疆域内、三点不重叠成一坨」。</p>
 */
public final class ResidentAnchors {

    /** 家点离城中心的最大半径占比（相对疆域半径）。 */
    private static final double HOME_RADIUS_FRACTION = 0.25;
    /** 工作点 / 食物点离城中心的最大半径占比。 */
    private static final double JOB_RADIUS_FRACTION = 0.45;
    /** 家点 / 工作点 / 食物点的用途槽（喂给 mix，保证互不相同的哈希）。 */
    private static final int SLOT_HOME = 0x4A0;
    private static final int SLOT_JOB = 0x4B0;
    private static final int SLOT_FOOD = 0x4C0;

    private ResidentAnchors() {
    }

    /** 一个锚点的世界坐标（格，浮点）。 */
    public record Point(double x, double z) {
    }

    /**
     * 某个居民的家点（世界坐标）。由 (种子, 城 id, 居民 id) 确定性派生，落在城中心附近。
     *
     * @param worldSeed       世界种子
     * @param cityId          城 id
     * @param residentId      居民 id
     * @param cityX           城中心 x（格）
     * @param cityZ           城中心 z（格）
     * @param territoryRadius 城的疆域半径（格）
     */
    public static Point home(long worldSeed, int cityId, int residentId,
                             int cityX, int cityZ, int territoryRadius) {
        double r = Math.max(0, territoryRadius) * HOME_RADIUS_FRACTION;
        return discPoint(SimRules.mix(worldSeed, SLOT_HOME, cityId, residentId), cityX, cityZ, r);
    }

    /** 某座城的工作点（世界坐标）。由 (种子, 城 id) 确定性派生。 */
    public static Point work(long worldSeed, int cityId, int cityX, int cityZ, int territoryRadius) {
        double r = Math.max(0, territoryRadius) * JOB_RADIUS_FRACTION;
        return discPoint(SimRules.mix(worldSeed, SLOT_JOB, cityId, 0), cityX, cityZ, r);
    }

    /** 各工种有各自的片区，同工种的居民也有不同落点。 */
    public static Point work(long seed, int cityId, int residentId, int job, int x, int z, int radius) {
        double outer = Math.max(0, radius) * JOB_RADIUS_FRACTION;
        double angle = unit(SimRules.mix(seed, SLOT_JOB, cityId, job)) * 2 * Math.PI;
        double centerX = x + Math.cos(angle) * outer * 0.72;
        double centerZ = z + Math.sin(angle) * outer * 0.72;
        return discPoint(SimRules.mix(seed, SLOT_JOB + job + 1, cityId, residentId),
                centerX, centerZ, outer * 0.28);
    }

    /** 按宅地编号独立评分。列表重排和添加住宅时，其他住宅的相对顺序保持稳定。 */
    public static long addressScore(int cityId, int family, int lot) {
        return SimRules.mix(cityId, SLOT_HOME, family, lot);
    }

    /** 某座城的食物点（世界坐标）。由 (种子, 城 id) 确定性派生。 */
    public static Point food(long worldSeed, int cityId, int cityX, int cityZ, int territoryRadius) {
        double r = Math.max(0, territoryRadius) * JOB_RADIUS_FRACTION;
        return discPoint(SimRules.mix(worldSeed, SLOT_FOOD, cityId, 0), cityX, cityZ, r);
    }

    /** 把一个 long 哈希摊成圆盘内一个点：角度取高 32 位，半径取低 32 位开根号（分布均匀）。 */
    private static Point discPoint(long hash, double centerX, double centerZ, double radius) {
        double angleUnit = unit(hash);
        double radiusUnit = unit(mix(hash));
        double angle = angleUnit * Math.PI * 2.0;
        double r = radius * Math.sqrt(radiusUnit);
        return new Point(centerX + Math.cos(angle) * r, centerZ + Math.sin(angle) * r);
    }

    /** 把一个 long 摊成 [0,1)。 */
    private static double unit(long hash) {
        return (hash >>> 11) / (double) (1L << 53);
    }

    /** 再打散一次（避免角度和半径用同一段位）。 */
    private static long mix(long value) {
        long v = value;
        v = (v ^ (v >>> 33)) * 0xFF51AFD7ED558CCDL;
        v = (v ^ (v >>> 33)) * 0xC4CEB9FE1A85EC53L;
        return v ^ (v >>> 33);
    }
}
