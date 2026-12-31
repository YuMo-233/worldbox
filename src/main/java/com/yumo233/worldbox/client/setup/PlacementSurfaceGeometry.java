package com.yumo233.worldbox.client.setup;

import java.util.Arrays;

import com.yumo233.worldbox.net.SetupGridPayload;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SetupSites;
import com.yumo233.worldbox.sandbox.SetupSites.Reason;
import com.yumo233.worldbox.sim.SimRules;

/** 在等高的方块顶面上合并同色矩形，采样格只决定落点是否合法。 */
final class PlacementSurfaceGeometry {
    private static final Reason[] REASONS = Reason.values();
    static final int LEGAL = 0x7010E950;
    static final int PREVIEW = 0x7010FD58;
    static final int ANCHOR = 0xB070FF99;
    static final int INVALID = 0xBCFF504A;

    private PlacementSurfaceGeometry() {}

    record Sites(SetupGridPayload grid, SandboxHeightmap map, int[] cities) {
        Reason reasonAt(int x, int z) {
            int size = grid.size();
            int step = grid.step();
            if (step <= 0 || x < 0 || z < 0 || x >= size || z >= size) return Reason.OUT_OF_BOUNDS;
            int index = (z / step) * grid.width() + x / step;
            if (index < 0 || index >= grid.cells().length) return Reason.OUT_OF_BOUNDS;
            int code = Byte.toUnsignedInt(grid.cells()[index]);
            if (code != Reason.OK.ordinal()) return code < REASONS.length ? REASONS[code] : Reason.OUT_OF_BOUNDS;
            if (map != null && map.size() == size) {
                int ground = map.topSolidAt(x, z);
                if (ground < map.seaLevel()) return Reason.WATER;
                // 模拟核心在建城时要求相邻高度差严格小于 MAX_SLOPE_STEP。
                if ((x > 0 && tooSteep(x - 1, z, ground))
                        || (z > 0 && tooSteep(x, z - 1, ground))
                        || (x + 1 < size && tooSteep(x + 1, z, ground))
                        || (z + 1 < size && tooSteep(x, z + 1, ground))) return Reason.TOO_STEEP;
            }
            // 建城另外禁止和已存在的城市占用同一个方块，即使最小间距为零。
            return SetupSites.tooNear(x, z, cities, Math.max(1, grid.settleMinDistance()))
                    ? Reason.TOO_NEAR : Reason.OK;
        }

        private boolean tooSteep(int x, int z, int ground) {
            return Math.abs(map.topSolidAt(x, z) - ground) >= SimRules.MAX_SLOPE_STEP;
        }
    }

    record Preview(int x, int z, int radius) {}

    @FunctionalInterface
    interface Height {
        float top(int x, int z);
    }

    @FunctionalInterface
    interface Quad {
        void add(int x0, int z0, int x1, int z1, float y, int argb);
    }

    static int emit(Sites sites, Height height, int x0, int z0, int x1, int z1, Preview preview, Quad out) {
        int width = x1 - x0;
        int depth = z1 - z0;
        int[] colors = new int[width * depth];
        float[] heights = new float[colors.length];
        boolean legalPreview = preview != null && sites.reasonAt(preview.x(), preview.z()) == Reason.OK;
        for (int z = z0; z < z1; z++) {
            for (int x = x0; x < x1; x++) {
                boolean anchor = preview != null && x == preview.x() && z == preview.z();
                boolean legal = sites.reasonAt(x, z) == Reason.OK;
                int at = (z - z0) * width + x - x0;
                if (preview == null) {
                    if (!legal) continue;
                    colors[at] = LEGAL;
                } else if (anchor) {
                    colors[at] = legalPreview ? ANCHOR : INVALID;
                } else {
                    if (!legalPreview || !legal) continue;
                    colors[at] = PREVIEW;
                }
                heights[at] = height.top(x, z);
            }
        }

        int quads = 0;
        for (int z = 0; z < depth; z++) {
            for (int x = 0; x < width; x++) {
                int at = z * width + x;
                int color = colors[at];
                if (color == 0) continue;
                float y = heights[at];
                int endX = x + 1;
                while (endX < width && colors[z * width + endX] == color && heights[z * width + endX] == y) endX++;
                int endZ = z + 1;
                while (endZ < depth && rowMatches(colors, heights, endZ * width, x, endX, color, y)) endZ++;
                for (int row = z; row < endZ; row++) {
                    Arrays.fill(colors, row * width + x, row * width + endX, 0);
                }
                out.add(x0 + x, z0 + z, x0 + endX, z0 + endZ, y, color);
                quads++;
            }
        }
        return quads;
    }

    private static boolean rowMatches(int[] colors, float[] heights, int offset, int x, int endX, int color, float y) {
        for (int column = x; column < endX; column++) {
            int at = offset + column;
            if (colors[at] != color || heights[at] != y) return false;
        }
        return true;
    }
}
