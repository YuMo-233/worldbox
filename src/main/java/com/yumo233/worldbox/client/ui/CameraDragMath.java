package com.yumo233.worldbox.client.ui;

/**
 * 拖拽平移的纯数学：屏幕像素 → 地面（XZ）位移。
 *
 * <p>不引用任何 {@code net.minecraft} 类，JUnit 直接喂数字。</p>
 *
 * <p>一个屏幕像素对应多少世界单位：俯视正交段是 {@code 2·halfHeight / 屏幕高像素}；
 * 透视段是 {@code 2·距离·tan(fovY/2) / 屏幕高像素}。正交段的 {@code m11 = 1/halfHeight}，
 * 反解出来正好是前者（{@link #worldPerPixelFromM11}），所以平移取
 * {@link ProjectionMorph#viewHalfHeight} 的活半高就与屏幕 1:1；透视段 m11 只等于
 * 「距离 1 时」的比例，需要另乘距离，故平移只在俯瞰段（且正俯）里成立，
 * 渐变那 300 ms 内按正交近似。都不读配置 fov——旁观者飞行的活 fov 是 77°，配置写 70°，
 * 用配置值会让拖 200 px 只走 176 px（Item 64）。</p>
 */
public final class CameraDragMath {

    /** 短按阈值：总位移小于这个数算「点击」而不是「拖拽」（沿用 Item 64 的 4 px）。 */
    public static final double CLICK_PIXEL_THRESHOLD = 4.0;

    /** 俯仰接近水平时垂直方向的换算会炸到无穷，用这个下限兜住（约 11.5°）。 */
    public static final double MIN_SIN_PITCH = 0.2;

    /** 一次平移的地面位移（XZ，格）+ 当时用的「一格像素」比例。 */
    public record GroundDelta(double dx, double dz, double worldPerPixel) {
    }

    private CameraDragMath() {
    }

    // ------------------------------------------------------------------ 比例换算

    /**
     * 一屏幕像素多少世界单位（画面正中、垂直方向）。
     *
     * @param halfExtent        画面半高对应的世界距离（透视 {@link #perspectiveHalfExtent}，
     *                          正交就是视野半高）
     * @param screenHeightPixels 屏幕高（真实像素 = GUI 缩放后高 × GUI scale）
     */
    public static double worldPerPixel(double halfExtent, double screenHeightPixels) {
        return 2.0 * Math.max(0.0, halfExtent) / Math.max(1.0, screenHeightPixels);
    }

    /** 透视段：画面半高对应的世界距离 = 到焦点的距离 × tan(fovY/2)。 */
    public static double perspectiveHalfExtent(double distanceToFocus, double fovYDegrees) {
        double fov = clamp(fovYDegrees, 1.0, 179.0);
        return Math.max(0.0, distanceToFocus) * Math.tan(Math.toRadians(fov) * 0.5);
    }

    /**
     * 从活投影矩阵的 {@code m11} 反解「一格像素多少世界单位」。
     *
     * <p>透视：{@code m11 = 1/tan(fovY/2)}；正交：{@code m11 = 1/halfHeight}。
     * 两边都是 {@code 一像素 = 2 / (|m11| · 屏幕高像素)}，所以不用管当前是哪一段。</p>
     *
     * @return 读不出来（0 / NaN / 无穷）时返回 {@link Double#NaN}，调用方走兜底
     */
    public static double worldPerPixelFromM11(double m11, double screenHeightPixels) {
        if (!Double.isFinite(m11) || Math.abs(m11) < 1.0E-9) {
            return Double.NaN;
        }
        return 2.0 / (Math.abs(m11) * Math.max(1.0, screenHeightPixels));
    }

    /** 透视投影矩阵 {@code m11} → 垂直 fov（度）；读不出来时返回 {@code fallback}。 */
    public static double fovYFromProjectionM11(double m11, double fallbackDegrees) {
        if (!Double.isFinite(m11) || m11 <= 1.0E-6) {
            return fallbackDegrees;
        }
        double degrees = 2.0 * Math.toDegrees(Math.atan(1.0 / m11));
        return degrees >= 1.0 && degrees <= 179.0 ? degrees : fallbackDegrees;
    }

    /** 相机到「焦点」的距离：正俯时就是离海平面的高度，越平越远。 */
    public static double focusDistance(double cameraY, int seaLevel, double pitchDegrees) {
        double sinPitch = Math.max(MIN_SIN_PITCH, Math.abs(Math.sin(Math.toRadians(clamp(pitchDegrees, -90.0, 90.0)))));
        return Math.max(0.0, cameraY - seaLevel) / sinPitch;
    }

    // ------------------------------------------------------------------ 平移本身

    /**
     * 像素位移 → 地面位移。
     *
     * <p>约定：{@code dyPixels > 0} 是鼠标往下拖。水平方向按 yaw 旋转到世界；垂直方向
     * 除以 {@code sinPitch}：俯仰越平，屏幕上挪一格在地面上跨得越远（正交正俯时 = 1）。</p>
     */
    public static GroundDelta pan(double dxPixels, double dyPixels, double worldPerPixel,
                                  double pitchDegrees, double yawDegrees) {
        double perPixel = worldPerPixel;
        double sinPitch = Math.max(MIN_SIN_PITCH, Math.abs(Math.sin(Math.toRadians(pitchDegrees))));
        double verticalPerPixel = perPixel / sinPitch;
        double yaw = Math.toRadians(yawDegrees);
        double cosYaw = Math.cos(yaw);
        double sinYaw = Math.sin(yaw);
        double dx = dxPixels * perPixel * cosYaw - dyPixels * verticalPerPixel * sinYaw;
        double dz = dxPixels * perPixel * sinYaw + dyPixels * verticalPerPixel * cosYaw;
        return new GroundDelta(dx, dz, perPixel);
    }

    /**
     * 透视近似版：给兜底路径（读不到投影矩阵时）用，比例自己算。
     *
     * @param distanceToFocus 相机到地面焦点的距离（{@link #focusDistance}）
     */
    public static GroundDelta pan(double dxPixels, double dyPixels, double guiScale,
                                  double halfHeight, double pitchDegrees, double yawDegrees,
                                  double distanceToFocus, double screenHeightGui,
                                  double fovYDegrees, boolean ortho) {
        double screenHeightPixels = Math.max(1.0, screenHeightGui) * Math.max(1.0E-6, guiScale);
        double halfExtent = ortho
                ? Math.max(1.0E-3, halfHeight)
                : perspectiveHalfExtent(distanceToFocus, fovYDegrees);
        return pan(dxPixels, dyPixels, worldPerPixel(halfExtent, screenHeightPixels),
                pitchDegrees, yawDegrees);
    }

    // ------------------------------------------------------------------ 手势判定 / 坐标换算

    /** 按总位移判「这一下算不算拖拽」（4 px 阈值）。 */
    public static boolean isDrag(double dxPixels, double dyPixels) {
        return Math.hypot(dxPixels, dyPixels) >= CLICK_PIXEL_THRESHOLD;
    }

    /** 窗口像素 → GUI 坐标（点选要的是 GUI 坐标）。 */
    public static double windowToGui(double windowPixels, double guiScaledPixels, double screenPixels) {
        if (guiScaledPixels <= 0.0 || screenPixels <= 0.0) {
            return windowPixels;
        }
        return windowPixels * guiScaledPixels / screenPixels;
    }

    /** GUI 坐标 → 窗口像素（模拟手势要的是窗口像素）。 */
    public static double guiToWindow(double guiPixels, double guiScaledPixels, double screenPixels) {
        if (guiScaledPixels <= 0.0 || screenPixels <= 0.0) {
            return guiPixels;
        }
        return guiPixels * screenPixels / guiScaledPixels;
    }

    private static double clamp(double value, double min, double max) {
        return Math.max(min, Math.min(max, value));
    }
}
