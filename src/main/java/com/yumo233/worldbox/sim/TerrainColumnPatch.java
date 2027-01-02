package com.yumo233.worldbox.sim;

/** 单列地形改动后的顶高和地表采样。 */
public record TerrainColumnPatch(int topSolid, int color, boolean grass, boolean damaged) {
    static long key(int x, int z) {
        return Integer.toUnsignedLong(x) | ((long) z << 32);
    }
}
