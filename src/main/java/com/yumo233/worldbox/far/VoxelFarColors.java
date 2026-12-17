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
 * <p>地形六色与水面一起装在一个不可变 {@link Palette} 里换：读到的是某一个完整快照，
 * 不会出现半旧半新的一帧。每次换色 {@link #generation()} 加一，网格构建 / 着色器 uniform
 * 以此判断自己手里的色是不是旧代（旧代的结果直接丢掉重建，见 {@code FarTerrainClient}）。</p>
 */
public final class VoxelFarColors {
    private VoxelFarColors() {}

    /** 一代完整调色板：地形六色（0xRRGGBB）+ 水面基色（0xRRGGBB），一经发布不再改。 */
    private static final class Palette {
        final int[] terrain;
        final int water;
        /** GRASS/FOREST 档的贴图平均色（0xRRGGBB），其余档 -1；没有贴图色时整组为 null。 */
        final int[] tintBase;

        Palette(int[] terrain, int water) {
            this(terrain, water, null);
        }

        Palette(int[] terrain, int water, int[] tintBase) {
            this.terrain = terrain;
            this.water = water;
            this.tintBase = tintBase;
        }
    }

    private static Palette defaultPalette() {
        return new Palette(defaultTerrain(), VoxelBaseColors.rgb(VoxelBaseColors.WATER));
    }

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

    private static volatile Palette active = defaultPalette();

    /** 换色代数：install / reset 成功一次加一。 */
    private static volatile int generation = 0;

    /** 第 {@code index} 类地形的基色（0xRRGGBB），越界返回 0。 */
    public static int terrain(int index) {
        int[] current = active.terrain;
        return index >= 0 && index < current.length ? current[index] : 0;
    }

    /** 水面基色（0xRRGGBB）。 */
    public static int water() {
        return active.water;
    }

    /**
     * 第 {@code index} 类地形用来乘群系 tint 的贴图平均色（0xRRGGBB）；
     * 非草地/森林档或还在默认色表时返回 -1。
     */
    public static int tintBase(int index) {
        int[] bases = active.tintBase;
        if (bases == null || index < 0 || index >= bases.length) {
            return -1;
        }
        return bases[index];
    }

    /** 用贴图平均色替换活动调色板；值必须是 0xRRGGBB。 */
    public static void install(int[] terrainColors, int waterColor) {
        install(terrainColors, waterColor, -1, -1);
    }

    /**
     * 同上，另外带上草地/森林的贴图平均色（0xRRGGBB，<0 表示这一档不走群系 tint）。
     */
    public static void install(int[] terrainColors, int waterColor, int grassTintBase, int forestTintBase) {
        if (terrainColors == null || terrainColors.length < TerrainPalette.COUNT) {
            return;
        }
        int[] next = new int[TerrainPalette.COUNT];
        for (int i = 0; i < TerrainPalette.COUNT; i++) {
            next[i] = terrainColors[i] & 0x00FFFFFF;
        }
        int[] bases = new int[TerrainPalette.COUNT];
        java.util.Arrays.fill(bases, -1);
        bases[TerrainPalette.GRASS] = grassTintBase >= 0 ? grassTintBase & 0x00FFFFFF : -1;
        bases[TerrainPalette.FOREST] = forestTintBase >= 0 ? forestTintBase & 0x00FFFFFF : -1;
        active = new Palette(next, waterColor & 0x00FFFFFF, bases);
        generation++;
    }

    /** 恢复默认色表（换资源包、重置时用）。 */
    public static void reset() {
        active = defaultPalette();
        generation++;
    }

    /** 当前活动调色板的代数：每次 install / reset 加一。 */
    public static int generation() {
        return generation;
    }

    /** 一套调色板的拷贝，日志/调试用。 */
    public static int[] snapshot() {
        int[] current = active.terrain;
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
