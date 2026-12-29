package com.yumo233.worldbox.sim;

/** 皇帝出兵令的结果。路程为现有行军规则的移动格数。 */
public record AttackOrderResult(boolean success, String reason,
                                 int sourceCityId, String sourceCityName,
                                 int targetCityId, String targetCityName,
                                 int armyId, int strength, int distance, boolean declaredWar, long warStartDay) {
    /** 已安排，正式开战时将重新核对城池归属、外交关系和可用兵力。 */
    public boolean queued() {
        return success && armyId == 0;
    }

    public static AttackOrderResult refused(String reason) {
        return new AttackOrderResult(false, reason, 0, "", 0, "", 0, 0, 0, false, -1L);
    }
}
