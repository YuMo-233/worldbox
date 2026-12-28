package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.SimRules;

/**
 * 等级或粮情跨档时记一条，持续调粮不逐日刷屏。出征、分城沿用五参数构造器。
 *
 * @param cityId     哪座城
 * @param popBefore  变化前人口
 * @param popAfter   变化后人口
 * @param tierBefore 变化前等级
 * @param tierAfter  变化后等级
 * @param foodBefore 日初粮情
 * @param foodAfter  日结粮情
 * @param relief     本次变化当日收到的救济粮
 */
public record CityGrowth(int cityId, int popBefore, int popAfter, int tierBefore, int tierAfter,
                         FoodState foodBefore, FoodState foodAfter, int relief) {

    public CityGrowth(int cityId, int popBefore, int popAfter, int tierBefore, int tierAfter) {
        this(cityId, popBefore, popAfter, tierBefore, tierAfter, FoodState.UNKNOWN, FoodState.UNKNOWN, 0);
    }

    public enum FoodState { UNKNOWN, FAMINE, RATIONED, SEEDED }

    /** 和分城、农田播种统一，人均留足两天口粮。 */
    static long seedReserve(int population) {
        return (long) Math.max(1, population) * SimRules.EXPAND_MIN_FOOD_DAYS;
    }

    public static FoodState foodState(int population, int food) {
        if (food <= 0) {
            return FoodState.FAMINE;
        }
        return food < seedReserve(population) ? FoodState.RATIONED : FoodState.SEEDED;
    }

    public boolean tierChanged() {
        return tierAfter != tierBefore;
    }

    /** 一行文字描述，给调试指令与日志用。 */
    public String describe() {
        String change = foodBefore == foodAfter ? "" : switch (foodAfter) {
            case FAMINE -> " 断粮";
            case RATIONED -> " 限粮，暂停增长";
            case SEEDED -> " 备足种粮，恢复播种";
            case UNKNOWN -> "";
        };
        return "生长 城#" + cityId + " 人口 " + popBefore + "→" + popAfter
                + " 等级 " + tierBefore + "→" + tierAfter + change
                + (relief > 0 ? " 收到救济粮 " + relief : "");
    }
}
