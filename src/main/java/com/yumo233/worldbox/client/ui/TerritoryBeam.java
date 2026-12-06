package com.yumo233.worldbox.client.ui;

import java.util.Arrays;
import java.util.List;

import com.yumo233.worldbox.far.FarGeometry;

/**
 * 城市竖直光束（原版远景「一眼数出有几座城」的主要手段，见
 * {@code docs/reports/worldbox-visuals-research.md} §7 P1-1）。
 *
 * <p>几何极简：每座城一条竖直四边形，从城地面顶到 {@link #BEAM_HEIGHT_BLOCKS} 格高，
 * 水平方向沿相机右矢量展开，宽度 = 「屏幕像素宽 × 每像素多少格」。像素宽跟屏幕投影走，
 * 所以同一座城远近不同粗细不同，跟原版一样。</p>
 *
 * <p><strong>纯 Java</strong>：只吃 {@link ScreenProjector} 算好的屏幕投影结果，不引用任何
 * {@code net.minecraft} 类，JUnit 能直接构造三个宽度的城来测淡入（G102）。</p>
 *
 * <p>淡入规则（线性，不硬切）：城市屏幕投影宽度 {@code w} 像素时</p>
 * <pre>
 *   t     = clamp(1 - w / 96, 0, 1)          // w ≥ 96 → 0，w = 0 → 1
 *   alpha = round(255 × 0.85 × t)            // 0.85 是光束最亮时的 alpha
 * </pre>
 * <p>近景（城在屏幕上很大）看到的就是真房子，不需要光柱，所以越大越淡。</p>
 */
public final class TerritoryBeam {

    /** 光束从城地面往上多高（格）。 */
    public static final int BEAM_HEIGHT_BLOCKS = 64;
    /** 城市屏幕投影宽度到这个值（屏幕像素）光束完全淡出。 */
    public static final double FADE_OUT_SCREEN_WIDTH = 96.0;
    /** 光束宽度下限（屏幕像素）：再细就看不见了。 */
    public static final int MIN_WIDTH_PX = 2;
    /** 光束宽度 = 城市屏幕宽度 × 这个比例（屏幕像素）。 */
    public static final float WIDTH_SCREEN_RATIO = 0.5F;
    /** 光束最亮时的 alpha（0.85 → 217），淡出时按比例往下掉。 */
    public static final float MAX_ALPHA = 0.85F;
    /** 王国色与白混合的比例：跟着王国色走，不写死白色，免得和领土填充打架。 */
    public static final float WHITE_MIX = 0.40F;
    /** 城数超过它就整体关光束（防 OOM；和 fill 的 32 是两回事，光束本来就给远景用）。 */
    public static final int MAX_CITIES = 64;

    private TerritoryBeam() {
    }

    /**
     * 一座城的光束输入。
     *
     * @param cityId              城 id（调试 / 单测认城用）
     * @param x                   城中心世界 x（方块）
     * @param z                   城中心世界 z
     * @param groundY             城地面高度（方块）
     * @param screenWidthPx       城在屏幕上的投影宽度（屏幕像素）
     * @param worldPerScreenPixel 该城所在深度上「一个屏幕像素 = 多少格」
     * @param colorArgb           所属王国色（{@code 0xAARRGGBB}，alpha 会被忽略）
     */
    public record CityBeam(int cityId, double x, double z, double groundY,
                           double screenWidthPx, double worldPerScreenPixel, int colorArgb) {
    }

    /** 城数超限：整层光束关掉（日志归调用方写，纯 Java 类不碰日志框架）。 */
    public static boolean disabledByCityCount(int cityCount) {
        return cityCount > MAX_CITIES;
    }

    /** 光束宽度（屏幕像素）：{@code max(2, round(城市屏幕宽度 × 0.5))}。 */
    public static int widthPixels(double cityScreenWidthPx) {
        return Math.max(MIN_WIDTH_PX, (int) Math.round(cityScreenWidthPx * WIDTH_SCREEN_RATIO));
    }

    /** 淡入 alpha（0..217）：城市屏幕宽度 0 → 最亮，≥ {@link #FADE_OUT_SCREEN_WIDTH} → 0。 */
    public static int fadeAlpha(double cityScreenWidthPx) {
        double t = 1.0 - Math.max(0.0, cityScreenWidthPx) / FADE_OUT_SCREEN_WIDTH;
        t = Math.max(0.0, Math.min(1.0, t));
        return (int) Math.round(255.0 * MAX_ALPHA * t);
    }

    /** 光束色：王国色与白按 {@link #WHITE_MIX} 混（提亮），返回 {@code 0xAARRGGBB}。 */
    public static int beamColor(int polityArgb) {
        int red = mixWhite((polityArgb >> 16) & 0xFF);
        int green = mixWhite((polityArgb >> 8) & 0xFF);
        int blue = mixWhite(polityArgb & 0xFF);
        return 0xFF000000 | (red << 16) | (green << 8) | blue;
    }

    private static int mixWhite(int channel) {
        float mixed = channel * (1.0F - WHITE_MIX) + 255.0F * WHITE_MIX;
        return Math.max(0, Math.min(255, Math.round(mixed)));
    }

    /**
     * 出几何。
     *
     * @param cities       各城输入（可以包含淡出到 0 的城，会被跳过）
     * @param orthographic 正交相机（正俯视）：光束在正俯视下退化成一条竖直细线，直接不画
     * @param rightX       相机右矢量在水平面上的 x 分量（未归一化也行）
     * @param rightZ       相机右矢量在水平面上的 z 分量
     */
    public static FarGeometry build(List<CityBeam> cities, boolean orthographic, double rightX, double rightZ) {
        if (orthographic || cities.isEmpty() || disabledByCityCount(cities.size())) {
            return empty();
        }
        double rx = rightX;
        double rz = rightZ;
        double length = Math.hypot(rx, rz);
        if (!(length > 1.0E-6)) {
            // 相机正俯视时 look × up 的水平分量会退化，随便给个方向，反正这个分支只在
            // 非正交时走到（正交已经在上面返回空几何了）
            rx = 1.0;
            rz = 0.0;
        } else {
            rx /= length;
            rz /= length;
        }

        int capacity = cities.size();
        float[] positions = new float[capacity * 12];
        int[] colors = new int[capacity * 4];
        int[] quadVerts = new int[capacity * 4];
        int quads = 0;
        for (CityBeam city : cities) {
            int alpha = fadeAlpha(city.screenWidthPx());
            if (alpha <= 0) {
                continue;
            }
            double worldWidth = widthPixels(city.screenWidthPx()) * city.worldPerScreenPixel();
            double half = Math.max(worldWidth * 0.5, 1.0E-3);
            float x0 = (float) (city.x() - rx * half);
            float z0 = (float) (city.z() - rz * half);
            float x1 = (float) (city.x() + rx * half);
            float z1 = (float) (city.z() + rz * half);
            float bottom = (float) city.groundY() + TerritoryClaim.LIFT;
            float top = bottom + BEAM_HEIGHT_BLOCKS;
            int color = TerritoryClaim.packColor(beamColor(city.colorArgb()), alpha);

            int base = quads * 4;
            // 俯视逆时针：左下、右下、右上、左上
            putVertex(positions, base, x0, bottom, z0);
            putVertex(positions, base + 1, x1, bottom, z1);
            putVertex(positions, base + 2, x1, top, z1);
            putVertex(positions, base + 3, x0, top, z0);
            colors[base] = color;
            colors[base + 1] = color;
            colors[base + 2] = color;
            colors[base + 3] = color;
            quadVerts[base] = base;
            quadVerts[base + 1] = base + 1;
            quadVerts[base + 2] = base + 2;
            quadVerts[base + 3] = base + 3;
            quads++;
        }
        if (quads == 0) {
            return empty();
        }
        int vertexCount = quads * 4;
        return new FarGeometry(Arrays.copyOf(positions, vertexCount * 3),
                Arrays.copyOf(colors, vertexCount),
                Arrays.copyOf(quadVerts, vertexCount));
    }

    /** 默认右矢量 {@code (+1, 0)}：单测 / 正对视角用。 */
    public static FarGeometry build(List<CityBeam> cities, boolean orthographic) {
        return build(cities, orthographic, 1.0, 0.0);
    }

    /**
     * 由相机与城的几何算出这座城的光束输入（含屏幕投影宽度与每像素格数）。
     *
     * <p>屏幕宽度 = 城的可见直径 ÷ 该深度的每像素格数：</p>
     * <ul>
     *   <li>透视：每像素 {@code 2·depth·tan(fovY/2) / 屏幕高}</li>
     *   <li>正交：每像素 {@code 2·orthoHalfHeight / 屏幕高}</li>
     * </ul>
     *
     * @return 城在相机背后（投影不出）时返回 {@code null}
     */
    public static CityBeam cityBeam(ScreenProjector.Camera camera, int cityId, double x, double z,
                                    double groundY, double worldRadius, int colorArgb) {
        ScreenProjector.Projected projected = ScreenProjector.project(camera, x, groundY, z);
        if (projected == null) {
            return null;
        }
        double perPixel = worldPerScreenPixel(camera, projected.depth());
        if (!(perPixel > 0.0)) {
            return null;
        }
        double screenWidthPx = 2.0 * Math.max(0.0, worldRadius) / perPixel;
        return new CityBeam(cityId, x, z, groundY, screenWidthPx, perPixel, colorArgb);
    }

    /** 该深度上「一个屏幕像素 = 多少格」。屏幕高为 0 时返回 0（调用方跳过）。 */
    public static double worldPerScreenPixel(ScreenProjector.Camera camera, double depth) {
        int screenHeight = camera.screenHeight();
        if (screenHeight <= 0) {
            return 0.0;
        }
        double worldHeight = camera.orthographic()
                ? 2.0 * camera.orthoHalfHeight()
                : 2.0 * depth * Math.tan(Math.toRadians(camera.fovYDegrees()) * 0.5);
        return worldHeight / screenHeight;
    }

    private static void putVertex(float[] positions, int index, float x, float y, float z) {
        positions[index * 3] = x;
        positions[index * 3 + 1] = y;
        positions[index * 3 + 2] = z;
    }

    private static FarGeometry empty() {
        return new FarGeometry(new float[0], new int[0], new int[0]);
    }
}