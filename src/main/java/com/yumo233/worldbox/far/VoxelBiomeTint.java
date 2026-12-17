package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 远景地形的群系着色：把「方块贴图平均色」和「群系 tint」按原版草方块顶面的乘法关系还原成实际渲染色。
 *
 * <p>原版草方块顶面渲染色 = 灰度贴图（平均约 147,147,147）逐通道 × 群系草色 / 255；
 * 这里只放纯 Java 的常量与算法，不引用任何 {@code net.minecraft} 类——
 * 真正读群系色的部分在服务端的 {@code SandboxBiomeTints}，跟原版函数的对照在 GameTest 里。</p>
 */
public final class VoxelBiomeTint {
    private VoxelBiomeTint() {}

    /** 原版默认草色（{@code GrassColor.getDefaultColor()}）：#7CBD6B。 */
    public static final int DEFAULT_GRASS_TINT = 0x7CBD6B;
    /** 原版默认叶色（{@code FoliageColor.getDefaultColor()}）：#48B518。 */
    public static final int DEFAULT_FOLIAGE_TINT = 0x48B518;
    /** {@code grass_block_top} 贴图平均色（灰度 147）。 */
    public static final int GRASS_TEXTURE_AVG = 0x939393;
    /** {@code oak_leaves} 贴图平均色（灰度 144）。 */
    public static final int FOLIAGE_TEXTURE_AVG = 0x909090;

    /** 逐通道 {@code round(base * tint / 255)}，结果 0xRRGGBB。 */
    public static int shade(int baseRgb, int tintRgb) {
        int r = Math.round((((baseRgb >> 16) & 0xFF) * ((tintRgb >> 16) & 0xFF)) / 255.0f);
        int g = Math.round((((baseRgb >> 8) & 0xFF) * ((tintRgb >> 8) & 0xFF)) / 255.0f);
        int b = Math.round(((baseRgb & 0xFF) * (tintRgb & 0xFF)) / 255.0f);
        return (clamp(r) << 16) | (clamp(g) << 8) | clamp(b);
    }

    private static int clamp(int v) {
        return v < 0 ? 0 : Math.min(v, 255);
    }

    /** 给定群系草色时，草方块顶面的实际渲染色（0xRRGGBB）。 */
    public static int farGrassColor(int biomeGrassTint) {
        return shade(GRASS_TEXTURE_AVG, biomeGrassTint & 0x00FFFFFF);
    }

    /** 给定群系叶色时，树叶方块的实际渲染色（0xRRGGBB）。 */
    public static int farFoliageColor(int biomeFoliageTint) {
        return shade(FOLIAGE_TEXTURE_AVG, biomeFoliageTint & 0x00FFFFFF);
    }

    /** 默认草色下的草方块顶面渲染色（0xRRGGBB）。 */
    public static int defaultRenderedGrass() {
        return shade(GRASS_TEXTURE_AVG, DEFAULT_GRASS_TINT);
    }

    /** 默认叶色下的树叶渲染色（0xRRGGBB）。 */
    public static int defaultRenderedFoliage() {
        return shade(FOLIAGE_TEXTURE_AVG, DEFAULT_FOLIAGE_TINT);
    }

    /**
     * 一格地形的实际基色（0xRRGGBB）：草地/森林档有贴图平均色且拿到了群系 tint 时按乘法还原，
     * 其余档或没有 tint 数据时回落到活动调色板里的基色。
     */
    public static int resolveBase(int colorIndex, int biomeGrassTint, int biomeFoliageTint) {
        int base = VoxelFarColors.tintBase(colorIndex);
        if (base >= 0) {
            int tint = colorIndex == TerrainPalette.GRASS ? biomeGrassTint
                    : colorIndex == TerrainPalette.FOREST ? biomeFoliageTint : 0;
            if (tint != 0) {
                return shade(base, tint & 0x00FFFFFF);
            }
        }
        return VoxelFarColors.terrain(colorIndex);
    }
}
