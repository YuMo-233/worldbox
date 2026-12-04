package com.yumo233.worldbox.far;

/**
 * 盘外是海：一张跟着相机走的大平面，取代原来的黑虚空。
 *
 * <p>几何只有一个四边形（两个三角形），建好之后就再也不动；每帧只把模型矩阵的水平位置
 * 对齐到相机（{@link #centerFor(double)}），所以相机飞到哪儿海都在脚下、四面看不到边。
 * 不做波浪、花纹、法线明暗，一块纯色，交给像素后处理去抖色阶。
 *
 * <p>高度比 {@code seaLevel} 低半格（{@link #DROP}），棋盘内的湖面用的是
 * {@link VoxelTerrainMap#WATER_DROP 0.125} 的偏移——两者同高会闪。
 *
 * <p>纯 Java：不引用任何 {@code net.minecraft} 类型，单测与离线光栅器可以直接用。
 */
public final class OceanPlane {
    /** 海面比 seaLevel 低多少格。 */
    public static final float DROP = 0.5f;

    /**
     * 平面半边长（格）。4096×4096 的边长量级够把 2150 格的远裁剪面整个盖住，
     * 取 8192 是保险：任何机位、任何 fov 下海的边都落在远裁剪面之外。
     */
    public static final float EXTENT = 4096.0f;

    private OceanPlane() {
    }

    /** 海面 y。 */
    public static float height(int seaLevel) {
        return seaLevel - DROP;
    }

    /**
     * 相机水平位置对齐到哪：向下取整（格）。相机每帧平移一格才换一次中心，不会抖。
     */
    public static float centerFor(double camera) {
        return (float) Math.floor(camera);
    }

    /**
     * 建海面几何：一个四边形，中心在原点，边长 {@code 2 * EXTENT}。
     *
     * <p>中心放原点是为了让调用方用一个 {@code translate(centerFor(cameraX), 0, centerFor(cameraZ))}
     * 的模型矩阵把它挪到相机底下；离线光栅器则直接给棋盘中心。
     */
    public static FarGeometry build(int seaLevel) {
        return build(seaLevel, 0.0f, 0.0f);
    }

    /** 建海面几何，中心放在 (centerX, centerZ)。 */
    public static FarGeometry build(int seaLevel, float centerX, float centerZ) {
        float y = height(seaLevel);
        float x0 = centerX - EXTENT;
        float x1 = centerX + EXTENT;
        float z0 = centerZ - EXTENT;
        float z1 = centerZ + EXTENT;
        float[] positions = VoxelTerrainMap.topFace(x0, y, z0, x1, z1);
        int color = VoxelBaseColors.WATER;
        int[] colors = {color, color, color, color};
        int[] quadVerts = {0, 1, 2, 3};
        // 格心给 0、伪随机给 -1：着色器看到负数就既不啃也不下压（海面永远是实心一整块）。
        float[] cellCenters = {0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f, 0.0f};
        float[] cellHashes = {-1.0f, -1.0f, -1.0f, -1.0f};
        return new FarGeometry(positions, colors, quadVerts, cellCenters, cellHashes);
    }
}