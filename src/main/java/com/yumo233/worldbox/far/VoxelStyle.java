package com.yumo233.worldbox.far;

import com.yumo233.worldbox.sandbox.TerrainPalette;

/**
 * 体素远景的着色调色板。
 *
 * <p>顶点色一律写成 {@code 基色 × f}，基色取自原版地图取色链路（见 {@link VoxelBaseColors}），
 * f 落在 [{@value #SHADE_MIN}, {@value #SHADE_MAX}]：像素管线（sandbox_post.fsh）按颜色方向把
 * 顶点归到最近的基色，再按长度比算明暗档。一旦某个通道被 255 截断，方向就会跑偏、三档面光被压平，
 * 所以这里在夹 f 的同时保证最亮通道留有余量。
 */
public final class VoxelStyle {
    /** 与 sandbox_post.fsh 的 ShadeMin 一致。 */
    public static final float SHADE_MIN = 0.62f;
    /** 与 sandbox_post.fsh 的 ShadeMax 一致。 */
    public static final float SHADE_MAX = 1.61f;

    /** 顶面。 */
    public static final float TOP = 1.00f;
    /** 南北侧壁（±Z）。 */
    public static final float SIDE_Z = 0.82f;
    /** 东西侧壁（±X）。 */
    public static final float SIDE_X = 0.70f;
    /** 细层边界向下的侧裙。 */
    public static final float SKIRT = 0.72f;

    /** 太阳因子下界（每 16 格换一次，避免棋盘噪点）。 */
    public static final float SUN_MIN = 0.88f;
    /** 太阳因子上界。 */
    public static final float SUN_MAX = 1.12f;

    /** 树干（保留常量，树改精灵层后不再使用）。 */
    public static final float TRUNK = 0.85f;
    /** 树冠顶面。 */
    public static final float FOLIAGE_TOP = 1.00f;
    /** 树冠南北面。 */
    public static final float FOLIAGE_Z = 0.84f;
    /** 树冠东西面。 */
    public static final float FOLIAGE_X = 0.70f;

    /** 基色最亮通道允许到的值：留一格余量给四舍五入。 */
    private static final float CHANNEL_CAP = 254.0f;

    private VoxelStyle() {
    }

    /** 把 f 夹进 [0.62,1.61]，并保证 baseColor 乘完不溢出 255。 */
    public static float clampFactor(int baseColor, float factor) {
        int r = baseColor & 0xFF;
        int g = (baseColor >> 8) & 0xFF;
        int b = (baseColor >> 16) & 0xFF;
        int brightest = Math.max(r, Math.max(g, b));
        float cap = brightest <= 0 ? SHADE_MAX : Math.min(SHADE_MAX, CHANNEL_CAP / brightest);
        float clamped = Math.min(factor, cap);
        return Math.max(SHADE_MIN, clamped);
    }

    /**
     * 顶点色 = 基色 × f。
     *
     * <p>通道取整会动到颜色向量的长度，算回来的 f 可能掉出 [0.62,1.61]（雪块 220 通道 × 0.62
     * 四舍五入成 136 就只有 0.618），像素管线会把面光三档压平。所以取整后要用「长度比」回验一遍，
     * 在最亮通道上下微调一两格，挑一个落在窗口内、又最接近原 f 的写法。全确定性，无随机。
     */
    public static int color(int baseColor, float factor) {
        float f = clampFactor(baseColor, factor);
        int[] base = {baseColor & 0xFF, (baseColor >> 8) & 0xFF, (baseColor >> 16) & 0xFF};
        int brightest = 0;
        if (base[1] > base[brightest]) {
            brightest = 1;
        }
        if (base[2] > base[brightest]) {
            brightest = 2;
        }
        int[] channel = new int[3];
        for (int i = 0; i < 3; i++) {
            channel[i] = Math.min(255, Math.round(base[i] * f));
        }
        int center = channel[brightest];
        int best = pack(base, channel);
        double bestError = Double.MAX_VALUE;
        for (int delta = -2; delta <= 2; delta++) {
            int value = center + delta;
            if (value < 0 || value > 255) {
                continue;
            }
            channel[brightest] = value;
            double ratio = vectorRatio(base, channel);
            if (ratio < SHADE_MIN - 1e-6 || ratio > SHADE_MAX + 1e-6) {
                continue;
            }
            double error = Math.abs(ratio - f);
            if (error < bestError) {
                bestError = error;
                best = pack(base, channel);
            }
        }
        return best;
    }

    private static int pack(int[] base, int[] channel) {
        return TerrainPalette.pack(channel[0], channel[1], channel[2]);
    }

    private static double vectorRatio(int[] base, int[] channel) {
        return length(channel[0], channel[1], channel[2]) / length(base[0], base[1], base[2]);
    }

    private static double length(int r, int g, int b) {
        return Math.sqrt((double) r * r + (double) g * g + (double) b * b);
    }

    /** 顶点色按地形分类号取基色再乘 f（基色走运行时活动调色板，客户端可换成贴图平均色）。 */
    public static int of(int baseIndex, float factor) {
        return color(VoxelFarColors.packed(VoxelFarColors.terrain(baseIndex)), factor);
    }

    /** 顶点色按显式 0xRRGGBB 基色乘 f（群系 tint 逐格算出来的基色走这条）。 */
    public static int ofRgb(int baseRgb, float factor) {
        return color(VoxelFarColors.packed(baseRgb), factor);
    }

    /**
     * 覆盖色的顶点色：{@code 覆盖色 × f}，<b>不走</b> {@link #color} 的受光窗口夹紧。
     *
     * <p>为什么单独一条：{@link #color} 会把受光系数夹进 [0.62,1.61] 并回验长度比，目的是让
     * 普通地形色量化后落进「基色槽 ± 一档」。但覆盖色（焦黑 / 病斑）要的恰恰是<b>很暗</b>——
     * 受光系数远低于 0.62，量化后落到最暗的槽。走 {@link #color} 会被夹回 0.62、落不到暗槽。
     * 所以这里只做「乘 f、通道夹到 255」，不碰受光窗口。f 由调用方给（顶面用 {@link #TOP}×太阳）。</p>
     */
    public static int raw(int packedColor, float factor) {
        int r = Math.min(255, Math.round((packedColor & 0xFF) * factor));
        int g = Math.min(255, Math.round(((packedColor >> 8) & 0xFF) * factor));
        int b = Math.min(255, Math.round(((packedColor >> 16) & 0xFF) * factor));
        return TerrainPalette.pack(r, g, b);
    }

    /**
     * 太阳因子 s ∈ [0.88,1.12]：按 16 格一块的确定性散列取值，让大地表不至于一片死平，
     * 又不会小到一格一噪点。棋盘外/负坐标同样有定义。
     */
    public static float sun(int x, int z) {
        double h = TerrainPalette.hash01(Math.floorDiv(x, 16), Math.floorDiv(z, 16));
        return (float) (SUN_MIN + (SUN_MAX - SUN_MIN) * h);
    }
}
