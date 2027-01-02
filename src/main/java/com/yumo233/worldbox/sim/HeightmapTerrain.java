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
    private final Map<Long, TerrainColumnPatch> changedColumns;
    private final Runnable markPatchesDirty;
    // 按需缓存落城坐标，周边地表变化时局部作废。
    private final Map<Integer, SiteResources> resourcesByCell = new HashMap<>();

    HeightmapTerrain(SimHeightmap map) {
        this(map, new HashMap<>(), () -> {});
    }

    HeightmapTerrain(SimHeightmap map, Map<Long, TerrainColumnPatch> changedColumns, Runnable markPatchesDirty) {
        this.map = map;
        this.changedColumns = changedColumns;
        this.markPatchesDirty = markPatchesDirty;
    }

    @Override
    public boolean isSettleable(int x, int z) {
        int size = map.size();
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return false;
        }
        int height = topSolidAt(x, z);
        if (height < map.seaLevel()) {
            return false; // 水列
        }
        // 坡度：四邻高度差必须都 < 3 格
        int maxStep = SimRules.MAX_SLOPE_STEP;
        if (x + 1 < size && Math.abs(topSolidAt(x + 1, z) - height) >= maxStep) {
            return false;
        }
        if (x - 1 >= 0 && Math.abs(topSolidAt(x - 1, z) - height) >= maxStep) {
            return false;
        }
        if (z + 1 < size && Math.abs(topSolidAt(x, z + 1) - height) >= maxStep) {
            return false;
        }
        return z - 1 < 0 || Math.abs(topSolidAt(x, z - 1) - height) < maxStep;
    }

    @Override
    public boolean isNavigableWater(int x, int z) {
        return contains(x, z) && topSolidAt(x, z) < map.seaLevel();
    }

    @Override
    public double foodYield(int x, int z) {
        // 基础肥力按地表高出海平面的格数分档，实际灾损地表额外减产。
        // 棋盘外（海洋）按水体处理：肥力 0.0，不再沿用 1.0 兜底。
        int size = map.size();
        if (x < 0 || z < 0 || x >= size || z >= size) {
            return 0.0d;
        }
        TerrainColumnPatch patch = patchAt(x, z);
        int height = patch == null ? map.topSolidAt(x, z) : patch.topSolid();
        if (patch != null && height < map.seaLevel()) return 0.0d;
        double yield = SimRules.terrainFoodYield(height - map.seaLevel());
        return patch != null && patch.damaged() ? yield * 0.5d : yield;
    }

    @Override
    public double pastureYield(int x, int z) {
        if (!contains(x, z)) return 0.0d;
        TerrainColumnPatch patch = patchAt(x, z);
        boolean grass = patch == null ? map.hasGrassSurface(x, z) : patch.grass();
        return grass ? SimTerrain.super.pastureYield(x, z) : 0.0d;
    }

    @Override
    public SiteResources siteResources(int x, int z) {
        if (!contains(x, z)) {
            return SiteResources.NONE;
        }
        return resourcesByCell.computeIfAbsent(cell(x, z), ignored ->
                SiteResources.sample(map.size(), map.seaLevel(), x, z, this::topSolidAt, this::colorAt));
    }

    @Override
    public boolean refreshColumn(int x, int z, int topSolid) {
        if (!contains(x, z)) return false;
        boolean heightChanged = topSolidAt(x, z) != topSolid;
        updateColumn(x, z, topSolid);
        return heightChanged;
    }

    @Override
    public boolean refreshSurface(int x, int z) {
        return contains(x, z) && updateColumn(x, z, topSolidAt(x, z));
    }

    @Override
    public boolean isSurfaceAt(int x, int z, int y) {
        return contains(x, z) && topSolidAt(x, z) == y;
    }

    @Override
    public double surfaceFeet(int x, int z) {
        return isSettleable(x, z) ? topSolidAt(x, z) + 1.0 : Double.NaN;
    }

    private boolean updateColumn(int x, int z, int topSolid) {
        TerrainColumnPatch next = map.sampleColumn(x, z, topSolid);
        long key = TerrainColumnPatch.key(x, z);
        TerrainColumnPatch previous = changedColumns.get(key);
        if (next.equals(previous)) return false;

        boolean resourcesChanged = next.topSolid() != topSolidAt(x, z) || next.color() != colorAt(x, z);
        boolean matchesBase = next.topSolid() == map.topSolidAt(x, z) && next.color() == map.colorAt(x, z)
                && !next.damaged() && next.grass() == map.hasGrassSurface(x, z);
        if (matchesBase && previous == null) return false;
        if (matchesBase) {
            changedColumns.remove(key);
        } else {
            changedColumns.put(key, next);
        }
        markPatchesDirty.run();
        if (resourcesChanged) invalidateResourcesNear(x, z);
        return true;
    }

    private TerrainColumnPatch patchAt(int x, int z) {
        return changedColumns.get(TerrainColumnPatch.key(x, z));
    }

    private int topSolidAt(int x, int z) {
        TerrainColumnPatch patch = patchAt(x, z);
        return patch == null ? map.topSolidAt(x, z) : patch.topSolid();
    }

    private int colorAt(int x, int z) {
        TerrainColumnPatch patch = patchAt(x, z);
        return patch == null ? map.colorAt(x, z) : patch.color();
    }

    private boolean contains(int x, int z) {
        return x >= 0 && z >= 0 && x < map.size() && z < map.size();
    }

    private int cell(int x, int z) {
        return z * map.size() + x;
    }

    private void invalidateResourcesNear(int x, int z) {
        int radius = SiteResources.CHANGE_RADIUS;
        int size = map.size();
        if (resourcesByCell.size() <= radius * radius) {
            resourcesByCell.keySet().removeIf(cell -> {
                int dx = cell % size - x;
                int dz = cell / size - z;
                return (long) dx * dx + (long) dz * dz <= radius * radius;
            });
            return;
        }
        for (int nz = Math.max(0, z - radius); nz <= Math.min(size - 1, z + radius); nz++) {
            for (int nx = Math.max(0, x - radius); nx <= Math.min(size - 1, x + radius); nx++) {
                int dx = nx - x;
                int dz = nz - z;
                if (dx * dx + dz * dz <= radius * radius) resourcesByCell.remove(cell(nx, nz));
            }
        }
    }
}
