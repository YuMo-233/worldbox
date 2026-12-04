package com.yumo233.worldbox.far;

/**
 * 体素远景的基色表：原版地图取色链路（{@code BlockState#getMapColor} → {@code MapColor}
 * → {@code MapColor.Brightness.NORMAL} → {@code MapColor#calculateRGBColor}）的结果。
 *
 * <p>为什么不直接调 {@code MapColor}：这份表要给纯 Java 的单元测试用（测试跑不起来 Minecraft
 * 的类），所以在这里写成常量；值由 {@code gametest/VoxelBaseColorGameTest} 对着活着的
 * {@code MapColor} 逐条校验，原版一改就会红。
 *
 * <p>字节序跟 {@code TerrainPalette.pack} 一致，是 {@code 0xAABBGGRR}；
 * {@code MapColor#calculateRGBColor} 返回的也正是这个序，不用交换红蓝。
 */
public final class VoxelBaseColors {
    /** 地形分类 0：海床，取黏土（原版地图上水下地面就是这个灰蓝）。 */
    public static final int SEABED = 0xFF9E908D;
    /** 地形分类 1：沙滩，取沙子。 */
    public static final int SAND = 0xFF8CC9D5;
    /** 地形分类 2：草地，取草方块顶面。 */
    public static final int GRASS = 0xFF30996D;
    /** 地形分类 3：森林，取橡树树叶。 */
    public static final int FOREST = 0xFF006A00;
    /** 地形分类 4：岩石，取石头。 */
    public static final int ROCK = 0xFF606060;
    /** 地形分类 5：雪（取冰块的地图色）。 */
    public static final int SNOW = 0xFFDC8A8A;

    /** 水面，取水方块。 */
    public static final int WATER = 0xFFDC3737;

    /** 与 {@code sandbox/TerrainPalette} 的分类号一一对应。 */
    public static final int COUNT = 6;

    private static final int[] TERRAIN = {SEABED, SAND, GRASS, FOREST, ROCK, SNOW};

    private VoxelBaseColors() {
    }

    /** 按地形分类号取基色。 */
    public static int color(int index) {
        return TERRAIN[index];
    }

    /** 打包色转 {@code 0xRRGGBB}（给着色器 uniform 用）。 */
    public static int rgb(int packed) {
        int r = packed & 0xFF;
        int g = (packed >> 8) & 0xFF;
        int b = (packed >> 16) & 0xFF;
        return (r << 16) | (g << 8) | b;
    }
}
