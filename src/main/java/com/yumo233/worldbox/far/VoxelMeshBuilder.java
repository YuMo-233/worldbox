package com.yumo233.worldbox.far;

import java.util.HashMap;
import java.util.Map;

/**
 * 攒体素四边形：按 256×256 的区域分桶，另有一个全局桶放侧壁/底锥/虚空这类不属于任何格的东西。
 *
 * <p>每个四边形写 4 个顶点（顺序 v00,v10,v11,v01），顶点色已经是最终色（基色 × f），
 * 另外还写两个顶点属性：格子中心（vec2）和这一格固定的伪随机值（float）。
 * 后者是远景与真方块交界处「毛边」的判定输入（§3.10），CPU 只写一次，啃不啃由顶点着色器按距离算。
 * 区域登记 chunk 槽位是为留着的：远景层已经不按区块剔了，索引缓冲因此恒等于全可见（G16）。
 */
final class VoxelMeshBuilder {
    private final int chunksPerSide;
    private final int regionsPerSide;
    private final int span;
    private final Region[] regions;
    private final Acc solid = new Acc();

    VoxelMeshBuilder(int size) {
        this.chunksPerSide = (size + 15) / 16;
        this.regionsPerSide = Math.max(1, (size + FarRegionMesh.REGION_BLOCKS - 1) / FarRegionMesh.REGION_BLOCKS);
        this.span = (size + regionsPerSide - 1) / regionsPerSide;
        this.regions = new Region[regionsPerSide * regionsPerSide];
        for (int rz = 0; rz < regionsPerSide; rz++) {
            for (int rx = 0; rx < regionsPerSide; rx++) {
                regions[rz * regionsPerSide + rx] = new Region(rx, rz);
            }
        }
    }

    int regionsPerSide() {
        return regionsPerSide;
    }

    /**
     * 一个地形/水面的四边形。
     *
     * <p>{@code (blockX,blockZ)} 定位区域与区块；{@code (centerX,centerZ)} 与 {@code hash}
     * 是接缝毛边要用的两个顶点属性（§3.10），由顶点着色器拿去算距离与啃除。
     */
    void quad(int blockX, int blockZ, float[] p, int c0, int c1, int c2, int c3,
              float centerX, float centerZ, float hash) {
        int rx = Math.min(regionsPerSide - 1, Math.max(0, blockX / span));
        int rz = Math.min(regionsPerSide - 1, Math.max(0, blockZ / span));
        Region region = regions[rz * regionsPerSide + rx];
        int chunkX = Math.max(0, Math.min(chunksPerSide - 1, blockX >> 4));
        int chunkZ = Math.max(0, Math.min(chunksPerSide - 1, blockZ >> 4));
        int chunkId = chunkZ * chunksPerSide + chunkX;
        Long key = (long) chunkId;
        Integer slot = region.acc.chunkSlots.get(key);
        if (slot == null) {
            slot = region.acc.chunkIds.size();
            region.acc.chunkSlots.put(key, slot);
            region.acc.chunkIds.add(chunkId);
        }
        push(region.acc, slot, p, c0, c1, c2, c3, centerX, centerZ, hash);
    }

    /** 不属于任何格的几何（侧壁、底锥、海面），不参与接缝啃除。 */
    void solidQuad(float[] p, int c0, int c1, int c2, int c3) {
        push(solid, -1, p, c0, c1, c2, c3, 0.0f, 0.0f, SeamMask.NEVER_CULL);
    }

    FarRegionMesh[] regions() {
        FarRegionMesh[] out = new FarRegionMesh[regions.length];
        for (int i = 0; i < regions.length; i++) {
            out[i] = regions[i].finish();
        }
        return out;
    }

    FarGeometry solid() {
        return solid.finish();
    }

    private static void push(Acc acc, int slot, float[] p, int c0, int c1, int c2, int c3,
                             float centerX, float centerZ, float hash) {
        acc.ensureVertex();
        acc.ensureQuad();
        int base = acc.vertexCount;
        System.arraycopy(p, 0, acc.positions, base * 3, 12);
        acc.colors[base] = c0;
        acc.colors[base + 1] = c1;
        acc.colors[base + 2] = c2;
        acc.colors[base + 3] = c3;
        for (int v = 0; v < 4; v++) {
            acc.cellCenters[(base + v) * 2] = centerX;
            acc.cellCenters[(base + v) * 2 + 1] = centerZ;
            acc.cellHashes[base + v] = hash;
        }
        for (int v = 0; v < 4; v++) {
            float x = p[v * 3];
            float y = p[v * 3 + 1];
            float z = p[v * 3 + 2];
            if (x < acc.minX) acc.minX = x;
            if (y < acc.minY) acc.minY = y;
            if (z < acc.minZ) acc.minZ = z;
            if (x > acc.maxX) acc.maxX = x;
            if (y > acc.maxY) acc.maxY = y;
            if (z > acc.maxZ) acc.maxZ = z;
        }
        int q = acc.quadCount * 4;
        acc.quadVerts[q] = base;
        acc.quadVerts[q + 1] = base + 1;
        acc.quadVerts[q + 2] = base + 2;
        acc.quadVerts[q + 3] = base + 3;
        acc.quadSlots[acc.quadCount] = slot;
        acc.vertexCount += 4;
        acc.quadCount++;
    }

    private static final class Region {
        final int regionX;
        final int regionZ;
        final Acc acc = new Acc();

        Region(int regionX, int regionZ) {
            this.regionX = regionX;
            this.regionZ = regionZ;
        }

        FarRegionMesh finish() {
            return new FarRegionMesh(
                    regionX, regionZ,
                    acc.positionsCopy(), acc.colorsCopy(), acc.quadVertsCopy(),
                    acc.cellCentersCopy(), acc.cellHashesCopy(),
                    acc.chunkIds.toArray(), acc.quadSlotsCopy(),
                    acc.minX(), acc.minY(), acc.minZ(), acc.maxX(), acc.maxY(), acc.maxZ());
        }
    }

    private static final class Acc {
        private float[] positions = new float[3 * 4096];
        private int[] colors = new int[4096];
        private float[] cellCenters = new float[2 * 4096];
        private float[] cellHashes = new float[4096];
        private int[] quadVerts = new int[4 * 1024];
        private int[] quadSlots = new int[1024];
        private int vertexCount;
        private int quadCount;
        private final Map<Long, Integer> chunkSlots = new HashMap<>();
        private final IntList chunkIds = new IntList();
        private float minX = Float.MAX_VALUE;
        private float minY = Float.MAX_VALUE;
        private float minZ = Float.MAX_VALUE;
        private float maxX = -Float.MAX_VALUE;
        private float maxY = -Float.MAX_VALUE;
        private float maxZ = -Float.MAX_VALUE;

        void ensureVertex() {
            if ((vertexCount + 4) * 3 > positions.length) {
                positions = grow(positions, positions.length * 2);
            }
            if (vertexCount + 4 > colors.length) {
                colors = grow(colors, colors.length * 2);
            }
            if ((vertexCount + 4) * 2 > cellCenters.length) {
                cellCenters = grow(cellCenters, cellCenters.length * 2);
            }
            if (vertexCount + 4 > cellHashes.length) {
                cellHashes = grow(cellHashes, cellHashes.length * 2);
            }
        }

        void ensureQuad() {
            if ((quadCount + 1) * 4 > quadVerts.length) {
                quadVerts = grow(quadVerts, quadVerts.length * 2);
            }
            if (quadCount + 1 > quadSlots.length) {
                quadSlots = grow(quadSlots, quadSlots.length * 2);
            }
        }

        float minX() {
            return minX == Float.MAX_VALUE ? 0.0f : minX;
        }

        float minY() {
            return minY == Float.MAX_VALUE ? 0.0f : minY;
        }

        float minZ() {
            return minZ == Float.MAX_VALUE ? 0.0f : minZ;
        }

        float maxX() {
            return maxX == -Float.MAX_VALUE ? 0.0f : maxX;
        }

        float maxY() {
            return maxY == -Float.MAX_VALUE ? 0.0f : maxY;
        }

        float maxZ() {
            return maxZ == -Float.MAX_VALUE ? 0.0f : maxZ;
        }

        float[] positionsCopy() {
            return slice(positions, vertexCount * 3);
        }

        int[] colorsCopy() {
            return slice(colors, vertexCount);
        }

        int[] quadVertsCopy() {
            return slice(quadVerts, quadCount * 4);
        }

        int[] quadSlotsCopy() {
            return slice(quadSlots, quadCount);
        }

        float[] cellCentersCopy() {
            return slice(cellCenters, vertexCount * 2);
        }

        float[] cellHashesCopy() {
            return slice(cellHashes, vertexCount);
        }

        FarGeometry finish() {
            return new FarGeometry(positionsCopy(), colorsCopy(), quadVertsCopy(),
                    cellCentersCopy(), cellHashesCopy());
        }
    }

    private static float[] grow(float[] data, int size) {
        float[] out = new float[size];
        System.arraycopy(data, 0, out, 0, data.length);
        return out;
    }

    private static int[] grow(int[] data, int size) {
        int[] out = new int[size];
        System.arraycopy(data, 0, out, 0, data.length);
        return out;
    }

    private static float[] slice(float[] data, int length) {
        float[] out = new float[length];
        System.arraycopy(data, 0, out, 0, length);
        return out;
    }

    static int[] slice(int[] data, int length) {
        int[] out = new int[length];
        System.arraycopy(data, 0, out, 0, length);
        return out;
    }

    /** 极简 int 动态数组。 */
    static final class IntList {
        private int[] data = new int[16];
        private int size;

        void add(int value) {
            if (size == data.length) {
                data = grow(data, data.length * 2);
            }
            data[size++] = value;
        }

        int size() {
            return size;
        }

        int[] toArray() {
            return slice(data, size);
        }
    }
}
