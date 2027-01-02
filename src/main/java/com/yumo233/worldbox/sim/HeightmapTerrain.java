package com.yumo233.worldbox.sim;

import java.util.HashMap;
import java.util.Map;

/**
 * 基于沙盘高度图的地形（ADR 0027：纯 Java，只吃 {@link SimHeightmap} 这份只读投影）。
 *
 * <p>棋盘 {@code [0, size)} 内照旧：水面不能建城、坡度 &lt; {@code SimRules.MAX_SLOPE_STEP} 才能建，
 * 基础肥力按高出海平面的格数分档，日结另外查询附近的水、林与裸岩。</p>
 *
 * <p>棋盘外（世界域内那一圈是<b>海洋</b>）按<b>水体</b>处理：不能建城、肥力 0.0（不再是 1.0 兜底）、
 * 过不了 {@link SimRules#isPassTile} 的判定 → 路径不可通行；世界域之外同样取不到高度，也按 0.0。
 * 边界事实来源是 {@code SandboxParams} 的世界域（{@code [center - size, center + size)}），
 * 这里只看高度图自带的 {@code size}：棋盘之外一律是水，所以不需要知道世界域上限。</p>
 */
final class HeightmapTerrain implements SimTerrain {

    private final SimHeightmap map;
    // 每局只读图按需缓存落城坐标，易主时直接沿用同一地点的采样结果。
    private final Map<Integer, SiteResources> resourcesByCell = new HashMap<>();

    HeightmapTerrain(SimHeightmap map) {
        this.map = map;
    }

    @Override
    public boolean isSettleable(int x, int z) {
        int size = map.size();
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return false;
        }
        int height = map.topSolidAt(x, z);
        if (height < map.seaLevel()) {
            return false; // 水列
        }
        // 坡度：四邻高度差必须都 < 3 格
        int maxStep = SimRules.MAX_SLOPE_STEP;
        if (x + 1 < size && Math.abs(map.topSolidAt(x + 1, z) - height) >= maxStep) {
            return false;
        }
        if (x - 1 >= 0 && Math.abs(map.topSolidAt(x - 1, z) - height) >= maxStep) {
            return false;
        }
        if (z + 1 < size && Math.abs(map.topSolidAt(x, z + 1) - height) >= maxStep) {
            return false;
        }
        return z - 1 < 0 || Math.abs(map.topSolidAt(x, z - 1) - height) < maxStep;
    }

    @Override
    public double foodYield(int x, int z) {
        // 肥力只由「这一格高出海平面几格」决定（地形量，不新造噪声），按 SimRules 的分档算。
        // 棋盘外（海洋）按水体处理：肥力 0.0，不再沿用 1.0 兜底。
        int size = map.size();
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return 0.0d;
        }
        return SimRules.terrainFoodYield(map.topSolidAt(x, z) - map.seaLevel());
    }

    @Override
    public double pastureYield(int x, int z) {
        if (x < 0 || z < 0 || x >= map.size() || z >= map.size()) return 0.0d;
        return map.hasGrassSurface(x, z) ? SimTerrain.super.pastureYield(x, z) : 0.0d;
    }

    @Override
    public SiteResources siteResources(int x, int z) {
        int size = map.size();
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return SiteResources.NONE;
        }
        return resourcesByCell.computeIfAbsent(z * size + x, cell -> SiteResources.sample(map, x, z));
    }
}
