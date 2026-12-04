package com.yumo233.worldbox.far;

import java.util.function.IntPredicate;

import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 远景网格的一块区域：{@code 256×256} 格（默认 1024 盘就是 4×4 = 16 块），自己一套顶点缓冲。
 *
 * <p>区域分块的意义是<b>剔除粒度</b>：真方块（已加载的区块）盖住的地方，远景网格不再画，
 * 免得两层打架。每帧只更新「哪几个区块可见」，可见性一变就重算索引，
 * <b>顶点缓冲永远不动</b> —— 这就是 G16 要求「网格只建一次」的实现。</p>
 *
 * <p>一个区域里有两种四边形：</p>
 * <ul>
 *   <li>地形四边形：每格一个，顶点高度取节点高度（相邻列平均过，是斜的，不是台阶）；
 *       水下的格子也画，用来堵住水面与岸边之间的缝</li>
 *   <li>水面四边形：只在水下的格子上加一张 y = 海平面 - 0.125 的平面，
 *       比真水方块的顶面矮一点，避免 z-fighting</li>
 * </ul>
 *
 * <p>纯 Java，不引用任何 {@code net.minecraft} 类型。</p>
 */
public final class FarRegionMesh extends FarGeometry {
    /** 一个区域的格子边长（方块）。1024 盘 → 4×4 块；2048 盘 → 8×8 块。 */
    public static final int REGION_BLOCKS = 256;
    /** 水面色（不透明蓝），比地形调色板里的海床亮，从高空看才分得清湖和海。 */
    public static final int WATER_COLOR = TerrainPalette.pack(58, 110, 165);

    /** 这块区域在区域网格里的列、行。 */
    public final int regionX;
    public final int regionZ;
    /** 覆盖到的棋盘区块 id（{@code cx * chunksPerSide + cz}），下标与 {@link #chunkVisible()} 对应。 */
    public final int[] chunkIds;
    /** 每个四边形属于 {@link #chunkIds} 里的第几个区块。 */
    public final int[] quadChunkSlot;
    /** 包围盒（世界坐标），留给以后做视锥剔除。 */
    public final float minX;
    public final float minY;
    public final float minZ;
    public final float maxX;
    public final float maxY;
    public final float maxZ;

    private final boolean[] chunkVisible;

    private FarRegionMesh(int regionX, int regionZ, float[] positions, int[] colors, int[] quadVerts,
                          int[] chunkIds, int[] quadChunkSlot,
                          float minX, float minY, float minZ, float maxX, float maxY, float maxZ) {
        super(positions, colors, quadVerts);
        this.regionX = regionX;
        this.regionZ = regionZ;
        this.chunkIds = chunkIds;
        this.chunkVisible = new boolean[chunkIds.length];
        this.quadChunkSlot = quadChunkSlot;
        this.minX = minX;
        this.minY = minY;
        this.minZ = minZ;
        this.maxX = maxX;
        this.maxY = maxY;
        this.maxZ = maxZ;
    }

    /**
     * 建一块区域。
     *
     * @param nodeHeights  全盘节点高度（{@code (size+1)²}，已平滑已上色已打光）
     * @param nodeColors   全盘节点颜色，下标同 {@code nodeHeights}
     * @param chunksPerSide 棋盘一边有多少区块
     */
    static FarRegionMesh build(int regionX, int regionZ, int span, int size, int seaLevel,
                               float[] nodeHeights, int[] nodeColors, int chunksPerSide) {
        int n = size + 1;
        int ox = regionX * span;
        int oz = regionZ * span;
        int spanX = Math.min(span, size - ox);
        int spanZ = Math.min(span, size - oz);
        int localN = spanX + 1;
        int localM = spanZ + 1;

        int cells = spanX * spanZ;
        int submerged = 0;
        for (int z = 0; z < spanZ; z++) {
            for (int x = 0; x < spanX; x++) {
                if (topSolid(nodeHeights, n, ox + x, oz + z) < seaLevel) {
                    submerged++;
                }
            }
        }

        int terrainVerts = localN * localM;
        int waterBase = terrainVerts;
        int vertexCount = terrainVerts + (submerged > 0 ? terrainVerts : 0);
        float[] positions = new float[vertexCount * 3];
        int[] colors = new int[vertexCount];

        for (int j = 0; j < localM; j++) {
            for (int i = 0; i < localN; i++) {
                int src = (oz + j) * n + (ox + i);
                int dst = j * localN + i;
                positions[dst * 3] = ox + i;
                positions[dst * 3 + 1] = nodeHeights[src];
                positions[dst * 3 + 2] = oz + j;
                colors[dst] = nodeColors[src];
            }
        }

        float waterY = seaLevel - 0.125f;
        if (submerged > 0) {
            for (int j = 0; j < localM; j++) {
                for (int i = 0; i < localN; i++) {
                    int dst = waterBase + j * localN + i;
                    positions[dst * 3] = ox + i;
                    positions[dst * 3 + 1] = waterY;
                    positions[dst * 3 + 2] = oz + j;
                    colors[dst] = WATER_COLOR;
                }
            }
        }

        int chunkX0 = ox >> 4;
        int chunkZ0 = oz >> 4;
        int chunkCountX = Math.max(1, (spanX + 15) >> 4);
        int chunkCountZ = Math.max(1, (spanZ + 15) >> 4);
        int[] chunkIds = new int[chunkCountX * chunkCountZ];
        for (int cz = 0; cz < chunkCountZ; cz++) {
            for (int cx = 0; cx < chunkCountX; cx++) {
                chunkIds[cz * chunkCountX + cx] = (chunkZ0 + cz) * chunksPerSide + (chunkX0 + cx);
            }
        }

        // 每格一个地形四边形，水下的再补一个水面四边形。
        int quads = cells + submerged;
        int[] quadVerts = new int[quads * 4];
        int[] quadChunkSlot = new int[quads];
        int q = 0;
        for (int z = 0; z < spanZ; z++) {
            for (int x = 0; x < spanX; x++) {
                int slot = slotIndex((x + ox) >> 4, (z + oz) >> 4, chunkX0, chunkZ0, chunkCountX);
                int v00 = z * localN + x;
                int v10 = v00 + 1;
                int v01 = v00 + localN;
                int v11 = v01 + 1;
                int base = q * 4;
                quadVerts[base] = v00;
                quadVerts[base + 1] = v10;
                quadVerts[base + 2] = v11;
                quadVerts[base + 3] = v01;
                quadChunkSlot[q] = slot;
                q++;
                if (topSolid(nodeHeights, n, ox + x, oz + z) < seaLevel) {
                    int w00 = waterBase + v00;
                    int w10 = waterBase + v10;
                    int w01 = waterBase + v01;
                    int w11 = waterBase + v11;
                    int wbase = q * 4;
                    quadVerts[wbase] = w00;
                    quadVerts[wbase + 1] = w10;
                    quadVerts[wbase + 2] = w11;
                    quadVerts[wbase + 3] = w01;
                    quadChunkSlot[q] = slot;
                    q++;
                }
            }
        }

        float minY = Float.MAX_VALUE;
        float maxY = -Float.MAX_VALUE;
        for (int i = 0; i < vertexCount; i++) {
            float y = positions[i * 3 + 1];
            minY = Math.min(minY, y);
            maxY = Math.max(maxY, y);
        }
        return new FarRegionMesh(regionX, regionZ, positions, colors, quadVerts, chunkIds, quadChunkSlot,
                ox, minY, oz, ox + spanX, maxY, oz + spanZ);
    }

    private static int slotIndex(int chunkX, int chunkZ, int chunkX0, int chunkZ0, int chunkCountX) {
        return (chunkZ - chunkZ0) * chunkCountX + (chunkX - chunkX0);
    }

    private static int topSolid(float[] nodeHeights, int n, int x, int z) {
        // 节点高度是「地表 y」，最高固体方块就是它减去 1；向下取整够用（节点是平均过的浮点）。
        return (int) Math.floor(nodeHeights[z * n + x]) - 1;
    }

    /** 本区域覆盖的区块可见性快照。 */
    public boolean[] chunkVisible() {
        return this.chunkVisible;
    }

    /**
     * 按区块可见性更新剔除标记。
     *
     * @return 有没有标记发生变化（没变就不用重传索引）
     */
    public boolean updateVisibility(IntPredicate visible) {
        boolean changed = false;
        for (int i = 0; i < this.chunkIds.length; i++) {
            boolean now = visible.test(this.chunkIds[i]);
            if (now != this.chunkVisible[i]) {
                this.chunkVisible[i] = now;
                changed = true;
            }
        }
        return changed;
    }

    /** 按当前剔除标记生成索引：不可见区块的四边形退化成零面积三角形。 */
    public int[] buildIndices() {
        boolean[] visible = this.chunkVisible;
        return buildIndices(quad -> visible[this.quadChunkSlot[quad]]);
    }

    /** 现在有多少个四边形是画出来的（日志、报告用）。 */
    public int visibleQuads() {
        int count = 0;
        for (int q = 0; q < quadCount(); q++) {
            if (this.chunkVisible[this.quadChunkSlot[q]]) {
                count++;
            }
        }
        return count;
    }
}
