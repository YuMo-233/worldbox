package com.yumo233.worldbox.far;

import it.unimi.dsi.fastutil.ints.IntArrayList;
import it.unimi.dsi.fastutil.longs.Long2ObjectOpenHashMap;
import it.unimi.dsi.fastutil.ints.Int2IntOpenHashMap;
import java.util.Arrays;
import java.util.BitSet;

/**
 * 攒体素四边形：按 256×256 的区域分桶，另有一个全局桶放侧壁/底锥/虚空这类不属于任何格的东西。
 *
 * <p>每个四边形记 4 个顶点索引（顺序 v00,v10,v11,v01），顶点色已经是最终色（基色 × f），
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
    private final Long2ObjectOpenHashMap<IntArrayList> wallEdges = new Long2ObjectOpenHashMap<>();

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
        Acc acc = regionAt(blockX, blockZ).acc;
        push(acc, chunkSlot(acc, blockX, blockZ), p, c0, c1, c2, c3, centerX, centerZ, hash);
    }

    /** 只登记地表侧墙的两根竖边。跨区域或层级的墙也共用这个坐标索引。 */
    void wall(int blockX, int blockZ, float[] p, int color, float centerX, float centerZ, float hash) {
        Acc acc = regionAt(blockX, blockZ).acc;
        acc.walls.set(acc.quadCount);
        int top = (int) p[1];
        int bottom = (int) p[7];
        rememberEdge(p, 0, bottom, top);
        rememberEdge(p, 3, bottom, top);
        push(acc, chunkSlot(acc, blockX, blockZ), p, color, color, color, color, centerX, centerZ, hash);
    }

    private void rememberEdge(float[] p, int i, int bottom, int top) {
        IntArrayList heights = wallEdges.computeIfAbsent(edgeKey(p, i), key -> new IntArrayList(4));
        if (!heights.contains(bottom)) {
            heights.add(bottom);
        }
        if (!heights.contains(top)) {
            heights.add(top);
        }
    }

    private static long edgeKey(float[] p, int i) {
        return ((long) (int) p[i] << 32) | Integer.toUnsignedLong((int) p[i + 2]);
    }

    int alignWallEdges() {
        for (IntArrayList heights : wallEdges.values()) {
            if (heights.size() > 2) {
                heights.sort(null);
            }
        }
        int addedQuads = 0;
        for (Region region : regions) {
            checkCancelled();
            addedQuads += region.acc.alignWallEdges(wallEdges);
        }
        wallEdges.clear();
        return addedQuads;
    }

    private Region regionAt(int blockX, int blockZ) {
        int rx = Math.min(regionsPerSide - 1, Math.max(0, blockX / span));
        int rz = Math.min(regionsPerSide - 1, Math.max(0, blockZ / span));
        return regions[rz * regionsPerSide + rx];
    }

    private int chunkSlot(Acc acc, int blockX, int blockZ) {
        int chunkX = Math.max(0, Math.min(chunksPerSide - 1, blockX >> 4));
        int chunkZ = Math.max(0, Math.min(chunksPerSide - 1, blockZ >> 4));
        int chunkId = chunkZ * chunksPerSide + chunkX;
        int slot = acc.chunkSlots.getOrDefault(chunkId, -1);
        if (slot < 0) {
            slot = acc.chunkIds.size();
            acc.chunkSlots.put(chunkId, slot);
            acc.chunkIds.add(chunkId);
        }
        return slot;
    }

    /** 不属于任何格的几何（侧壁、底锥、海面），不参与接缝啃除。 */
    void solidQuad(float[] p, int c0, int c1, int c2, int c3) {
        push(solid, -1, p, c0, c1, c2, c3, 0.0f, 0.0f, SeamMask.NEVER_CULL);
    }

    static void checkCancelled() {
        if (Thread.currentThread().isInterrupted()) throw new java.util.concurrent.CancellationException();
    }

    /** 一次性取走所有分区。 */
    FarRegionMesh[] regions() {
        FarRegionMesh[] out = new FarRegionMesh[regions.length];
        for (int i = 0; i < regions.length; i++) {
            checkCancelled();
            out[i] = regions[i].finish();
            regions[i] = null; // 分区交付后立即放掉扩容数组，不让两份整图同时存活。
        }
        return out;
    }

    FarGeometry solid() {
        return solid.finish();
    }

    private static void push(Acc acc, int slot, float[] p, int c0, int c1, int c2, int c3,
                             float centerX, float centerZ, float hash) {
        acc.ensureVertices(acc.vertexCount + 4);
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
        private final BitSet walls = new BitSet();
        private final Int2IntOpenHashMap chunkSlots = new Int2IntOpenHashMap();
        private final IntList chunkIds = new IntList();
        private float minX = Float.MAX_VALUE;
        private float minY = Float.MAX_VALUE;
        private float minZ = Float.MAX_VALUE;
        private float maxX = -Float.MAX_VALUE;
        private float maxY = -Float.MAX_VALUE;
        private float maxZ = -Float.MAX_VALUE;

        void ensureVertices(int needed) {
            if (needed > colors.length) {
                int capacity = Math.max(needed, colors.length * 2);
                positions = grow(positions, capacity * 3);
                colors = grow(colors, capacity);
                cellCenters = grow(cellCenters, capacity * 2);
                cellHashes = grow(cellHashes, capacity);
            }
        }

        int alignWallEdges(Long2ObjectOpenHashMap<IntArrayList> edges) {
            IntArrayList indices = null;
            IntArrayList slots = null;
            int unchangedFrom = 0;
            for (int q = walls.nextSetBit(0); q >= 0; q = walls.nextSetBit(q + 1)) {
                int a = quadVerts[q * 4];
                int b = quadVerts[q * 4 + 1];
                int c = quadVerts[q * 4 + 2];
                int d = quadVerts[q * 4 + 3];
                IntArrayList left = edges.get(edgeKey(positions, a * 3));
                IntArrayList right = edges.get(edgeKey(positions, b * 3));
                if (left.size() == 2 && right.size() == 2) {
                    continue;
                }
                int bottom = (int) positions[c * 3 + 1];
                int top = (int) positions[a * 3 + 1];
                // 已登记的首尾点之间只接受其他侧墙的端点，接触和分离的边都不分片。
                int leftFrom = Arrays.binarySearch(left.elements(), 0, left.size(), bottom) + 1;
                int leftTo = Arrays.binarySearch(left.elements(), 0, left.size(), top);
                int rightFrom = Arrays.binarySearch(right.elements(), 0, right.size(), bottom) + 1;
                int rightTo = Arrays.binarySearch(right.elements(), 0, right.size(), top);
                if (leftFrom == leftTo && rightFrom == rightTo) {
                    continue;
                }
                if (indices == null) {
                    indices = new IntArrayList(quadCount * 4);
                    slots = new IntArrayList(quadCount);
                }
                indices.addElements(indices.size(), quadVerts, unchangedFrom * 4, (q - unchangedFrom) * 4);
                slots.addElements(slots.size(), quadSlots, unchangedFrom, q - unchangedFrom);
                unchangedFrom = q + 1;

                int firstLeft = vertexCount;
                addEdgeVertices(a, left, leftFrom, leftTo);
                int firstRight = vertexCount;
                addEdgeVertices(b, right, rightFrom, rightTo);
                int lastLeft = firstLeft == firstRight ? d : firstRight - 1;
                int lastRight = firstRight == vertexCount ? b : firstRight;
                int slot = quadSlots[q];
                // 沿原来的 a–c 对角线分开两侧。只有各自竖边上的断点会参与分片。
                addQuad(indices, slots, slot, a, lastRight, c, lastLeft);
                addFan(indices, slots, slot, a, b, vertexCount - 1, firstRight - 1, -1);
                addFan(indices, slots, slot, c, d, firstLeft, firstRight, 1);
            }
            if (indices == null) {
                return 0;
            }
            indices.addElements(indices.size(), quadVerts, unchangedFrom * 4, (quadCount - unchangedFrom) * 4);
            slots.addElements(slots.size(), quadSlots, unchangedFrom, quadCount - unchangedFrom);
            int added = slots.size() - quadCount;
            quadCount = slots.size();
            quadVerts = indices.elements();
            quadSlots = slots.elements();
            return added;
        }

        private void addEdgeVertices(int source, IntArrayList heights, int from, int to) {
            ensureVertices(vertexCount + to - from);
            for (int i = from; i < to; i++) {
                int v = vertexCount++;
                positions[v * 3] = positions[source * 3];
                positions[v * 3 + 1] = heights.getInt(i);
                positions[v * 3 + 2] = positions[source * 3 + 2];
                colors[v] = colors[source];
                cellCenters[v * 2] = cellCenters[source * 2];
                cellCenters[v * 2 + 1] = cellCenters[source * 2 + 1];
                cellHashes[v] = cellHashes[source];
            }
        }

        private static void addFan(IntArrayList indices, IntArrayList slots, int slot,
                                   int anchor, int start, int cut, int end, int step) {
            // 两个同向三角形可共用一个四边形。剩一个时重复末点只产生零面积三角形。
            while (cut != end) {
                int next = cut + step;
                int last = next == end ? cut : next;
                addQuad(indices, slots, slot, anchor, start, cut, last);
                start = last;
                cut = last + step;
            }
        }

        private static void addQuad(IntArrayList indices, IntArrayList slots, int slot, int a, int b, int c, int d) {
            indices.add(a);
            indices.add(b);
            indices.add(c);
            indices.add(d);
            slots.add(slot);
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
