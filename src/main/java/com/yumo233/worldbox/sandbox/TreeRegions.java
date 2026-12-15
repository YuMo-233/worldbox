package com.yumo233.worldbox.sandbox;

import java.util.List;

/**
 * 门禁取样区选择器（Item 332）。
 *
 * <p>只在服务端的树高度图上按色号扫，不写死坐标：森林取 FOREST 最多的窗，空地取 FOREST 最少的窗，
 * 城边取第一座城东侧、避开城圈的窗。同种子同一张高度图 → 同一组窗，场景与门禁都不用猜坐标。</p>
 */
public final class TreeRegions {
    /** 取样窗边长（格）：160×160 = 100 个区块，够数出真实树的平均密度。 */
    public static final int WINDOW = 160;
    private static final int MARGIN = 8;
    private static final int STEP = 32;

    public record Region(String kind, int x0, int z0, int x1, int z1) {
        public int width() {
            return this.x1 - this.x0 + 1;
        }
    }

    private TreeRegions() {}

    /**
     * @param kind   {@code forest} / {@code open} / {@code city}
     * @param map    当前沙盘高度图（色号来自地形调色板）
     * @param cities 城心 + 需要避开的半径（城圈），每项 {x, z, radius}
     */
    public static Region pick(String kind, SandboxHeightmap map, List<int[]> cities) {
        int size = map.size();
        int win = Math.min(WINDOW, size - 2 * MARGIN);
        if (win <= 0) {
            return new Region(kind, 0, 0, size - 1, size - 1);
        }
        if ("city".equals(kind) && !cities.isEmpty()) {
            // 城东侧放不下就换西 / 南 / 北侧；每个候选先钳进棋盘再用 nearCity 复核，
            // 不许靠钳制把窗压进城圈里凑数（那样「城边」读数就含城了）。
            int[] city = cities.get(0);
            int reach = city[2];
            int[] xs = {city[0] + reach + 12, city[0] - reach - 12 - win + 1,
                    city[0] - win / 2, city[0] - win / 2};
            int[] zs = {city[1] - win / 2, city[1] - win / 2,
                    city[1] + reach + 12, city[1] - reach - 12 - win + 1};
            for (int i = 0; i < xs.length; i++) {
                int x0 = clamp(xs[i], MARGIN, size - MARGIN - win);
                int z0 = clamp(zs[i], MARGIN, size - MARGIN - win);
                if (!nearCity(cities, x0, z0, x0 + win - 1, z0 + win - 1)) {
                    return new Region(kind, x0, z0, x0 + win - 1, z0 + win - 1);
                }
            }
            // 四个方向都压进城圈（棋盘太小塞不下）：落到下面避开城圈的通用扫描
        }

        Region best = null;
        long bestScore = Long.MIN_VALUE;
        for (int z0 = MARGIN; z0 + win <= size - MARGIN; z0 += STEP) {
            for (int x0 = MARGIN; x0 + win <= size - MARGIN; x0 += STEP) {
                int x1 = x0 + win - 1;
                int z1 = z0 + win - 1;
                if (nearCity(cities, x0, z0, x1, z1)) {
                    continue;
                }
                int forest = 0;
                int grass = 0;
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        int color = map.colorAt(x, z);
                        if (color == TerrainPalette.FOREST) {
                            forest++;
                        } else if (color == TerrainPalette.GRASS) {
                            grass++;
                        }
                    }
                }
                long score = "forest".equals(kind)
                        ? (long) forest * 1_000_000L + grass
                        : -((long) forest * 1_000_000L) + grass;
                if (score > bestScore) {
                    bestScore = score;
                    best = new Region(kind, x0, z0, x1, z1);
                }
            }
        }
        if (best == null) {
            int x0 = MARGIN;
            int z0 = MARGIN;
            best = new Region(kind, x0, z0, x0 + win - 1, z0 + win - 1);
        }
        return best;
    }

    private static boolean nearCity(List<int[]> cities, int x0, int z0, int x1, int z1) {
        for (int[] city : cities) {
            int nx = clamp(city[0], x0, x1);
            int nz = clamp(city[1], z0, z1);
            long dx = (long) nx - city[0];
            long dz = (long) nz - city[1];
            long reach = city[2] + 8L;
            if (dx * dx + dz * dz < reach * reach) {
                return true;
            }
        }
        return false;
    }

    private static int clamp(int value, int min, int max) {
        return Math.max(min, Math.min(max, value));
    }
}
