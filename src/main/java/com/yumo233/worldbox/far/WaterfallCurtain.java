package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 世界域边缘的水幕瀑布：把世界盒四条边向下转折成连续垂落水幕（桌布垂落式薄层曲面）。
 *
 * <p>四条边各挂一张幕，幕面先贴海面向外翻出 {@link #SHOULDER_RADIUS} 格圆角肩口，
 * 再竖直坠下 {@link #DROP_DEPTH} 格，和海面（{@link OceanPlane#height}）连续过渡。
 * 纯 Java、不引用任何 {@code net.minecraft} 类型，GameTest 里能直接软件比对。</p>
 *
 * <p>顶点带格心和逐列伪随机值：{@code CellCenter} = (沿边世界坐标, 归一化落差 t)，
 * {@code CellHash} = 每列固定值（同列所有行一致，着色器据此拉出一丝一丝的竖条纹）。</p>
 */
public final class WaterfallCurtain {

    /** 肩口半径：海面向外翻出的水平距离（也是竖直段的起始深度）。 */
    public static final float SHOULDER_RADIUS = 12.0f;
    /** 竖直坠落深度：从海平面算起总共坠下多少格。 */
    public static final float DROP_DEPTH = 64.0f;
    /** 幕面沿边方向的列宽（格）；一列一条竖条纹。 */
    public static final int COLUMN_BLOCKS = 16;

    /** 剖面总行数：圆弧 6 段 = 7 行，竖直 8 段 = 8 行，合计 15 行。 */
    private static final int ROWS = 15;
    private static final int ARC_SEGMENTS = 6;
    private static final int DROP_SEGMENTS = 8;

    /** 顶行（贴海面）的顶点 alpha，按落差线性递减到坠底时的 alpha。 */
    private static final float ALPHA_TOP = 232.0f;
    private static final float ALPHA_BOTTOM = 16.0f;

    private WaterfallCurtain() {
    }

    /** 幕顶高度：和海面同高，保证与海面连续过渡。 */
    public static float topY(int seaLevel) {
        return OceanPlane.height(seaLevel);
    }

    /**
     * 按世界域 [lo, hi] 的棋盘边长铺四条边的水幕。
     *
     * @param seaLevel 海平面高度
     * @param boardSize 棋盘边长（格）
     */
    public static FarGeometry build(int seaLevel, int boardSize) {
        float top = topY(seaLevel);
        float lo = SandboxParams.worldMinBlock(boardSize);
        float hi = SandboxParams.worldMaxBlock(boardSize);
        float edgeLen = hi - lo;                       // 世界域一条边的长度
        int cols = Math.max(1, (int) (edgeLen / COLUMN_BLOCKS));
        int perSide = cols + 1;                        // 每行每边顶点数
        int vertsPerSide = ROWS * perSide;
        int totalVerts = 4 * vertsPerSide;
        int totalQuads = 4 * (ROWS - 1) * cols;

        float[] positions = new float[totalVerts * 3];
        int[] colors = new int[totalVerts];
        int[] quadVerts = new int[totalQuads * 4];
        float[] cellCenters = new float[totalVerts * 2];
        float[] cellHashes = new float[totalVerts];

        int waterColor = VoxelFarColors.packed(VoxelFarColors.water()) & 0x00FFFFFF;

        for (int edge = 0; edge < 4; edge++) {
            for (int row = 0; row < ROWS; row++) {
                float[] od = profile(row);
                float o = od[0];
                float d = od[1];
                float y = top - d;
                int alpha = alphaAt(d / DROP_DEPTH);
                int color = (alpha << 24) | waterColor;
                for (int col = 0; col <= cols; col++) {
                    float u = lo + (float) col / cols * edgeLen;   // 沿边世界坐标
                    float[] p = position(edge, lo, hi, u, o);
                    int vi = edge * vertsPerSide + row * perSide + col;
                    positions[vi * 3] = p[0];
                    positions[vi * 3 + 1] = y;
                    positions[vi * 3 + 2] = p[1];
                    colors[vi] = color;
                    cellCenters[vi * 2] = u;
                    cellCenters[vi * 2 + 1] = d / DROP_DEPTH;
                    cellHashes[vi] = columnHash(edge, col);
                }
            }
        }

        int q = 0;
        for (int edge = 0; edge < 4; edge++) {
            for (int row = 0; row < ROWS - 1; row++) {
                for (int col = 0; col < cols; col++) {
                    int v00 = edge * vertsPerSide + row * perSide + col;
                    int v10 = v00 + 1;
                    int v01 = v00 + perSide;
                    int v11 = v01 + 1;
                    quadVerts[q * 4] = v00;
                    quadVerts[q * 4 + 1] = v10;
                    quadVerts[q * 4 + 2] = v11;
                    quadVerts[q * 4 + 3] = v01;
                    q++;
                }
            }
        }

        return new FarGeometry(positions, colors, quadVerts, cellCenters, cellHashes);
    }

    /**
     * 第 row 行的 (水平外扩量 o, 竖直坠落量 d)。
     * 前 7 行是半径 SHOULDER_RADIUS 的四分之一圆弧，后 8 行是竖直段。
     */
    private static float[] profile(int row) {
        if (row <= ARC_SEGMENTS) {
            double theta = (double) row / ARC_SEGMENTS * (Math.PI / 2.0);
            float o = SHOULDER_RADIUS * (float) Math.sin(theta);
            float d = SHOULDER_RADIUS * (float) (1.0 - Math.cos(theta));
            return new float[] {o, d};
        }
        int j = row - ARC_SEGMENTS;
        float o = SHOULDER_RADIUS;
        float d = SHOULDER_RADIUS + (DROP_DEPTH - SHOULDER_RADIUS) * j / (float) DROP_SEGMENTS;
        return new float[] {o, d};
    }

    /** 第 edge 条边、沿边坐标 u、外扩量 o 处的世界 (x, z)。Item 426 粒子层也用它定位落点线。 */
    public static float[] position(int edge, float lo, float hi, float u, float o) {
        switch (edge) {
            case 0:  // 北边：z = lo，外法线朝 -z
                return new float[] {u, lo - o};
            case 1:  // 南边：z = hi，外法线朝 +z
                return new float[] {u, hi + o};
            case 2:  // 西边：x = lo，外法线朝 -x
                return new float[] {lo - o, u};
            default: // 东边：x = hi，外法线朝 +x
                return new float[] {hi + o, u};
        }
    }

    /** 第 edge 条边的水平外法线（单位向量，[dx, dz]）：北 -z、南 +z、西 -x、东 +x。 */
    public static float[] edgeOutward(int edge) {
        return switch (edge) {
            case 0 -> new float[] {0.0f, -1.0f};
            case 1 -> new float[] {0.0f, 1.0f};
            case 2 -> new float[] {-1.0f, 0.0f};
            default -> new float[] {1.0f, 0.0f};
        };
    }

    /** 第 edge 条边沿边方向的单位切线（[dx, dz]）：北/南边沿 x，东/西边沿 z。 */
    public static float[] edgeTangent(int edge) {
        return switch (edge) {
            case 0, 1 -> new float[] {1.0f, 0.0f};
            default -> new float[] {0.0f, 1.0f};
        };
    }

    /** 按归一化落差 t 取顶点 alpha：顶部最实，坠底最透，严格递减。 */
    public static float alphaAtDrop(float t) {
        float a = ALPHA_TOP + (ALPHA_BOTTOM - ALPHA_TOP) * t;
        return Math.max(0, Math.min(255, (float) Math.round(a)));
    }

    /** 顶点 alpha（整型 0~255）：几何构建用，口径与 {@link #alphaAtDrop(float)} 完全一致。 */
    private static int alphaAt(float t) {
        return Math.round(alphaAtDrop(t));
    }

    /** 逐列固定伪随机值 [0,1)：同列所有行一致，着色器据此拉竖条纹。 */
    private static float columnHash(int edge, int col) {
        int h = edge * 73856093 ^ col * 19349663;
        h = (h ^ (h >>> 13)) * 1274126177;
        h = h ^ (h >>> 16);
        return ((h & 0x7FFFFFFF) % 100003) / 100003.0f;
    }
}
