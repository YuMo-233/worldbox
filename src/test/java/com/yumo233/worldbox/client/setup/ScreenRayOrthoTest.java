package com.yumo233.worldbox.client.setup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.client.ui.ScreenProjector;

import org.junit.jupiter.api.Test;

/**
 * G65 的 JUnit 部分：正交下射线平行、起点随屏幕像素平移，点回世界后再投回屏幕
 * 必须落在同一个像素上（点选「不偏」的数学保证）。
 */
class ScreenRayOrthoTest {

    private static final int WIDTH = 800;
    private static final int HEIGHT = 600;
    private static final double HALF_HEIGHT = 100.0;
    private static final double ASPECT = (double) WIDTH / HEIGHT;

    /** 相机在 y=100 正上方俯视，屏幕上方 = 世界 -Z。 */
    private static ScreenProjector.Camera camera(double halfHeight) {
        return new ScreenProjector.Camera(0.0, 100.0, 0.0,
                0.0, -1.0, 0.0,
                0.0, 0.0, -1.0,
                70.0, WIDTH, HEIGHT, halfHeight);
    }

    @Test
    void everyRayIsParallelInOrtho() {
        double[] forward = ScreenRay.directionOf(camera(HALF_HEIGHT), WIDTH / 2.0, HEIGHT / 2.0);
        assertNotNull(forward);
        assertEquals(0.0, forward[0], 1.0e-9);
        assertEquals(-1.0, forward[1], 1.0e-9);
        assertEquals(0.0, forward[2], 1.0e-9);

        double[] corner = ScreenRay.directionOf(camera(HALF_HEIGHT), 3.0, 7.0);
        assertNotNull(corner);
        assertEquals(0.0, corner[0], 1.0e-9, "正交下角落射线也直直向下");
        assertEquals(-1.0, corner[1], 1.0e-9);
        assertEquals(0.0, corner[2], 1.0e-9);
    }

    @Test
    void originShiftsWithThePixelAndPickHitsUnderIt() {
        ScreenProjector.Camera camera = camera(HALF_HEIGHT);
        double mouseX = 600.0;
        double mouseY = 150.0;
        double[] origin = ScreenRay.originOf(camera, mouseX, mouseY);
        assertNotNull(origin);
        double ndcX = mouseX / WIDTH * 2.0 - 1.0;
        double ndcY = 1.0 - mouseY / HEIGHT * 2.0;
        assertEquals(ndcX * HALF_HEIGHT * ASPECT, origin[0], 1.0e-9);
        assertEquals(100.0, origin[1], 1.0e-9, "正交起点就在相机所在平面");
        assertEquals(-ndcY * HALF_HEIGHT, origin[2], 1.0e-9, "屏幕上方 = 世界 -Z");

        int[] hit = ScreenRay.pick(camera, mouseX, mouseY, (x, z) -> 0);
        assertNotNull(hit);
        assertEquals((int) Math.floor(origin[0]), hit[0]);
        assertEquals((int) Math.floor(origin[2]), hit[1]);

        // 把命中的点（用未取整的 origin，避免格子中心偏差）投回屏幕：同一个像素
        ScreenProjector.Projected back = ScreenProjector.project(camera, origin[0], 0.0, origin[2]);
        assertNotNull(back);
        assertEquals(mouseX, back.screenX(), 1.0e-6);
        assertEquals(mouseY, back.screenY(), 1.0e-6);
    }

    /** 透视相机保持老行为：起点还是相机位置，方向随像素偏。 */
    @Test
    void perspectiveKeepsTheOldOrigin() {
        ScreenProjector.Camera camera = camera(-1.0);
        double[] origin = ScreenRay.originOf(camera, 10.0, 20.0);
        assertNotNull(origin);
        assertEquals(0.0, origin[0], 1.0e-9);
        assertEquals(100.0, origin[1], 1.0e-9);
        assertEquals(0.0, origin[2], 1.0e-9);
        double[] direction = ScreenRay.directionOf(camera, 10.0, 20.0);
        assertNotNull(direction);
        assertTrue(direction[0] < 0.0, "左边的像素要往左看");
    }

    @Test
    void orthographicRayCanReachTheBoardFromHighAbove() {
        var high = new ScreenProjector.Camera(256.5, 3000.0, 180.5,
                0.0, -1.0, 0.0, 0.0, 0.0, -1.0, 70.0, WIDTH, HEIGHT, 400.0);
        assertArrayEquals(new int[]{256, 180}, ScreenRay.pick(high, WIDTH / 2.0, HEIGHT / 2.0, 512, (x, z) -> 65));
        assertNull(ScreenRay.pick(high, 0.0, HEIGHT / 2.0, 512, (x, z) -> 65));
    }

    @Test
    void perspectiveRayEntersTheBoardAndDetectsTheFirstRisingBlock() {
        var fromOutside = new ScreenProjector.Camera(-2.5, 6.0, 2.5,
                1.0, -0.2, 0.0, 0.0, 1.0, 0.0, 70.0, WIDTH, HEIGHT, -1.0);
        assertArrayEquals(new int[]{0, 2}, ScreenRay.pick(fromOutside, WIDTH / 2.0, HEIGHT / 2.0, 8,
                (x, z) -> x == 0 ? 6 : 1));
    }

    @Test
    void lockedCanvasUsesTheSameYawAndTiltSamplingAsTheCompositor() {
        var compass = new ScreenProjector.Camera(200.0, 100.0, 300.0,
                0.0, -1.0, 0.0, 0.0, 0.0, -1.0, 70.0, WIDTH, HEIGHT, HALF_HEIGHT);
        var canvas = new ScreenRay.Canvas(compass, HALF_HEIGHT, ASPECT, 0.0, 1.0, 2.0, 10.0);
        assertArrayEquals(new int[]{90, 233}, canvas.pick(600, 150));
        for (double yaw : new double[]{0, 0.9, 2.8, 4.1}) {
            var rotated = new ScreenRay.Canvas(compass, HALF_HEIGHT, ASPECT, Math.cos(yaw), Math.sin(yaw), 1.4, 12);
            var pin = rotated.project(213.5, 278.5);
            assertArrayEquals(new int[]{213, 278}, rotated.pick(pin.screenX(), pin.screenY()));
        }
    }
}
