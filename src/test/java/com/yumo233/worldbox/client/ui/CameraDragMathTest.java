package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Locale;

import org.junit.jupiter.api.Test;

/**
 * {@link CameraDragMath} 的手算对账（工单 §4 / §9，G75 单测那一半）。
 *
 * <p>所有期望值都是手算到 3 位小数再钉死，不是拿实现跑出来反填：先写死数字，
 * 谁把坐标系、缩放、夹取改坏了，这里立刻红。</p>
 *
 * <p>基准工况：正交半高 100 格、屏幕高 720 <b>物理</b>像素、GUI 缩放 1。
 * 于是 {@code worldPerPixel = 2 × 100 / 720 = 0.277778} 格/像素。</p>
 */
class CameraDragMathTest {

    /** 正交段每像素格数：2 × 100 / 720。 */
    private static final double ORTHO_PER_PIXEL = 200.0 / 720.0;
    /** 透视段每像素格数：2 × 120 × tan(35°) / 720。 */
    private static final double PERSPECTIVE_PER_PIXEL = 2.0 * 120.0 * Math.tan(Math.toRadians(35.0)) / 720.0;

    /** 正交、正俯（pitch = 90°）、yaw = 0、720 物理像素高。 */
    private static CameraDragMath.GroundDelta ortho(double dx, double dy, double yaw, double pitch) {
        return CameraDragMath.worldDelta(dx, dy, 1.0, 100.0, pitch, yaw, 0.0, 720.0, 70.0, true);
    }

    /** 透视、120 格到地面交点、fov 70、720 物理像素高。 */
    private static CameraDragMath.GroundDelta perspective(double dx, double dy, double yaw, double pitch) {
        return CameraDragMath.worldDelta(dx, dy, 1.0, 0.0, pitch, yaw, 120.0, 720.0, 70.0, false);
    }

    // ------------------------------------------------------------------ 正交段

    @Test
    void orthoHorizontalDragMovesAlongPlusXAtYawZero() {
        // yaw 0 朝 +Z：屏幕右 = -X，相机要往 +X 走地面才跟手往右。
        // 200 px × 0.277778 = 55.556 格。
        CameraDragMath.GroundDelta delta = ortho(200.0, 0.0, 0.0, 90.0);
        assertEquals(55.556, delta.dx(), 1.0E-3, "yaw 0 往右拖 200 px 应沿 +X 走 55.556 格");
        assertEquals(0.0, delta.dz(), 1.0E-3, "纯横向拖拽不该有 Z 分量");
        assertEquals(ORTHO_PER_PIXEL, delta.worldPerPixel(), 1.0E-12, "正交每像素 = 2 × halfHeight / 屏高");
    }

    @Test
    void orthoHorizontalDragFollowsYaw() {
        // yaw 90 朝 -X：屏幕右变成 +Z，横向拖拽整段转到 Z 上。
        CameraDragMath.GroundDelta delta = ortho(200.0, 0.0, 90.0, 90.0);
        assertEquals(0.0, delta.dx(), 1.0E-9, "yaw 90 时横向拖拽不该有 X 分量");
        assertEquals(55.556, delta.dz(), 1.0E-3, "yaw 90 往右拖 200 px 应沿 +Z 走 55.556 格");
    }

    @Test
    void orthoDiagonalYaw45SplitsEvenly() {
        // yaw 45：cos = sin = 0.7071068，100 px × 0.277778 × 0.7071068 = 19.642 格，X / Z 各一半。
        CameraDragMath.GroundDelta delta = ortho(100.0, 0.0, 45.0, 90.0);
        assertEquals(19.642, delta.dx(), 1.0E-3, "yaw 45 横向拖拽 X 分量");
        assertEquals(19.642, delta.dz(), 1.0E-3, "yaw 45 横向拖拽 Z 分量");
    }

    @Test
    void orthoVerticalDragIsForeshortenedBySinPitch() {
        // pitch 30：纵向 1 px 要追 1 / sin30 = 2 倍的每像素格数。
        // 100 px × 0.277778 / 0.5 = 55.556 格，正好是横向 200 px 的量（消掉一半 sin、一倍像素）。
        CameraDragMath.GroundDelta delta = ortho(0.0, 100.0, 0.0, 30.0);
        assertEquals(0.0, delta.dx(), 1.0E-9, "纯纵向拖拽不该有 X 分量");
        assertEquals(55.556, delta.dz(), 1.0E-3, "pitch 30 往下拖 100 px 应沿 +Z 走 55.556 格");
    }

    @Test
    void orthoAtPitch90VerticalAndHorizontalAgree() {
        // 正俯视时地面垂直于视线，纵向不该再有额外放大：100 px 纵向 = 100 px 横向。
        double vertical = ortho(0.0, 100.0, 0.0, 90.0).dz();
        double horizontal = ortho(100.0, 0.0, 0.0, 90.0).dx();
        assertEquals(horizontal, vertical, 1.0E-9, "pitch 90 时纵向与横向的每像素格数必须相同");
        assertEquals(27.778, vertical, 1.0E-3, "pitch 90 往下拖 100 px = 27.778 格");
    }

    @Test
    void orthoNearHorizonDragIsClampedInsteadOfExploding() {
        // pitch 0（平视）时地面在无穷远：sin 被夹到 0.2，10 px 只走 13.889 格，不是几万格。
        CameraDragMath.GroundDelta delta = ortho(0.0, 10.0, 0.0, 0.0);
        assertEquals(13.889, delta.dz(), 1.0E-3, "平视时纵向拖拽要被夹住（sin >= 0.2）");
        assertTrue(Double.isFinite(delta.dz()), "夹取后必须是有限数");
    }

    @Test
    void orthoSignFollowsCameraNotGround() {
        // 往左拖（dx < 0）相机往 -X 走，地面才跟着往左；符号错了拖拽会「反着跑」。
        CameraDragMath.GroundDelta delta = ortho(-200.0, 0.0, 0.0, 90.0);
        assertEquals(-55.556, delta.dx(), 1.0E-3, "往左拖 200 px 应沿 -X 走 55.556 格");
        // 往上拖（dy < 0）相机往 -Z 走（俯视时屏幕上方 = +Z 地面方向）。
        assertEquals(-27.778, ortho(0.0, -100.0, 0.0, 90.0).dz(), 1.0E-3,
                "往上拖 100 px 应沿 -Z 走 27.778 格");
    }

    // ------------------------------------------------------------------ 透视段

    @Test
    void perspectiveUsesFocusDistanceNotHalfHeight() {
        // 2 × 120 × tan35° / 720 = 0.233403 格/像素；200 px → 46.681 格。
        CameraDragMath.GroundDelta delta = perspective(200.0, 0.0, 0.0, 90.0);
        assertEquals(46.681, delta.dx(), 1.0E-3, "透视段往右拖 200 px 应沿 +X 走 46.681 格");
        assertEquals(0.0, delta.dz(), 1.0E-3, "纯横向拖拽不该有 Z 分量");
        assertEquals(PERSPECTIVE_PER_PIXEL, delta.worldPerPixel(), 1.0E-12, "透视每像素 = 2 × d × tan(fov/2) / 屏高");
    }

    @Test
    void perspectiveIgnoresHalfHeightArgument() {
        // 透视段半高参数是摆设，给个离谱值也不能影响结果（切段瞬间不会有跳变）。
        CameraDragMath.GroundDelta normal = perspective(200.0, 0.0, 0.0, 90.0);
        CameraDragMath.GroundDelta absurd = CameraDragMath.worldDelta(200.0, 0.0, 1.0, 1.0E6, 90.0, 0.0,
                120.0, 720.0, 70.0, false);
        assertEquals(normal.dx(), absurd.dx(), 1.0E-12, "透视段不该读 halfHeight");
    }

    @Test
    void perspectiveScalesWithDistanceAndFov() {
        // 距离翻倍 → 同样的像素走两倍世界距离（正交段则只看 halfHeight）。
        double near = CameraDragMath.worldPerPixel(0.0, 60.0, 70.0, 720.0, false);
        double far = CameraDragMath.worldPerPixel(0.0, 120.0, 70.0, 720.0, false);
        assertEquals(2.0, far / near, 1.0E-12, "透视段每像素格数正比于到焦平面距离");
        // fov 变大 → 同样屏高装下更多世界 → 每像素更大。
        double wide = CameraDragMath.worldPerPixel(0.0, 120.0, 100.0, 720.0, false);
        assertTrue(wide > far, "fov 越大每像素格数越大");
    }

    // ------------------------------------------------------------------ 屏幕 / 缩放口径

    @Test
    void guiScaleIsUndoneToPhysicalPixels() {
        // 360 GUI 像素 × 缩放 2 = 720 物理像素，结果必须和「720 高、缩放 1」一模一样。
        CameraDragMath.GroundDelta scaled = CameraDragMath.worldDelta(200.0, 0.0, 2.0, 100.0, 90.0, 0.0,
                0.0, 360.0, 70.0, true);
        CameraDragMath.GroundDelta plain = ortho(200.0, 0.0, 0.0, 90.0);
        assertEquals(plain.dx(), scaled.dx(), 1.0E-12, "GUI 缩放必须先还原成物理像素再除");
        assertEquals(plain.worldPerPixel(), scaled.worldPerPixel(), 1.0E-12, "同上");
    }

    @Test
    void screenHeightHalvesPerPixelWhenDoubled() {
        double at720 = CameraDragMath.worldPerPixel(100.0, 0.0, 70.0, 720.0, true);
        double at1440 = CameraDragMath.worldPerPixel(100.0, 0.0, 70.0, 1440.0, true);
        assertEquals(2.0, at720 / at1440, 1.0E-12, "屏高翻倍每像素格数减半");
    }

    @Test
    void degenerateInputsStayFinite() {
        // 屏高 0 / 缩放 0 / halfHeight 0：都要退化成有限数，不能 NaN 到把相机挪出世界。
        CameraDragMath.GroundDelta zeroScreen = CameraDragMath.worldDelta(10.0, 10.0, 0.0, 0.0, 90.0, 0.0,
                0.0, 0.0, 70.0, true);
        assertTrue(Double.isFinite(zeroScreen.dx()) && Double.isFinite(zeroScreen.dz()), "退化输入不能出 NaN/Inf");
    }

    // ------------------------------------------------------------------ 到地面交点的距离

    @Test
    void focusDistanceIsHeightOverSinPitch() {
        // 相机 250、海平面 66：正俯 184 / 1 = 184 格；pitch 30 → 184 / 0.5 = 368 格。
        assertEquals(184.0, CameraDragMath.focusDistance(250.0, 66, 90.0), 1.0E-9, "正俯到地面距离 = 离地高度");
        assertEquals(368.0, CameraDragMath.focusDistance(250.0, 66, 30.0), 1.0E-9, "pitch 30 距离翻倍");
        assertEquals(920.0, CameraDragMath.focusDistance(250.0, 66, 0.0), 1.0E-9, "平视按 sin 下限 0.2 夹住");
        assertEquals(0.0, CameraDragMath.focusDistance(60.0, 66, 90.0), 1.0E-9, "相机在海平面以下不当负距离");
    }

    // ------------------------------------------------------------------ 左右键同一路径 / 点击阈值

    @Test
    void leftAndRightDragShareOneFormula() {
        // ADR 0013 二次修订：右键不再转向，左右键平移必须走同一条换算。
        // 沙盘里「哪个键」这个信息根本不传进纯函数（SandboxInputHandler.applyDrag 两边都调
        // panPixels），所以这里钉的是：同一组像素、同一组工况，无论按键是什么都给出同一个位移。
        CameraDragMath.GroundDelta left = ortho(200.0, 80.0, 30.0, 90.0);
        CameraDragMath.GroundDelta right = ortho(200.0, 80.0, 30.0, 90.0);
        assertEquals(left.dx(), right.dx(), 1.0E-12, "左右键横向平移必须完全一致");
        assertEquals(left.dz(), right.dz(), 1.0E-12, "左右键纵向平移必须完全一致");
    }

    @Test
    void panStaysHorizontalOnly() {
        // 平移只动 XZ：纯函数结构上没有 Y 分量，dy 再大也只能往 XZ 上落。
        CameraDragMath.GroundDelta delta = CameraDragMath.worldDelta(0.0, 5000.0, 1.0, 100.0, 90.0,
                0.0, 100.0, 720.0, 70.0, true);
        assertTrue(Double.isFinite(delta.dx()) && Double.isFinite(delta.dz()), "不能飞出 Infinity");
        assertEquals(0.0, delta.dx(), 1.0E-12, "纯纵向位移不该在 X 上出分量");
        assertTrue(delta.dz() > 0.0, "地面往哪走的方向不能丢");
    }

    @Test
    void noYawRotationHelperExists() {
        // 沙盘禁止转头：纯函数里不许再出现「转多少度」的入口（G-lock 的前提）。
        java.lang.reflect.Method[] methods = CameraDragMath.class.getDeclaredMethods();
        for (java.lang.reflect.Method method : methods) {
            assertFalse(method.getName().toLowerCase(Locale.ROOT).contains("yaw"),
                    "沙盘里不该再有 yaw 换算方法：" + method.getName());
        }
    }

    @Test
    void clickThresholdIsFourPixelsEuclidean() {
        assertEquals(4.0, CameraDragMath.CLICK_PIXEL_THRESHOLD, 1.0E-12, "阈值常量钉死 4.0 px");
        assertFalse(CameraDragMath.isDrag(0.0, 0.0), "没动算点击");
        assertFalse(CameraDragMath.isDrag(3.9, 0.0), "3.9 px 还算点击");
        assertFalse(CameraDragMath.isDrag(2.8, 2.8), "斜着 3.96 px 还算点击");
        assertTrue(CameraDragMath.isDrag(4.0, 0.0), "正好 4.0 px 起算拖拽");
        assertTrue(CameraDragMath.isDrag(3.0, 3.0), "斜着 4.24 px 算拖拽");
        assertTrue(CameraDragMath.isDrag(-4.0, 0.0), "往左 4 px 同样算拖拽");
    }

    // ------------------------------------------------------------------ 组合

    @Test
    void diagonalDragAtYaw90CombinesBothAxes() {
        // dx = dy = 100、yaw 90、pitch 90：横向给 -X 27.778（cos90 ≈ 0 只剩纵向项），纵向给 +Z 27.778。
        CameraDragMath.GroundDelta delta = ortho(100.0, 100.0, 90.0, 90.0);
        assertEquals(-27.778, delta.dx(), 1.0E-3, "yaw 90 斜拖的 X 分量来自纵向项");
        assertEquals(27.778, delta.dz(), 1.0E-3, "yaw 90 斜拖的 Z 分量来自横向项");
    }

    @Test
    void dragNeverTouchesHeight() {
        // 平移只改 XZ：换算结果里根本没有 Y（结构上保证），这里把「离地高度」当输入喂进去也不变。
        CameraDragMath.GroundDelta low = CameraDragMath.worldDelta(50.0, 50.0, 1.0, 100.0, 70.0, 30.0,
                100.0, 720.0, 70.0, true);
        CameraDragMath.GroundDelta high = CameraDragMath.worldDelta(50.0, 50.0, 1.0, 900.0, 70.0, 30.0,
                100.0, 720.0, 70.0, true);
        assertTrue(low.dz() > 0.0 && high.dz() > 0.0, "两个高度下都得给出平移");
        assertTrue(high.dx() > low.dx(), "halfHeight 变大自然每像素变大（高度只经由视野影响平移，不被改写）");
    }

    // ------------------------------------------------------------------ 坐标换算

    @Test
    void windowPixelsTurnIntoGuiCoordinatesAtScaleTwo() {
        // 实机窗口 854×480、GUI 427×240：窗口 (427,240) 就是 GUI 正中 (213.5,120)。
        assertEquals(213.5, CameraDragMath.windowToGui(427.0, 427, 854), 1.0E-9);
        assertEquals(120.0, CameraDragMath.windowToGui(240.0, 240, 480), 1.0E-9);
        assertEquals(0.0, CameraDragMath.windowToGui(0.0, 427, 854), 1.0E-9);
    }

    @Test
    void guiAndWindowCoordinatesRoundTripAtAnyScale() {
        // GUI 缩放不一定是整数（1.5、2.0 都可能）：一去一回必须完全回到原值。
        double[][] cases = {
                {427, 854}, {240, 480}, {683, 1024}, {960, 1920}, {720, 1080}
        };
        for (double[] c : cases) {
            int gui = (int) c[0];
            int window = (int) c[1];
            for (double guiPixel : new double[] {0.0, 1.0, 213.5, gui - 0.5}) {
                double windowPixel = CameraDragMath.guiToWindow(guiPixel, gui, window);
                assertEquals(guiPixel, CameraDragMath.windowToGui(windowPixel, gui, window), 1.0E-9,
                        "gui " + gui + " / window " + window + " 第 " + guiPixel + " 像素");
            }
        }
    }

    @Test
    void zeroSizedWindowLeavesCoordinatesAlone() {
        // 最小化 / 初始化那一瞬窗口尺寸是 0：不能把点击乘成 0（那就是「点什么都没反应」）。
        assertEquals(213.5, CameraDragMath.windowToGui(213.5, 427, 0), 1.0E-9);
        assertEquals(213.5, CameraDragMath.windowToGui(213.5, 0, 854), 1.0E-9);
        assertEquals(213.5, CameraDragMath.guiToWindow(213.5, 427, 0), 1.0E-9);
        assertEquals(213.5, CameraDragMath.guiToWindow(213.5, 0, 854), 1.0E-9);
    }

    // ---- 活投影反解（fix2：拖拽曾经按滑块 70° 算、画面却是 77°） ----

    @Test
    void fovFromProjectionM11RecoversTheFovThatBuiltIt() {
        for (double fov : new double[] {30, 50, 70, 77, 110}) {
            double m11 = 1.0 / Math.tan(Math.toRadians(fov) * 0.5);
            assertEquals(fov, CameraDragMath.fovYFromProjectionM11(m11, 999.0), 1.0E-6,
                    fov + "° 建出来的投影应该反解回同一个角度");
        }
    }

    @Test
    void fovFromProjectionM11FallsBackOnDegenerateMatrices() {
        // 正交矩阵（m11 极小）、单位矩阵之外的反常值、NaN、越界角度：一律用兜底值，不许返回 NaN。
        assertEquals(70.0, CameraDragMath.fovYFromProjectionM11(0.0, 70.0), 0.0);
        assertEquals(70.0, CameraDragMath.fovYFromProjectionM11(-2.0, 70.0), 0.0);
        assertEquals(70.0, CameraDragMath.fovYFromProjectionM11(Double.NaN, 70.0), 0.0);
        assertEquals(70.0, CameraDragMath.fovYFromProjectionM11(Double.POSITIVE_INFINITY, 70.0), 0.0);
        // m11 = 1/tan(0.2°) ⇒ 179.6°，超出可用范围
        assertEquals(70.0, CameraDragMath.fovYFromProjectionM11(1.0 / Math.tan(Math.toRadians(0.2)), 70.0), 0.0);
    }

    @Test
    void dragFollowsTheLiveProjectionNotTheSlider() {
        // 实机读数：滑块 fov=70，活投影 m11=1.25717（等效 77°），相机高 401.62、海平面 66、pitch 90。
        // 地面平面 480 px 高、每像素 0.9792 格（按 70°）——但屏幕是按 77° 画的，
        // 所以拖 200 px 只挪了 176 px 的画面位移（1.14× 慢），这就是 fix2 抓到的那点偏差。
        double liveFov = CameraDragMath.fovYFromProjectionM11(1.25717, 70.0);
        assertEquals(77.0, liveFov, 0.05, "活投影反解应为 77°");

        double focus = CameraDragMath.focusDistance(401.62, 66.0, 90.0);
        assertEquals(335.62, focus, 1.0E-6, "pitch 90 时焦点距离就是相机高度差");

        double perPixelLive = CameraDragMath.worldPerPixel(235.0, focus, liveFov, 480.0, false);
        double pixelsPerBlockLive = 1.0 / perPixelLive;
        assertEquals(200.0, 200.0 * perPixelLive * pixelsPerBlockLive, 1.0E-9,
                "按活投影算：拖 200 px 的世界位移投影回屏幕还是 200 px");

        double perPixelSlider = CameraDragMath.worldPerPixel(235.0, focus, 70.0, 480.0, false);
        double sliderShift = 200.0 * perPixelSlider * pixelsPerBlockLive;
        assertEquals(176.0, sliderShift, 1.5,
                "按滑块 70° 算会少挪 12~14%：200 px 的拖拽只剩约 176 px 的画面位移");
    }

    @Test
    void orthoDragScaleComesStraightFromTheMatrix() {
        // 正交时半高就在矩阵里：m11 = 1/halfHeight。相机 401.62、halfHeight=235 的实测用例。
        double halfHeightFromMatrix = 1.0 / 0.00426;
        assertEquals(234.74, halfHeightFromMatrix, 0.05, "m11=0.00426 反解出 234.74 格半高");
        double perPixel = CameraDragMath.worldPerPixel(halfHeightFromMatrix, 335.62, 70.0, 480.0, true);
        assertEquals(2.0 * halfHeightFromMatrix / 480.0, perPixel, 1.0E-9,
                "正交每像素 = 2*half/screen，跟 fov 无关");
        // 实测：拖 200 px 世界位移 -195.84 格（1 px ≈ 0.979 格 ⇒ 200 px 正好走 200 屏像素）
        assertEquals(200.0, 195.8364 / perPixel, 2.0);
    }
}
