package com.yumo233.worldbox.far;

import java.util.function.IntPredicate;

/**
 * 一个 256×256 分区的体素几何，附带 chunk 槽位表。
 *
 * <p>几何本体直接躺在 {@link FarGeometry} 的三个数组里（每个四边形 4 个顶点、顶点色已是最终色）。
 * 额外记录两样东西才能按区块剔除：这个区域碰到哪些区块（{@link #chunkIds}），
 * 以及每个四边形属于哪个槽位（{@link #quadChunkSlot}）。
 */
public final class FarRegionMesh extends FarGeometry {
    /** 分区边长（方块）。 */
    public static final int REGION_BLOCKS = 256;

    /** 水面颜色（与 §3.5 一致）。 */
    public static final int WATER_COLOR = VoxelTerrainMap.WATER_COLOR;

    public final int regionX;
    public final int regionZ;
    public final int[] chunkIds;
    public final int[] quadChunkSlot;
    public final float minX;
    public final float minY;
    public final float minZ;
    public final float maxX;
    public final float maxY;
    public final float maxZ;

    private final boolean[] chunkVisible;

    FarRegionMesh(int regionX, int regionZ,
                  float[] positions, int[] colors, int[] quadVerts,
                  float[] cellCenters, float[] cellHashes,
                  int[] chunkIds, int[] quadChunkSlot,
                  float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        super(positions, colors, quadVerts, cellCenters, cellHashes);
        this.regionX = regionX;
        this.regionZ = regionZ;
        this.chunkIds = chunkIds;
        this.quadChunkSlot = quadChunkSlot;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
        this.chunkVisible = new boolean[chunkIds.length];
        java.util.Arrays.fill(this.chunkVisible, true);
    }

    /** 每个槽位当前是否可见（默认全可见）。 */
    public boolean[] chunkVisible() {
        return chunkVisible;
    }

    /**
     * 按区块可见性刷新槽位。
     *
     * @return 有变化返回 true，调用方需要重传索引
     */
    public boolean updateVisibility(IntPredicate visible) {
        boolean changed = false;
        for (int i = 0; i < chunkIds.length; i++) {
            boolean now = visible.test(chunkIds[i]);
            if (now != chunkVisible[i]) {
                chunkVisible[i] = now;
                changed = true;
            }
        }
        return changed;
    }

    /** 索引缓冲：不可见的四边形退化成零面积三角形（索引留 0）。 */
    public int[] buildIndices() {
        return buildIndices(quad -> chunkVisible[quadChunkSlot[quad]]);
    }

    /** 当前可见的四边形数。 */
    public int visibleQuads() {
        int count = 0;
        for (int i = 0; i < quadChunkSlot.length; i++) {
            if (chunkVisible[quadChunkSlot[i]]) {
                count++;
            }
        }
        return count;
    }
}
