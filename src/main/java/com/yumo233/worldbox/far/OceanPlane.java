package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.SandboxParams;

/**
 * 盘外是海：棋盘外围一圈<b>回字形</b>（外框减去棋盘那块洞）的海面，取代原来的黑虚空。
 *
 * <p>几何直接建在<b>世界坐标</b>上：外框就是<b>世界域</b>
 * {@code [center - size, center + size]} × {@code [center - size, center + size]}
 * （center = boardSize / 2，边长 2 × boardSize，中心与棋盘中心重合，每边比棋盘多出 boardSize / 2 格），
 * 中间把棋盘 {@code [0, size] × [0, size]} 挖空，正好四个四边形（北条、南条、西条、东条）。
 * 边界数字的唯一来源是 {@link SandboxParams#worldMinBlock(int)} 与
 * {@link SandboxParams#worldMaxBlock(int)}；世界域之外留空（不铺海），接 Item 425 的水幕瀑布。
 * 建好之后再也不动，也不做任何每帧平移——棋盘是固定的世界范围，海永远在棋盘外面，
 * 既不铺到棋盘底下（棋盘底下的蓝色就是从这里来的），相机飞到哪儿都在棋盘周围。
 *
 * <p>不做波浪、花纹、法线明暗，一块纯色，交给像素后处理去抖色阶。
 *
 * <p>高度比 {@code seaLevel} 低半格（{@link #DROP}），棋盘内的湖面用的是
 * {@link VoxelTerrainMap#WATER_DROP 0.125} 的偏移——两者同高会闪。
 *
 * <p>纯 Java：不引用任何 {@code net.minecraft} 类型，单测与离线光栅器可以直接用。
 */
public final class OceanPlane {
    /** 海面比 seaLevel 低多少格。 */
    public static final float DROP = 0.5f;


    private OceanPlane() {
    }

    /** 海面 y。 */
    public static float height(int seaLevel) {
        return seaLevel - DROP;
    }

    /** 指定下压量的海面 y（光影下的 LOD 海环用 drop=0，和原版水方块顶面同高）。 */
    public static float height(int seaLevel, float drop) {
        return seaLevel - drop;
    }

    /**
     * 建海面几何：棋盘外围的回字形环，共 {@link #QUAD_COUNT} 个四边形。
     *
     * <p>顶点坐标就是世界坐标，调用方不用再对模型矩阵做水平平移；
     * 棋盘范围内（含边界）没有海，所以棋盘盖不住它、它也不会盖住棋盘。
     *
     * @param boardSize 棋盘边长（格），洞正好是 {@code [0, boardSize] × [0, boardSize]}
     */
    public static FarGeometry build(int seaLevel, int boardSize) {
        return build(seaLevel, boardSize, DROP);
    }

    /** 带自定义下压量的一份海面几何（光影 LOD 用 0 压量，与非光影的自绘海面互不影响）。 */
    public static FarGeometry build(int seaLevel, int boardSize, float drop) {
        float y = height(seaLevel, drop);
        float lo = SandboxParams.worldMinBlock(boardSize);
        float hi = SandboxParams.worldMaxBlock(boardSize);
        // 四条边互不相交：南北两条横跨整个外框、东西两条只填棋盘两侧那段。
        // 顺序：北（z: lo..0）、南（z: size..hi）、西（x: lo..0, z: 0..size）、东（x: size..hi, z: 0..size）。
        float[][] faces = {
                {lo, lo, hi, 0.0f},
                {lo, boardSize, hi, hi},
                {lo, 0.0f, 0.0f, boardSize},
                {boardSize, 0.0f, hi, boardSize}
        };
        float[] positions = new float[QUAD_COUNT * 12];
        int[] colors = new int[QUAD_COUNT * 4];
        int[] quadVerts = new int[QUAD_COUNT * 4];
        float[] cellCenters = new float[QUAD_COUNT * 8];
        float[] cellHashes = new float[QUAD_COUNT * 4];
        int color = VoxelFarColors.packed(VoxelFarColors.water());
        for (int q = 0; q < QUAD_COUNT; q++) {
            float[] face = faces[q];
            System.arraycopy(VoxelTerrainMap.topFace(face[0], y, face[1], face[2], face[3]),
                    0, positions, q * 12, 12);
            for (int v = 0; v < 4; v++) {
                colors[q * 4 + v] = color;
                quadVerts[q * 4 + v] = q * 4 + v;
                cellCenters[q * 8 + v * 2] = 0.0f;
                cellCenters[q * 8 + v * 2 + 1] = 0.0f;
                // 格心给 0、伪随机给 -1：着色器看到负数就既不啃也不下压（海面永远是实心一整块）。
                cellHashes[q * 4 + v] = -1.0f;
            }
        }
        return new FarGeometry(positions, colors, quadVerts, cellCenters, cellHashes);
    }

    /** 回字形的四边形条数（北南东西各一）。 */
    public static final int QUAD_COUNT = 4;
}
