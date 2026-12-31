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
    static final int PREVIEW = 0x7010FD58;
    static final int ANCHOR = 0xB070FF99;
    static final int INVALID = 0xBCFF504A;
    static final int INVALID_FILL = (INVALID & 0x00FFFFFF) | (PREVIEW & 0xFF000000);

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

    static int radius(java.util.List<String> rules) {
        int population = com.yumo233.worldbox.game.GameRules.START_POPULATION_DEFAULT;
        for (String rule : rules) {
            if (!rule.startsWith("startPopulation|")) continue;
            try {
                population = Integer.parseInt(rule, rule.indexOf('|') + 1, rule.length(), 10);
            } catch (NumberFormatException ignored) {
                // 旧的规则文本可能没有可解析的人口，沿用默认首都。
            }
            break;
        }
        return com.yumo233.worldbox.build.CityPlots.buildRadius(SimRules.tierForPopulation(population));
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
        if (preview == null) return 0;
        x0 = Math.max(x0, preview.x() - preview.radius());
        z0 = Math.max(z0, preview.z() - preview.radius());
        x1 = Math.min(x1, preview.x() + preview.radius() + 1);
        z1 = Math.min(z1, preview.z() + preview.radius() + 1);
        if (x1 <= x0 || z1 <= z0) return 0;
        int width = x1 - x0;
        int depth = z1 - z0;
        int[] colors = new int[width * depth];
        float[] heights = new float[colors.length];
        boolean legal = sites.reasonAt(preview.x(), preview.z()) == Reason.OK;
        int fill = legal ? PREVIEW : INVALID_FILL;
        int center = legal ? ANCHOR : INVALID;
        for (int z = z0; z < z1; z++) {
            for (int x = x0; x < x1; x++) {
                int at = (z - z0) * width + x - x0;
                colors[at] = x == preview.x() && z == preview.z() ? center : fill;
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
