package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.joml.Matrix4f;
import org.junit.jupiter.api.Test;

/**
 * G114-7：拖拽平移的纯数学。
 *
 * <p>核心是 Item 64 的那个坑：旁观者飞行时活 fov 是 77°（原版把配置的 70° 乘 1.1），
 * 拿配置值算「一格像素多少世界」会让 200 px 只走 176 px，差 1.14 倍。所以这里钉死
 * ①m11 反解出来的比例正好等于标准透视矩阵的比例；②77° 与 70° 的比例比是 1.14；
 * ③正俯正交段 1:1；④yaw 旋转符合「抓住地面拖」（内容跟手）。</p>
 */
class CameraDragMathTest {

    private static final double SCREEN_HEIGHT = 1080.0;
    private static final double EPS = 1.0E-9;

    /** 标准透视矩阵的 m11（和 GameRenderer 用的一样：{@code perspective(fov, aspect, near, far)}）。 */
    private static double m11(double fovYDegrees, double aspect) {
        return new Matrix4f().perspective((float) Math.toRadians(fovYDegrees), (float) aspect,
                0.05f, 4096.0f).m11();
    }

    // ------------------------------------------------------------------ 比例

    @Test
    void 正交段m11反解等于半高比例() {
        // 正交矩阵是 m11 = 1/halfHeight（ProjectionMorph.ortho），反解回来正好是 2·halfHeight/屏幕高
        double halfHeight = 100.0;
        double fromM11 = CameraDragMath.worldPerPixelFromM11(1.0 / halfHeight, SCREEN_HEIGHT);
        assertEquals(CameraDragMath.worldPerPixel(halfHeight, SCREEN_HEIGHT), fromM11, 1.0E-12);
        // 正交矩阵本身也验一遍（和 GameRendererMixin 用的是同一个构造）
        float half = (float) halfHeight;
        float halfWidth = half * 16.0f / 9.0f;
        float m11Ortho = new Matrix4f().ortho(-halfWidth, halfWidth,
                -half, half, 0.05f, 4096.0f).m11();
        assertEquals(fromM11, CameraDragMath.worldPerPixelFromM11(m11Ortho, SCREEN_HEIGHT), 1.0E-3);
    }

    @Test
    void 透视m11反解是单位距离的比例() {
        // 透视矩阵的 m11 只含 1/tan(fov/2)，不含距离；地面上的真实比例还要乘到地面的距离。
        // 所以透视段不能直接拿 m11 当地面比例（那是 1 格处的比例），正交段才可以。
        double fov = 77.0;
        double distance = 10.0;
        double m11 = m11(fov, 16.0 / 9.0);
        double atUnitDistance = CameraDragMath.worldPerPixelFromM11(m11, SCREEN_HEIGHT);
        double onGround = CameraDragMath.worldPerPixel(
                CameraDragMath.perspectiveHalfExtent(distance, fov), SCREEN_HEIGHT);
        assertEquals(2.0 * Math.tan(Math.toRadians(fov) * 0.5) / SCREEN_HEIGHT, atUnitDistance, 1.0E-9);
        assertEquals(distance, onGround / atUnitDistance, 1.0E-6);
    }

    @Test
    void 活fov是77不是配置的70() {
        double distance = 10.0;
        double at77 = CameraDragMath.worldPerPixel(
                CameraDragMath.perspectiveHalfExtent(distance, 77.0), SCREEN_HEIGHT);
        double at70 = CameraDragMath.worldPerPixel(
                CameraDragMath.perspectiveHalfExtent(distance, 70.0), SCREEN_HEIGHT);
        // 77° 视锥更宽 ⇒ 一格像素跨的世界更多 ⇒ 拖同样的像素走得更远。
        // 精确比值是 tan(38.5°)/tan(35°) ≈ 1.136（Item 64 记的 1.14 是 fov 直接相除的近似）
        assertEquals(1.136, at77 / at70, 0.001);
        // 按 70° 算，200 px 只走到真值的 88%：等于白丢 24 px
        assertEquals(200.0 * at70 / at77, 200.0 / 1.136, 0.3);
    }

    @Test
    void fov反解往返() {
        for (double fov : new double[]{30.0, 70.0, 77.0, 110.0}) {
            assertEquals(fov, CameraDragMath.fovYFromProjectionM11(m11(fov, 16.0 / 9.0), 70.0), 1.0E-3);
        }
    }

    @Test
    void 读不出来的投影走兜底() {
        assertTrue(Double.isNaN(CameraDragMath.worldPerPixelFromM11(0.0, SCREEN_HEIGHT)));
        assertTrue(Double.isNaN(CameraDragMath.worldPerPixelFromM11(Double.NaN, SCREEN_HEIGHT)));
        assertTrue(Double.isNaN(CameraDragMath.worldPerPixelFromM11(Double.POSITIVE_INFINITY, SCREEN_HEIGHT)));
        assertEquals(70.0, CameraDragMath.fovYFromProjectionM11(0.0, 70.0), EPS);
        assertEquals(70.0, CameraDragMath.fovYFromProjectionM11(Double.NaN, 70.0), EPS);
    }

    @Test
    void 正俯正交段一格像素一格世界() {
        // 正交 halfHeight=10、屏幕高 1080 ⇒ m11 = 1/10
        double perPixel = CameraDragMath.worldPerPixelFromM11(1.0 / 10.0, SCREEN_HEIGHT);
        assertEquals(2.0 * 10.0 / SCREEN_HEIGHT, perPixel, 1.0E-12);
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(200.0, 0.0, perPixel, 90.0, 0.0);
        // 200 像素 × 比例 = 地面位移，1:1 的「屏幕像素 → 世界」换算
        assertEquals(200.0 * perPixel, delta.dx(), 1.0E-12);
        assertEquals(0.0, delta.dz(), 1.0E-12);
    }

    @Test
    void 正交半高随高度线性() {
        // 同一 fov 下，相机越高，一格像素跨的世界越多（平面视野更大）
        double lowPerPixel = CameraDragMath.worldPerPixel(10.0, SCREEN_HEIGHT);
        double highPerPixel = CameraDragMath.worldPerPixel(100.0, SCREEN_HEIGHT);
        assertEquals(10.0, highPerPixel / lowPerPixel, 1.0E-9);
    }

    // ------------------------------------------------------------------ 平移方向

    @Test
    void 正俯yaw0横向拖相机往东挪() {
        // yaw 0 朝 +Z（南），屏幕右 = -X（西）⇒ 抓住地面往右拖，相机得往 +X 挪
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(100.0, 0.0, 1.0, 90.0, 0.0);
        assertEquals(100.0, delta.dx(), EPS);
        assertEquals(0.0, delta.dz(), EPS);
    }

    @Test
    void 正俯yaw0往下拖相机往南挪() {
        // 正俯时屏幕上方 = 朝向 = +Z ⇒ 地面往下拖，相机往 +Z 挪
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(0.0, 100.0, 1.0, 90.0, 0.0);
        assertEquals(0.0, delta.dx(), EPS);
        assertEquals(100.0, delta.dz(), EPS);
    }

    @Test
    void yaw90时横向拖沿z轴() {
        // yaw 90 朝 -X（西）；屏幕右 = forward × up = (0,-1) 即 -Z（北）
        // ⇒ 抓住地面往右拖，相机往屏幕左 = +Z 挪
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(100.0, 0.0, 1.0, 90.0, 90.0);
        assertEquals(0.0, delta.dx(), EPS);
        assertEquals(100.0, delta.dz(), 1.0E-9);
    }

    @Test
    void 横向位移与yaw无关的长度() {
        for (double yaw = 0.0; yaw < 360.0; yaw += 15.0) {
            CameraDragMath.GroundDelta delta = CameraDragMath.pan(50.0, 0.0, 0.5, 90.0, yaw);
            assertEquals(25.0, Math.hypot(delta.dx(), delta.dz()), 1.0E-9);
        }
    }

    @Test
    void 斜看时垂直方向被sinPitch放大() {
        double straight = CameraDragMath.pan(0.0, 100.0, 1.0, 90.0, 0.0).dz();
        double tilted = CameraDragMath.pan(0.0, 100.0, 1.0, 30.0, 0.0).dz();
        assertEquals(straight / Math.sin(Math.toRadians(30.0)), tilted, 1.0E-9);
    }

    @Test
    void 接近水平由minSinPitch兜住() {
        // pitch 0 时 sin=0，没有下限会得到无穷；夹到 MIN_SIN_PITCH
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(0.0, 10.0, 1.0, 0.0, 0.0);
        assertEquals(10.0 / CameraDragMath.MIN_SIN_PITCH, delta.dz(), 1.0E-9);
        assertTrue(Double.isFinite(delta.dz()));
    }

    @Test
    void 兜底重载两条分支的比例() {
        double fov = 70.0;
        double height = 20.0;
        double guiScale = 2.0;
        double screenHeightGui = SCREEN_HEIGHT / guiScale;
        double distance = CameraDragMath.focusDistance(64.0 + height, 64, 90.0);
        assertEquals(height, distance, 1.0E-9);
        // 正交分支：直接用传进来的半高
        CameraDragMath.GroundDelta ortho = CameraDragMath.pan(120.0, 0.0, guiScale,
                height, 90.0, 0.0, distance, screenHeightGui, fov, true);
        assertEquals(120.0 * 2.0 * height / SCREEN_HEIGHT, ortho.dx(), 1.0E-9);
        // 透视分支：半高 = 到焦点距离 × tan(fov/2)
        CameraDragMath.GroundDelta persp = CameraDragMath.pan(120.0, 0.0, guiScale,
                height, 90.0, 0.0, distance, screenHeightGui, fov, false);
        assertEquals(120.0 * 2.0 * height * Math.tan(Math.toRadians(fov) * 0.5) / SCREEN_HEIGHT,
                persp.dx(), 1.0E-9);
    }

    // ------------------------------------------------------------------ 手势阈值 / 坐标

    @Test
    void 短按阈值() {
        assertFalse(CameraDragMath.isDrag(0.0, 0.0));
        assertFalse(CameraDragMath.isDrag(3.0, 0.0));
        assertFalse(CameraDragMath.isDrag(2.0, 2.0)); // 斜着 2.8 px
        assertTrue(CameraDragMath.isDrag(4.0, 0.0));
        assertTrue(CameraDragMath.isDrag(3.0, 3.0));
        assertTrue(CameraDragMath.isDrag(-200.0, 0.0));
    }

    @Test
    void 窗口与gui坐标换算() {
        // 窗口 1920 宽、GUI 缩放后 640 ⇒ 3 倍
        assertEquals(100.0, CameraDragMath.windowToGui(300.0, 640.0, 1920.0), 1.0E-9);
        assertEquals(300.0, CameraDragMath.guiToWindow(100.0, 640.0, 1920.0), 1.0E-9);
        // 越界参数原样返回
        assertEquals(300.0, CameraDragMath.windowToGui(300.0, 0.0, 1920.0), 1.0E-9);
        assertEquals(100.0, CameraDragMath.guiToWindow(100.0, 640.0, 0.0), 1.0E-9);
    }
}
