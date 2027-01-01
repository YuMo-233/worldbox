package com.yumo233.worldbox.sandbox;

import java.util.BitSet;
import java.util.function.BiPredicate;

import com.yumo233.worldbox.sim.SimRules;

/** 首都中心安全区和空棋盘上的开拓连通性。只读高度图。 */
final class TrialCapitalSites {
    private static final int[] STEP_X = {1, -1, 0, 0};
    private static final int[] STEP_Z = {0, 0, 1, -1};

    private TrialCapitalSites() {}

    static SetupSites.Reason centerReason(SandboxHeightmap map, int margin, int plazaHalf, int x, int z) {
        int size = map.size();
        if (x < margin || z < margin || x >= size - margin || z >= size - margin) {
            return SetupSites.Reason.OUT_OF_BOUNDS;
        }
        int centerHeight = map.topSolidAt(x, z);
        for (int nx = x - plazaHalf; nx <= x + plazaHalf; nx++) {
            for (int nz = z - plazaHalf; nz <= z + plazaHalf; nz++) {
                int height = map.topSolidAt(nx, nz);
                if (height < map.seaLevel()) return SetupSites.Reason.WATER;
                if (Math.abs(height - centerHeight) >= SimRules.MAX_SLOPE_STEP) {
                    return SetupSites.Reason.TOO_STEEP;
                }
            }
        }
        return SetupSites.Reason.OK;
    }

    /** 和试玩开拓队一样沿四邻走，陆路步数受补给半径约束。 */
    static boolean canReachFrontier(int size, int x, int z, int spacing, int range,
                                    BiPredicate<Integer, Integer> passable) {
        if (range < spacing || range < 1) return false;
        int minX = Math.max(1, x - range);
        int minZ = Math.max(1, z - range);
        int width = Math.min(size - 2, x + range) - minX + 1;
        int depth = Math.min(size - 2, z + range) - minZ + 1;
        BitSet visited = new BitSet(width * depth);
        int[] queue = new int[width * depth];
        int start = (z - minZ) * width + x - minX;
        queue[0] = start;
        visited.set(start);
        int tail = 1;
        int head = 0;
        long minSquared = (long) spacing * spacing;
        for (int steps = 0; steps < range && head < tail; steps++) {
            int end = tail;
            while (head < end) {
                int cell = queue[head++];
                for (int dir = 0; dir < STEP_X.length; dir++) {
                    int nx = cell % width + STEP_X[dir];
                    int nz = cell / width + STEP_Z[dir];
                    if (nx < 0 || nz < 0 || nx >= width || nz >= depth) continue;
                    int next = nz * width + nx;
                    if (visited.get(next)) continue;
                    visited.set(next);
                    int worldX = nx + minX;
                    int worldZ = nz + minZ;
                    if (!passable.test(worldX, worldZ)) continue;
                    long dx = (long) worldX - x;
                    long dz = (long) worldZ - z;
                    if (dx * dx + dz * dz >= minSquared) return true;
                    queue[tail++] = next;
                }
            }
        }
        return false;
    }
}
