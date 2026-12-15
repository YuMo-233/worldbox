package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 远景地形基色的<b>运行时活动调色板</b>。
 *
 * <p>默认值就是 {@link VoxelBaseColors} 那套手工写死的色表（历史基线，服务端/测试用它，不受影响）。
 * 客户端会把它替换成<b>从方块贴图算出来的平均色</b>（见 {@code client/far/BlockAverageColors}）：
 * 同样六个地形色 + 一个水面色，只是值不再来自写死的表，而来自真实贴图与生物群系 tint。</p>
 *
 * <p>读端（网格构建、着色器 uniform）一律走这里，不直接引用 {@link VoxelBaseColors}，
 * 这样客户端的贴图色能照常生效；服务端（GameTest、单元测试）拿不到客户端色，就用默认值。</p>
 *
 * <p>包内换色是原子的：读到的是某一个完整快照，不会出现半旧半新的一帧。</p>
 */
public final class VoxelFarColors {
    private VoxelFarColors() {}

    /** 六类地形基色（0xRRGGBB），下标与 {@link VoxelBaseColors} 的分类一致。 */
    private static volatile int[] terrain = defaultTerrain();

    /** 水面基色（0xRRGGBB）。 */
    private static volatile int water = VoxelBaseColors.rgb(VoxelBaseColors.WATER);

    private static int[] defaultTerrain() {
        return new int[] {
                VoxelBaseColors.rgb(VoxelBaseColors.SEABED),
                VoxelBaseColors.rgb(VoxelBaseColors.SAND),
                VoxelBaseColors.rgb(VoxelBaseColors.GRASS),
                VoxelBaseColors.rgb(VoxelBaseColors.FOREST),
                VoxelBaseColors.rgb(VoxelBaseColors.ROCK),
                VoxelBaseColors.rgb(VoxelBaseColors.SNOW),
        };
    }

    /** 第 {@code index} 类地形的基色（0xRRGGBB），越界返回 0。 */
    public static int terrain(int index) {
        int[] current = terrain;
        return index >= 0 && index < current.length ? current[index] : 0;
    }

    /** 水面基色（0xRRGGBB）。 */
    public static int water() {
        return water;
    }

    /** 用贴图平均色替换活动调色板；值必须是 0xRRGGBB。 */
    public static void install(int[] terrainColors, int waterColor) {
        if (terrainColors == null || terrainColors.length < TerrainPalette.COUNT) {
            return;
        }
        int[] next = new int[TerrainPalette.COUNT];
        for (int i = 0; i < TerrainPalette.COUNT; i++) {
            next[i] = terrainColors[i] & 0x00FFFFFF;
        }
        terrain = next;
        water = waterColor & 0x00FFFFFF;
    }

    /** 恢复默认色表（换资源包、重置时用）。 */
    public static void reset() {
        terrain = defaultTerrain();
        water = VoxelBaseColors.rgb(VoxelBaseColors.WATER);
    }

    /** 一套调色板的拷贝，日志/调试用。 */
    public static int[] snapshot() {
        int[] current = terrain;
        int[] copy = new int[current.length];
        System.arraycopy(current, 0, copy, 0, current.length);
        return copy;
    }

    /** 0xRRGGBB → 内部 0xAABBGGRR 字节序（和 {@link VoxelBaseColors} 的顶点色同一套）。 */
    public static int packed(int rgb) {
        int r = (rgb >> 16) & 0xFF;
        int g = (rgb >> 8) & 0xFF;
        int b = rgb & 0xFF;
        return 0xFF000000 | (b << 16) | (g << 8) | r;
    }

    /** 内部 0xAABBGGRR → 0xRRGGBB，日志/测试用。 */
    public static int rgb(int packed) {
        return ((packed & 0xFF) << 16) | (((packed >> 8) & 0xFF) << 8) | ((packed >> 16) & 0xFF);
    }
}
