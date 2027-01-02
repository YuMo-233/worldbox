package com.yumo233.worldbox.sim;

import java.util.function.IntBinaryOperator;

/**
 * 从城市坐标周围的原始地形推导地利。百分比取整数，近水距离按水平格数向上取整，-1 表示无可用近水。
 * 林地与岩矿百分比按棋盘内的取样面积计算，值介于 0 到 100。
 */
public record SiteResources(int waterDistance, int woodlandPercent, int mineralPercent) {
    public static final SiteResources NONE = new SiteResources(-1, 0, 0);

    private static final int RADIUS = 6;
    // 位于采样边缘的林地还要向外多看一格，才能判断是否连片。
    static final int CHANGE_RADIUS = RADIUS + 1;
    private static final int WATER_MAX_RISE = 8;
    private static final int WOODLAND_MAX_RELIEF = 6;
    private static final int MINERAL_MAX_RELIEF = 10;
    private static final int WOODLAND_THRESHOLD = 35;
    private static final int MINERAL_THRESHOLD = 25;
    // 原始高度图约定的地表色号，对应 TerrainPalette.FOREST 和 ROCK。
    private static final int FOREST_COLOR = 3;
    private static final int ROCK_COLOR = 4;

    public static SiteResources sample(SimHeightmap map, int x, int z) {
        return sample(map.size(), map.seaLevel(), x, z, map::topSolidAt, map::colorAt);
    }

    /** 用棋盘局部坐标、最高固体的 y 和原始地表色号。只向访问器传棋盘内的坐标。 */
    public static SiteResources sample(int size, int seaLevel, int x, int z,
                                       IntBinaryOperator topSolidAt, IntBinaryOperator colorAt) {
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return NONE;
        }
        int siteTop = topSolidAt.applyAsInt(x, z);
        if (siteTop < seaLevel) {
            return NONE;
        }

        int nearestWaterSquared = RADIUS * RADIUS + 1;
        int woodland = 0;
        int minerals = 0;
        int sampled = 0;
        int minX = Math.max(0, x - RADIUS);
        int maxX = x + Math.min(RADIUS, size - 1 - x);
        int minZ = Math.max(0, z - RADIUS);
        int maxZ = z + Math.min(RADIUS, size - 1 - z);
        for (int nz = minZ; nz <= maxZ; nz++) {
            for (int nx = minX; nx <= maxX; nx++) {
                int dx = nx - x;
                int dz = nz - z;
                int distanceSquared = dx * dx + dz * dz;
                if (distanceSquared > RADIUS * RADIUS) {
                    continue;
                }
                sampled++;
                int top = topSolidAt.applyAsInt(nx, nz);
                if (top < seaLevel) {
                    if ((long) siteTop - seaLevel <= WATER_MAX_RISE) {
                        nearestWaterSquared = Math.min(nearestWaterSquared, distanceSquared);
                    }
                    continue;
                }
                int color = colorAt.applyAsInt(nx, nz);
                long relief = Math.abs((long) top - siteTop);
                if (color == FOREST_COLOR && relief <= WOODLAND_MAX_RELIEF
                        && hasForestNeighbor(size, seaLevel, nx, nz, top, topSolidAt, colorAt)) {
                    woodland++;
                } else if (color == ROCK_COLOR && relief <= MINERAL_MAX_RELIEF) {
                    minerals++;
                }
            }
        }
        int waterDistance = nearestWaterSquared <= RADIUS * RADIUS
                ? (int) Math.ceil(Math.sqrt(nearestWaterSquared)) : -1;
        return new SiteResources(waterDistance, 100 * woodland / sampled, 100 * minerals / sampled);
    }

    private static boolean hasForestNeighbor(int size, int seaLevel, int x, int z, int top,
                                             IntBinaryOperator topSolidAt, IntBinaryOperator colorAt) {
        return x > 0 && connectsForest(seaLevel, x - 1, z, top, topSolidAt, colorAt)
                || x + 1 < size && connectsForest(seaLevel, x + 1, z, top, topSolidAt, colorAt)
                || z > 0 && connectsForest(seaLevel, x, z - 1, top, topSolidAt, colorAt)
                || z + 1 < size && connectsForest(seaLevel, x, z + 1, top, topSolidAt, colorAt);
    }

    private static boolean connectsForest(int seaLevel, int x, int z, int top,
                                          IntBinaryOperator topSolidAt, IntBinaryOperator colorAt) {
        if (colorAt.applyAsInt(x, z) != FOREST_COLOR) {
            return false;
        }
        int neighborTop = topSolidAt.applyAsInt(x, z);
        return neighborTop >= seaLevel && Math.abs((long) neighborTop - top) < SimRules.MAX_SLOPE_STEP;
    }

    /** 可灌溉的水 3 格内粮产 +20%，4 到 6 格 +10%。 */
    public double foodMultiplier() {
        if (waterDistance >= 1 && waterDistance <= 3) {
            return 1.20d;
        }
        return waterDistance >= 4 && waterDistance <= RADIUS ? 1.10d : 1.0d;
    }

    /** 本地有足够成片林地供居民采集木材。 */
    public boolean hasAbundantWoodland() {
        return woodlandPercent >= WOODLAND_THRESHOLD;
    }

    /** 旧版城墙地利接口，统一返回 0。 */
    @Deprecated
    public int wallBonus() {
        return 0;
    }

    /** 岩矿丰富缩短科技产出间隔 20%，整数天向上取整。 */
    public int techIntervalDays(int baseDays) {
        return mineralPercent >= MINERAL_THRESHOLD ? baseDays - baseDays / 5 : baseDays;
    }
}
