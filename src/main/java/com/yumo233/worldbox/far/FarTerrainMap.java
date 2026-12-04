package com.yumo233.worldbox.far;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.IntPredicate;

import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 沙盘远景网格：把 {@link SandboxHeightmap}（服务端算好的高度图）变成一套可以整张上显卡的几何。
 *
 * <p><b>几何分三层</b>：</p>
 * <ol>
 *   <li>地面层：按 256×256 格一块分成若干 {@link FarRegionMesh}，每块自己的顶点缓冲 + 索引缓冲，
 *       这样真方块盖住的地方可以按<b>区块粒度</b>剔除，区块进出一帧重算索引、顶点不动。</li>
 *   <li>侧壁 + 底锥：棋盘四周的岩壁（地表往下 24 格，分三段变暗）加上往中心收窄的锥形底，
 *       整个「浮空岛」就靠这两样立起来。</li>
 *   <li>棋盘外：一张巨大的黑面，把虚空压成纯黑。</li>
 * </ol>
 *
 * <p><b>高度取哪里</b>：节点高度直接取高度图里相邻列的 {@code 地表 y}（已平滑），
 * 而高度图是从生成器的最终密度函数解析求零点算的 —— 所以网格和真方块是同一块地（G11）。</p>
 *
 * <p><b>纯 Java</b>：不引用任何 {@code net.minecraft} 类型，GameTest 里可以直接建、软件光栅化。</p>
 */
public final class FarTerrainMap {
    /** 整个网格只建一次；GameTest 的 G16 断言它不会随着区块进出再涨。 */
    private static final AtomicInteger BUILD_COUNT = new AtomicInteger();

    /** 棋盘外黑虚空的面色（纯黑）。 */
    public static final int VOID_COLOR = 0xFF000000;

    private final int size;
    private final int seaLevel;
    private final FarRegionMesh[] regions;
    private final int regionsPerSide;
    private final int chunksPerSide;
    private final FarGeometry solid;
    private final FarGeometry voidPlane;

    private final long buildNanos;
    private final int vertexCount;
    private final int quadCount;
    private final int indexCount;

    private FarTerrainMap(int size, int seaLevel, FarRegionMesh[] regions, int regionsPerSide,
                          int chunksPerSide, FarGeometry solid, FarGeometry voidPlane,
                          long buildNanos, int vertexCount, int quadCount, int indexCount) {
        this.size = size;
        this.seaLevel = seaLevel;
        this.regions = regions;
        this.regionsPerSide = regionsPerSide;
        this.chunksPerSide = chunksPerSide;
        this.solid = solid;
        this.voidPlane = voidPlane;
        this.buildNanos = buildNanos;
        this.vertexCount = vertexCount;
        this.quadCount = quadCount;
        this.indexCount = indexCount;
    }

    /** 网格建了几次（G16 断言恒为 1）。 */
    public static int buildCount() {
        return BUILD_COUNT.get();
    }

    /** 测试用：把计数清零。 */
    public static void resetBuildCount() {
        BUILD_COUNT.set(0);
    }

    public int size() {
        return size;
    }

    public int seaLevel() {
        return seaLevel;
    }

    public int regionCount() {
        return regions.length;
    }

    public FarRegionMesh region(int index) {
        return regions[index];
    }

    public FarRegionMesh region(int x, int z) {
        return regions[z * regionsPerSide + x];
    }

    /** 侧壁 + 底锥（浮空岛本体）。 */
    public FarGeometry solid() {
        return solid;
    }

    /** 棋盘外黑虚空。 */
    public FarGeometry voidPlane() {
        return voidPlane;
    }

    /** 建网格花了多少纳秒。 */
    public long buildNanos() {
        return buildNanos;
    }

    public int vertexCount() {
        return vertexCount;
    }

    public int quadCount() {
        return quadCount;
    }

    public int indexCount() {
        return indexCount;
    }

    /**
     * 建整张网格。整个过程中 {@code BUILD_COUNT} 只加一，
     * 之后不管区块怎么进出都不再调用这个（G16）。
     */
    public static FarTerrainMap build(SandboxHeightmap map) {
        long start = System.nanoTime();
        BUILD_COUNT.incrementAndGet();

        int size = map.size();
        int seaLevel = map.seaLevel();
        int chunksPerSide = (size + 15) / 16;
        int regionsPerSide = Math.max(1, (size + FarRegionMesh.REGION_BLOCKS - 1) / FarRegionMesh.REGION_BLOCKS);
        int span = (size + regionsPerSide - 1) / regionsPerSide;

        int n = size + 1;
        float[] nodeHeights = new float[n * n];
        int[] nodeColors = new int[n * n];
        buildNodes(map, nodeHeights, nodeColors);
        shadeNodes(nodeHeights, nodeColors);

        FarRegionMesh[] regions = new FarRegionMesh[regionsPerSide * regionsPerSide];
        int vertices = 0;
        int quads = 0;
        int indices = 0;
        for (int rz = 0; rz < regionsPerSide; rz++) {
            for (int rx = 0; rx < regionsPerSide; rx++) {
                FarRegionMesh region = FarRegionMesh.build(rx, rz, span, size, seaLevel,
                        nodeHeights, nodeColors, chunksPerSide);
                regions[rz * regionsPerSide + rx] = region;
                vertices += region.vertexCount();
                quads += region.quadCount();
                indices += region.quadCount() * 6;
            }
        }
        FarGeometry solid = buildSolidSkirt(map, nodeHeights);
        FarGeometry voidPlane = buildVoidPlane(map, nodeHeights);
        vertices += solid.vertexCount() + voidPlane.vertexCount();
        quads += solid.quadCount() + voidPlane.quadCount();
        indices += (solid.quadCount() + voidPlane.quadCount()) * 6;

        long nanos = System.nanoTime() - start;
        return new FarTerrainMap(size, seaLevel, regions, regionsPerSide, chunksPerSide,
                solid, voidPlane, nanos, vertices, quads, indices);
    }

    /**
     * 更新区块可见性，返回变脏的区域下标（要重传索引）。
     *
     * @return 哪些区域要重建索引缓冲
     */
    public int[] updateVisibility(IntPredicate boardChunkVisible) {
        List<Integer> dirty = new ArrayList<>();
        for (int i = 0; i < regions.length; i++) {
            if (regions[i].updateVisibility(boardChunkVisible)) {
                dirty.add(i);
            }
        }
        int[] out = new int[dirty.size()];
        for (int i = 0; i < out.length; i++) {
            out[i] = dirty.get(i);
        }
        return out;
    }

    /**
     * 节点高度：一个节点挨着至多四列，取它们的<b>地表 y 平均</b>，所以网格面是斜的而不是台阶。
     * 水下的列按海平面压平，免得湖面上浮出一圈尖刺。
     */
    private static void buildNodes(SandboxHeightmap map, float[] nodeHeights, int[] nodeColors) {
        int size = map.size();
        int seaLevel = map.seaLevel();
        int n = size + 1;
        for (int nz = 0; nz < n; nz++) {
            int z0 = Math.max(0, nz - 1);
            int z1 = Math.min(size - 1, nz);
            for (int nx = 0; nx < n; nx++) {
                int x0 = Math.max(0, nx - 1);
                int x1 = Math.min(size - 1, nx);
                float sum = 0f;
                int count = 0;
                int r = 0;
                int g = 0;
                int b = 0;
                int dry = 0;
                for (int z = z0; z <= z1; z++) {
                    for (int x = x0; x <= x1; x++) {
                        int surface = map.surfaceY(x, z);
                        if (surface < seaLevel) {
                            // 水下：海床压到水面下 1.5 格。一是湖面上不会冒出尖角，
                            // 二是必须跟水面四边形（y = seaLevel - 0.125）拉开距离，
                            // 否则两块面共面，远处深度精度一差就闪成一片。
                            sum += seaLevel - 1.5f;
                        } else {
                            sum += surface;
                            int rgb = TerrainPalette.rgb(TerrainPalette.color(map.colorAt(x, z)));
                            r += rgb >> 16 & 0xFF;
                            g += rgb >> 8 & 0xFF;
                            b += rgb & 0xFF;
                            dry++;
                        }
                        count++;
                    }
                }
                int index = nz * n + nx;
                nodeHeights[index] = sum / count;
                nodeColors[index] = dry == 0
                        ? TerrainPalette.color(TerrainPalette.SEABED)
                        : TerrainPalette.pack(r / dry, g / dry, b / dry);
            }
        }
    }

    /** 方向光：给每个节点按坡度调亮调暗，远处看才有体积感（纯顶点色，不吃光照贴图）。 */
    private static void shadeNodes(float[] nodeHeights, int[] nodeColors) {
        int n = (int) Math.round(Math.sqrt(nodeHeights.length));
        float lx = 0.45f;
        float ly = 0.80f;
        float lz = 0.40f;
        float inv = 1f / (float) Math.sqrt(lx * lx + ly * ly + lz * lz);
        for (int nz = 0; nz < n; nz++) {
            for (int nx = 0; nx < n; nx++) {
                int left = nz * n + Math.max(0, nx - 1);
                int right = nz * n + Math.min(n - 1, nx + 1);
                int up = Math.max(0, nz - 1) * n + nx;
                int down = Math.min(n - 1, nz + 1) * n + nx;
                float dhx = (nodeHeights[right] - nodeHeights[left]) * 0.5f;
                float dhz = (nodeHeights[down] - nodeHeights[up]) * 0.5f;
                // 面法线 (-dhx, 1, -dhz) 归一后和光源点乘
                float nxv = -dhx;
                float nyv = 1f;
                float nzv = -dhz;
                float len = (float) Math.sqrt(nxv * nxv + nyv * nyv + nzv * nzv);
                float diff = (nxv * lx + nyv * ly + nzv * lz) * inv / len;
                if (diff < 0f) {
                    diff = 0f;
                }
                float factor = 0.62f + 0.48f * diff;
                int index = nz * n + nx;
                nodeColors[index] = TerrainPalette.shade(nodeColors[index], factor);
            }
        }
    }

    /**
     * 棋盘外一圈的参数化轮廓：{@code u} ∈ [0, 1] 绕一圈，
     * 四条边依次是北（z=小）、东（x=大）、南（z=大）、西（x=小），四角会重合，闭环。
     * {@code inset} 是四条边向里缩多少 —— 缩到 {@code size/2} 就四条边全收在中心点。
     */
    private static void perimeter(int size, float inset, float u, float[] out) {
        float side = u * 4f;
        int s = (int) Math.floor(side);
        float t = side - s;
        if (s < 0) {
            s = 0;
            t = 0f;
        } else if (s > 3) {
            s = 3;
            t = 1f;
        }
        float lo = inset;
        float hi = size - inset;
        switch (s) {
            case 0 -> { // 北边：z = lo，x 从 lo 到 hi
                out[0] = lo + t * (hi - lo);
                out[1] = lo;
            }
            case 1 -> { // 东边：x = hi，z 从 lo 到 hi
                out[0] = hi;
                out[1] = lo + t * (hi - lo);
            }
            case 2 -> { // 南边：z = hi，x 从 hi 到 lo
                out[0] = hi - t * (hi - lo);
                out[1] = hi;
            }
            default -> { // 西边：x = lo，z 从 hi 到 lo
                out[0] = lo;
                out[1] = hi - t * (hi - lo);
            }
        }
    }

    /** 岩壁从地表往下多少格。 */
    private static final float WALL_DEPTH = 24f;

    /** 棋盘四周边上的节点下标，顺序按北（z=0）、东（x=size）、南（z=size）、西（x=0）绕一圈。 */
    private static int edgeNodeIndex(int size, int n, int side, int k) {
        return switch (side) {
            case 0 -> k;                // 北边：第 0 行
            case 1 -> k * n + size;     // 东边：最后一列
            case 2 -> size * n + k;     // 南边：最后一行
            default -> k * n;           // 西边：第 0 列
        };
    }

    /**
     * 浮空岛的壁与底：棋盘四周的岩壁（地表往下 {@link #WALL_DEPTH} 格，分三段变暗），
     * 再往下用一圈一圈往中心内收的环拼成锥形底。
     */
    private static FarGeometry buildSolidSkirt(SandboxHeightmap map, float[] nodeHeights) {
        int size = map.size();
        int n = size + 1;
        int step = 8;
        int stationsPerSide = size / step + 1;
        int ringPoints = 4 * stationsPerSide;
        float segmentDepth = WALL_DEPTH / 3f;

        float edgeMin = Float.MAX_VALUE;
        for (int side = 0; side < 4; side++) {
            for (int k = 0; k <= size; k++) {
                edgeMin = Math.min(edgeMin, nodeHeights[edgeNodeIndex(size, n, side, k)]);
            }
        }
        float baseY = edgeMin - WALL_DEPTH;

        float[] wallShade = {0.52f, 0.40f, 0.30f};
        float[] sideTint = {0.95f, 1.06f, 1.00f, 0.88f};
        int rock = TerrainPalette.color(TerrainPalette.ROCK);

        IntList pos = new IntList(1 << 18);
        IntList col = new IntList(1 << 16);
        IntList quads = new IntList(1 << 17);

        float[] pa = new float[2];
        float[] pb = new float[2];
        for (int side = 0; side < 4; side++) {
            float u0 = side / 4f;
            float u1 = (side + 1) / 4f;
            for (int cell = 0; cell < size; cell++) {
                float ua = u0 + (u1 - u0) * (cell / (float) size);
                float ub = u0 + (u1 - u0) * ((cell + 1) / (float) size);
                perimeter(size, 0f, ua, pa);
                perimeter(size, 0f, ub, pb);
                float topA = nodeHeights[edgeNodeIndex(size, n, side, cell)];
                float topB = nodeHeights[edgeNodeIndex(size, n, side, cell + 1)];
                for (int seg = 0; seg < 3; seg++) {
                    float ay = topA - seg * segmentDepth;
                    float az = topA - (seg + 1) * segmentDepth;
                    float by = topB - seg * segmentDepth;
                    float bz = topB - (seg + 1) * segmentDepth;
                    int shade = TerrainPalette.shade(rock, wallShade[seg] * sideTint[side]);
                    int base = pos.size() / 3;
                    pos.addFloat(pa[0]);
                    pos.addFloat(ay);
                    pos.addFloat(pa[1]);
                    col.add(shade);
                    pos.addFloat(pa[0]);
                    pos.addFloat(az);
                    pos.addFloat(pa[1]);
                    col.add(shade);
                    pos.addFloat(pb[0]);
                    pos.addFloat(bz);
                    pos.addFloat(pb[1]);
                    col.add(shade);
                    pos.addFloat(pb[0]);
                    pos.addFloat(by);
                    pos.addFloat(pb[1]);
                    col.add(shade);
                    quads.add(base);
                    quads.add(base + 1);
                    quads.add(base + 2);
                    quads.add(base + 3);
                }
            }
        }

        float[] ringInset = {0f, size / 8f, size / 4f, size * 3f / 8f, size / 2f};
        float[] ringY = {baseY, baseY - 8f, baseY - 18f, baseY - 28f, baseY - 40f};
        float[] ringShade = {0f, 0.46f, 0.34f, 0.25f, 0.17f};
        float[][] rings = new float[5][ringPoints * 3];
        for (int r = 0; r < 5; r++) {
            for (int k = 0; k < ringPoints; k++) {
                perimeter(size, ringInset[r], k / (float) ringPoints, pa);
                float y;
                if (r == 0) {
                    // 最外圈贴着岩壁底：用真实地表高度，和岩壁严丝合缝
                    int side = Math.min(3, k / stationsPerSide);
                    int kk = Math.min(size, (k % stationsPerSide) * step);
                    y = nodeHeights[edgeNodeIndex(size, n, side, kk)] - WALL_DEPTH;
                } else {
                    y = ringY[r];
                }
                rings[r][k * 3] = pa[0];
                rings[r][k * 3 + 1] = y;
                rings[r][k * 3 + 2] = pa[1];
            }
        }
        for (int r = 0; r < 4; r++) {
            int shade = TerrainPalette.shade(rock, ringShade[r + 1]);
            for (int k = 0; k < ringPoints; k++) {
                int k1 = (k + 1) % ringPoints;
                int base = pos.size() / 3;
                pos.addFloat(rings[r][k * 3]);
                pos.addFloat(rings[r][k * 3 + 1]);
                pos.addFloat(rings[r][k * 3 + 2]);
                col.add(shade);
                pos.addFloat(rings[r][k1 * 3]);
                pos.addFloat(rings[r][k1 * 3 + 1]);
                pos.addFloat(rings[r][k1 * 3 + 2]);
                col.add(shade);
                pos.addFloat(rings[r + 1][k1 * 3]);
                pos.addFloat(rings[r + 1][k1 * 3 + 1]);
                pos.addFloat(rings[r + 1][k1 * 3 + 2]);
                col.add(shade);
                pos.addFloat(rings[r + 1][k * 3]);
                pos.addFloat(rings[r + 1][k * 3 + 1]);
                pos.addFloat(rings[r + 1][k * 3 + 2]);
                col.add(shade);
                quads.add(base);
                quads.add(base + 1);
                quads.add(base + 2);
                quads.add(base + 3);
            }
        }

        return new FarGeometry(pos.toFloatArray(), col.toArray(), quads.toArray());
    }

    /**
     * 棋盘外那张纯黑虚空面：压在底锥下方，从任何角度看棋盘外都是黑的。
     *
     * <p>不做成一大张四边形，而是切成 {@link #VOID_GRID}×{@link #VOID_GRID} 的小格：
     * 一整张的时候，只要有一个角跑到相机后面（从岛底下往上看就会），整张面就没了；
     * 切成小格以后总有一批格子还在视锥里，虚空才不会漏成背景色。</p>
     */
    private static FarGeometry buildVoidPlane(SandboxHeightmap map, float[] nodeHeights) {
        int size = map.size();
        float lowest = Float.MAX_VALUE;
        for (int i = 0; i < nodeHeights.length; i++) {
            lowest = Math.min(lowest, nodeHeights[i]);
        }
        // 底锥尖在「最矮边缘 - 24 - 40」附近，也就是 lowest - 64 上下。
        // 虚空面再往下 120 格：一是绝不切进锥体，二是从岛底下往上看时锥体是悬在黑面
        // 上方的，而不是贴着黑面被糊掉。
        float y = lowest - 184f;
        float reach = size * 2.5f;
        float cx = size / 2f;
        float cell = reach * 2f / VOID_GRID;
        int vertexCount = (VOID_GRID + 1) * (VOID_GRID + 1);
        float[] positions = new float[vertexCount * 3];
        int[] colors = new int[vertexCount];
        for (int gz = 0; gz <= VOID_GRID; gz++) {
            for (int gx = 0; gx <= VOID_GRID; gx++) {
                int index = gz * (VOID_GRID + 1) + gx;
                positions[index * 3] = cx - reach + gx * cell;
                positions[index * 3 + 1] = y;
                positions[index * 3 + 2] = cx - reach + gz * cell;
                colors[index] = VOID_COLOR;
            }
        }
        int[] quadVerts = new int[VOID_GRID * VOID_GRID * 4];
        int q = 0;
        for (int gz = 0; gz < VOID_GRID; gz++) {
            for (int gx = 0; gx < VOID_GRID; gx++) {
                int v00 = gz * (VOID_GRID + 1) + gx;
                int v10 = v00 + 1;
                int v01 = v00 + VOID_GRID + 1;
                int v11 = v01 + 1;
                quadVerts[q * 4] = v00;
                quadVerts[q * 4 + 1] = v10;
                quadVerts[q * 4 + 2] = v11;
                quadVerts[q * 4 + 3] = v01;
                q++;
            }
        }
        return new FarGeometry(positions, colors, quadVerts);
    }

    /** 虚空面切成多少格 × 多少格。 */
    private static final int VOID_GRID = 8;

    /** 简单的 int 序列（顺便能塞 float 位模式）。 */
    private static final class IntList {
        private int[] data;
        private int size;

        IntList(int capacity) {
            this.data = new int[Math.max(16, capacity)];
        }

        int size() {
            return size;
        }

        void add(int value) {
            if (size == data.length) {
                data = java.util.Arrays.copyOf(data, data.length * 2);
            }
            data[size++] = value;
        }

        void addFloat(float value) {
            add(Float.floatToRawIntBits(value));
        }

        int[] toArray() {
            return java.util.Arrays.copyOf(data, size);
        }

        float[] toFloatArray() {
            float[] out = new float[size];
            for (int i = 0; i < size; i++) {
                out[i] = Float.intBitsToFloat(data[i]);
            }
            return out;
        }
    }
}
