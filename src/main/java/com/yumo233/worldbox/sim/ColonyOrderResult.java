package com.yumo233.worldbox.sim;

/** 皇帝分城令的派遣结果，人口、粮食和护卫均已从母城出发。 */
public record ColonyOrderResult(boolean success, String reason,
                                int sourceCityId, String sourceCityName,
                                int armyId, int x, int z, int population, int food,
                                int escortStrength, int distance) {
    public static ColonyOrderResult refused(String reason) {
        return new ColonyOrderResult(false, reason, 0, "", 0, 0, 0, 0, 0, 0, 0);
    }
}
