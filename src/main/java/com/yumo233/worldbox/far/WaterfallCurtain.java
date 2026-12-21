package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 世界域边缘的水幕瀑布（Item 425/426）：沿世界盒四条边各铺一层层叠的水幕，层层递进往下落。
 *
 * <p>内层是主体幕（Item 425 的桌布垂面剖面）：先从海面往外沿 {@link #SHOULDER_RADIUS} 格
 * 划出圆角肩口弧面，再竖直下落 {@link #DROP_DEPTH} 格。外层两层沿下落越来越往外扇开
 * （{@link #LAYER_FAN}），三层流速不同、厚度不同——不再是一块平幕，而是叠出扇形的、
 * 有体积感和纵深的水幕（Item 426 立体化）。</p>
 *
 * <p>肩口与海面（{@link OceanPlane#height}）连续过渡，没有接缝。纯 Java，不引用任何
 * {@code net.minecraft} 类型，GameTest 里可以直接软件比对。</p>
 *
 * <p>顶点带着格心与列伪随机：{@code CellCenter} = (沿边世界坐标, 归一化落差 t)，
 * {@code CellHash} = 每列一个固定值（同列所有行一致，shader 拿它抽丝状竖纹）。
 * 每层哈希带自己的相位偏移，防止三层的竖纹排成一条线、像一张印出来的布。</p>
 */
public final class WaterfallCurtain {

    /** 肩口半径：从海面往外沿的水平距离（同时也是竖直段的起始落差）。 */
    public static final float SHOULDER_RADIUS = 12.0f;
    /** 竖直下落深度：从海面起一共落多少格。 */
    public static final float DROP_DEPTH = 64.0f;
    /** 幕面沿边方向的列宽（格），一列一条竖纹。 */
    public static final int COLUMN_BLOCKS = 16;

    /** 水幕层数：内层主体，外层两层扇开渐薄，叠出体积感。 */
    public static final int LAYER_COUNT = 3;

    /** 每层竖直段的外扩量（格）：内层直落，外层两层越落越往外扇，形成层层递进的扇形。 */
    private static final float[] LAYER_FAN = {0.0f, 3.5f, 7.0f};
    /** 每层的透明度缩放：内层主体，外层渐薄，三层叠出由厚到薄的层次。 */
    private static final float[] LAYER_ALPHA_MUL = {1.0f, 0.55f, 0.30f};
    /** 每层的流速（外层更快）：层间速度差产生相对滚动的视差，是立体感的主要来源之一。 */
    private static final float[] LAYER_SPEED = {1.0f, 1.35f, 1.7f};
    /** 每层列伪随机的相位偏移：防止三层的竖纹排成一条线。 */
    private static final int[] LAYER_HASH_SHIFT = {0, 7919, 15833};

    /** 扇开曲线指数：大于 1，扇形上紧下松，像水越落越往外抛。 */
    private static final float FAN_EXP = 1.3f;

    /** 剖面总行数：弧 6 段 = 7 行，竖直 8 段 = 8 行，共 15 行。 */
    private static final int ROWS = 15;
    private static final int ARC_SEGMENTS = 6;
    private static final int DROP_SEGMENTS = 8;

    /** 幕顶一行（贴着海面）的顶点透明度，随落差线性降到幕底。 */
    private static final float ALPHA_TOP = 232.0f;
    private static final float ALPHA_BOTTOM = 16.0f;

    private WaterfallCurtain() {
    }

    /** 幕顶高度：与海面同高，保证跟海面连续过渡。 */
    public static float topY(int seaLevel) {
        return OceanPlane.height(seaLevel);
    }

    /**
     * 按世界域 [lo, hi] 的棋盘边长铺四条边的水幕（内层主体幕）。
     *
     * @param seaLevel 海面高度
     * @param boardSize 棋盘边长（格）
     */
    public static FarGeometry build(int seaLevel, int boardSize) {
        return buildLayer(seaLevel, boardSize, 0);
    }

    /**
     * 铺第 {@code layer} 层水幕：0 层是内层主体幕（Item 425 剖面，扇开量为 0），
     * 外层的竖直段按 {@link #LAYER_FAN} 越落越往外扇，透明度按 {@link #LAYER_ALPHA_MUL} 缩放。
     */
    public static FarGeometry buildLayer(int seaLevel, int boardSize, int layer) {
        float top = topY(seaLevel);
        float lo = SandboxParams.worldMinBlock(boardSize);
        float hi = SandboxParams.worldMaxBlock(boardSize);
        float edgeLen = hi - lo;
        int cols = Math.max(1, (int) (edgeLen / COLUMN_BLOCKS));
        int perSide = cols + 1;
        int vertsPerSide = ROWS * perSide;
        int totalVerts = 4 * vertsPerSide;
        int totalQuads = 4 * (ROWS - 1) * cols;

        float[] positions = new float[totalVerts * 3];
        int[] colors = new int[totalVerts];
        int[] quadVerts = new int[totalQuads * 4];
        float[] cellCenters = new float[totalVerts * 2];
        float[] cellHashes = new float[totalVerts];

        float waterColor = VoxelFarColors.packed(VoxelFarColors.water()) & 0x00FFFFFF;
        float alphaMul = LAYER_ALPHA_MUL[layer];

        for (int edge = 0; edge < 4; edge++) {
            for (int row = 0; row < ROWS; row++) {
                float[] od = profile(row, layer);
                float o = od[0];
                float d = od[1];
                float y = top - d;
                int alpha = Math.round(alphaAtDrop(d / DROP_DEPTH) * alphaMul);
                int color = (alpha << 24) | waterColor;
                for (int col = 0; col <= cols; col++) {
                    float u = lo + (float) col / cols * edgeLen;
                    float[] p = position(edge, lo, hi, u, o);
                    int vi = edge * vertsPerSide + row * perSide + col;
                    positions[vi * 3] = p[0];
                    positions[vi * 3 + 1] = y;
                    positions[vi * 3 + 2] = p[1];
                    colors[vi] = color;
                    cellCenters[vi * 2] = u;
                    cellCenters[vi * 2 + 1] = d / DROP_DEPTH;
                    cellHashes[vi] = columnHash(edge, col + LAYER_HASH_SHIFT[layer]);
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
     * 第 {@code row} 行在 {@code layer} 层的（水平外扩 o，竖直落差 d）。前 7 行是半径 SHOULDER_RADIUS
     * 的四分之一圆弧（各层相同，保证肩口贴着海面），后 8 行是竖直段，外扩量按 {@link #LAYER_FAN}
     * 随落差增大而扇开。
     */
    private static float[] profile(int row, int layer) {
        if (row <= ARC_SEGMENTS) {
            double theta = (double) row / ARC_SEGMENTS * (Math.PI / 2.0);
            float o = SHOULDER_RADIUS * (float) Math.sin(theta);
            float d = SHOULDER_RADIUS * (float) (1.0 - Math.cos(theta));
            return new float[] {o, d};
        }
        int j = row - ARC_SEGMENTS;
        float u = j / (float) DROP_SEGMENTS;
        float o = SHOULDER_RADIUS + LAYER_FAN[layer] * (float) Math.pow(u, FAN_EXP);
        float d = SHOULDER_RADIUS + (DROP_DEPTH - SHOULDER_RADIUS) * u;
        return new float[] {o, d};
    }

    /**
     * 边 {@code edge} 上、沿边坐标 u、外扩 o 处的世界 (x, z)。Item 426 的粒子层也用它定位落点。
     */
    public static float[] position(int edge, float lo, float hi, float u, float o) {
        switch (edge) {
            case 0: return new float[] {u, lo - o};
            case 1: return new float[] {u, hi + o};
            case 2: return new float[] {lo - o, u};
            default: return new float[] {hi + o, u};
        }
    }

    /** 边 {@code edge} 的水平外法线（单位向量，[dx, dz]）：北 -z、南 +z、西 -x、东 +x。 */
    public static float[] edgeOutward(int edge) {
        switch (edge) {
            case 0: return new float[] {0.0f, -1.0f};
            case 1: return new float[] {0.0f, 1.0f};
            case 2: return new float[] {-1.0f, 0.0f};
            default: return new float[] {1.0f, 0.0f};
        }
    }

    /** 边 {@code edge} 沿边方向的单位切线（[dx, dz]）：南/北边沿 x，东/西 边沿 z。 */
    public static float[] edgeTangent(int edge) {
        return (edge <= 1) ? new float[] {1.0f, 0.0f} : new float[] {0.0f, 1.0f};
    }

    /** 第 {@code layer} 层竖直段的外扩量（格），shader 拿它算幕面法线的倾斜。 */
    public static float layerFan(int layer) {
        return LAYER_FAN[layer];
    }

    /** 第 {@code layer} 层的流速：shader 的竖纹滚动与顶点波纹速度都乘它。 */
    public static float layerSpeed(int layer) {
        return LAYER_SPEED[layer];
    }

    /** 第 {@code layer} 层的透明度整体缩放（已烘进顶点色，渲染器不再二次调制）。 */
    public static float layerAlphaMul(int layer) {
        return LAYER_ALPHA_MUL[layer];
    }

    /** 按归一化落差 t 取顶点透明度：幕顶最厚、幕底最透，严格递减。 */
    public static float alphaAtDrop(float t) {
        float a = ALPHA_TOP + (ALPHA_BOTTOM - ALPHA_TOP) * t;
        return Math.max(0, Math.min(255, (float) Math.round(a)));
    }

    /** 每列一个固定伪随机值 [0,1)：同列所有行一致，shader 拿它抽竖纹。 */
    private static float columnHash(int edge, int col) {
        int h = 2166136261 ^ (edge * 0x9E3779B1) ^ Integer.rotateLeft(col, 7);
        h ^= (h >>> 13);
        h *= 0x85EBCA6B;
        h ^= (h >>> 16);
        return (h & 0xFFFF) / 65535.0f;
    }
}
