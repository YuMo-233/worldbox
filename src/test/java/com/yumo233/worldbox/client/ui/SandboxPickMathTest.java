package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 沙盘点选的纯数学边界（Item 64 补测）：正交相机 + 已知屏幕点 → 期望命中哪座城。
 *
 * <p>相机摆放照抄实机俯瞰段：海平面 66、相机高 901.62、pitch 90（正下方看）、
 * 正交半高 585.11、GUI 427×240。实机日志里同一状态下城 1 投出来是
 * {@code screen=(213.50,120.00)}，这里用它当锚点。</p>
 */
class SandboxPickMathTest {

    private static final double SEA_LEVEL = 66.0;
    private static final double CAMERA_Y = 901.62;
    private static final double HALF_HEIGHT = 585.11;
    private static final int SCREEN_W = 427;
    private static final int SCREEN_H = 240;
    private static final double FOV_Y = 70.0;

    /** 俯瞰段相机：在 (512.5, 901.62, 512.5) 垂直向下看，屏幕上 = -Z。 */
    private static final ScreenProjector.Camera ORTHO_CAMERA = new ScreenProjector.Camera(
            512.5, CAMERA_Y, 512.5,
            0, -1, 0,
            0, 0, -1,
            FOV_Y, SCREEN_W, SCREEN_H,
            HALF_HEIGHT);

    private static ScreenProjector.Candidate city(int id, int cityX, int cityZ) {
        ScreenProjector.Projected projected = ScreenProjector.project(ORTHO_CAMERA,
                cityX + 0.5, SEA_LEVEL + 6.0, cityZ + 0.5);
        return new ScreenProjector.Candidate(1, id, projected);
    }

    @Test
    void orthoCameraAtHeightProjectsCityToKnownScreenPoint() {
        ScreenProjector.Projected projected = ScreenProjector.project(ORTHO_CAMERA,
                512.5, SEA_LEVEL + 6.0, 512.5);
        assertNotNull(projected);
        // 正下方那座城落在屏幕正中：427/2 = 213.5，240/2 = 120。
        assertEquals(213.5, projected.screenX(), 1.0e-6);
        assertEquals(120.0, projected.screenY(), 1.0e-6);
    }

    @Test
    void orthoDepthIsMeasuredAlongLookAxisNotByDistance() {
        // 城心在相机正下方 829.62 格：正交深度就是投影到视线轴上的距离。
        ScreenProjector.Projected projected = ScreenProjector.project(ORTHO_CAMERA,
                512.5, SEA_LEVEL + 6.0, 512.5);
        assertNotNull(projected);
        assertEquals(CAMERA_Y - (SEA_LEVEL + 6.0), projected.depth(), 1.0e-6);
    }

    @Test
    void clickOnProjectedPointPicksThatCity() {
        ScreenProjector.Candidate one = city(1, 512, 512);
        ScreenProjector.Candidate two = city(2, 612, 512);
        ScreenProjector.Candidate three = city(3, 612, 612);
        ScreenProjector.Candidate hit = ScreenProjector.pick(List.of(one, two, three),
                213.5, 120.0, 40.0);
        assertSame(one, hit);
    }

    @Test
    void clickOnNeighbourCityPicksTheNeighbour() {
        ScreenProjector.Candidate one = city(1, 512, 512);
        ScreenProjector.Candidate two = city(2, 612, 512);
        assertNotNull(two.projected());
        ScreenProjector.Candidate hit = ScreenProjector.pick(List.of(one, two),
                two.projected().screenX(), two.projected().screenY(), 40.0);
        assertSame(two, hit);
    }

    @Test
    void pickRadiusIsFortyGuiPixelsNotWorldBlocks() {
        ScreenProjector.Candidate one = city(1, 512, 512);
        double x = one.projected().screenX();
        double y = one.projected().screenY();
        assertNotNull(ScreenProjector.pick(List.of(one), x + 39.9, y, 40.0));
        assertNull(ScreenProjector.pick(List.of(one), x + 40.1, y, 40.0));
    }

    @Test
    void cityExactlyOnCameraPlaneIsDroppedBeforePick() {
        // 贴相机平面（深度 0）：正交也不能靠「不除深度」蒙进来，必须早退成 null，
        // 而且 pick 也要跳过——这就是排查里怀疑的第二处（depth <= EPSILON）。
        ScreenProjector.Candidate onPlane = new ScreenProjector.Candidate(1, 9,
                ScreenProjector.project(ORTHO_CAMERA, 512.5, CAMERA_Y, 512.5));
        assertNull(onPlane.projected());
        assertNull(ScreenProjector.pick(List.of(onPlane), 213.5, 120.0, 40.0));
    }

    @Test
    void cityBehindOrthoCameraIsDroppedBeforePick() {
        ScreenProjector.Candidate behind = new ScreenProjector.Candidate(1, 9,
                ScreenProjector.project(ORTHO_CAMERA, 512.5, CAMERA_Y + 50.0, 512.5));
        assertNull(behind.projected());
        assertNull(ScreenProjector.pick(List.of(behind), 213.5, 120.0, 40.0));
    }

    @Test
    void orthoScreenPositionIgnoresWorldDistanceButPerspectiveDoesNot() {
        ScreenProjector.Projected high = ScreenProjector.project(ORTHO_CAMERA, 612.5, 72.0, 512.5);
        ScreenProjector.Projected low = ScreenProjector.project(ORTHO_CAMERA, 612.5, 20.0, 512.5);
        assertNotNull(high);
        assertNotNull(low);
        // 正交：沿视线方向挪世界高度不改变屏幕位置。
        assertEquals(high.screenX(), low.screenX(), 1.0e-9);
        assertEquals(high.screenY(), low.screenY(), 1.0e-9);

        ScreenProjector.Camera perspective = new ScreenProjector.Camera(
                512.5, CAMERA_Y, 512.5, 0, -1, 0, 0, 0, -1, FOV_Y, SCREEN_W, SCREEN_H);
        ScreenProjector.Projected perspectiveHigh = ScreenProjector.project(perspective, 612.5, 72.0, 512.5);
        ScreenProjector.Projected perspectiveLow = ScreenProjector.project(perspective, 612.5, 20.0, 512.5);
        assertNotNull(perspectiveHigh);
        assertNotNull(perspectiveLow);
        // 透视：同一个 XZ、不同高度 → 深度不同 → 屏幕位置跟着变。
        assertEquals(false, Math.abs(perspectiveHigh.screenX() - perspectiveLow.screenX()) < 1.0e-9);
    }
}
