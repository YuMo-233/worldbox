package com.yumo233.worldbox.entity;

/** 近景挥击和远景接战共用的贴身距离。 */
final class HuntReach {
    private static final double ARM_REACH = 0.65;
    private static final double MAX_VERTICAL_GAP = 0.35;

    private HuntReach() {}

    static boolean inContact(double dx, double dz, double heightGap, double bodyRadius) {
        if (heightGap > MAX_VERTICAL_GAP) return false;
        double reach = bodyRadius + ARM_REACH;
        return dx * dx + dz * dz <= reach * reach;
    }
}
