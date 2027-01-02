package com.yumo233.worldbox.build;

/** 两端接已有地面，相邻路面最多差一格。 */
final class FarmLaneProfile {
    private FarmLaneProfile() {}

    /** 远景居民每两模拟刻走一步，另留四十刻收割和交接。 */
    static int roundTripTicks(int depotDistance, int fieldWidth, int fieldDepth) {
        int halfBorder = fieldWidth + fieldDepth - 2;
        return 2 * (depotDistance + halfBorder) * 2 + 40;
    }

    static int[] between(int[] naturalFloors, int first, int last) {
        int lastIndex = naturalFloors.length - 1;
        if (lastIndex < 1 || Math.abs(first - last) > lastIndex) return new int[0];
        int[] floors = new int[naturalFloors.length];
        floors[0] = first;
        for (int i = 1; i <= lastIndex; i++) {
            int remaining = lastIndex - i;
            int low = Math.max(floors[i - 1] - 1, last - remaining);
            int high = Math.min(floors[i - 1] + 1, last + remaining);
            floors[i] = Math.clamp(naturalFloors[i], low, high);
        }
        return floors;
    }
}