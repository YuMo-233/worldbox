package com.yumo233.worldbox.entity;

/** Minecraft 之外也能验证的施工节流规则。 */
final class ConstructionCrewRules {
    private static final double ARRIVAL_SQ = 2.25d;
    private static final int FEEDBACK_TTL = 40;

    private ConstructionCrewRules() {}

    static boolean isRemoteFastPath(boolean hasNearPlayer, boolean targetNearPlayer) {
        return !hasNearPlayer || !targetNearPlayer;
    }

    static boolean arrived(double dx, double dz) {
        return dx * dx + dz * dz <= ARRIVAL_SQ;
    }

    static boolean feedbackDue(Long previousTick, long now) {
        return previousTick == null || now - previousTick > FEEDBACK_TTL;
    }
}
