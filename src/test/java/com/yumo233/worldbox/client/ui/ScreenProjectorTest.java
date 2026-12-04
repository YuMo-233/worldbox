package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * {@link ScreenProjector} 的纯数学测试（M4-3 门禁：投影已知相机 / 剔除背向超距视口外 / 点选最近者胜）。
 *
 * <p>相机摆在原点朝 -Z 看，FOV 90°，800×600：-Z 10 格处正对屏幕中心 (400, 300)。</p>
 */
class ScreenProjectorTest {

    private static final ScreenProjector.Camera CAMERA = new ScreenProjector.Camera(
            0, 0, 0,
            0, 0, -1,
            0, 1, 0,
            90.0, 800, 600);

    @Test
    void centerPointProjectsToScreenCenter() {
        ScreenProjector.Projected projected = ScreenProjector.project(CAMERA, 0, 0, -10);
        assertNotNull(projected);
        assertEquals(400.0, projected.screenX(), 1.0E-6);
        assertEquals(300.0, projected.screenY(), 1.0E-6);
        assertEquals(10.0, projected.depth(), 1.0E-6);
        assertEquals(10.0, projected.distance(), 1.0E-6);
    }

    @Test
    void rightAndUpProjectInRightDirections() {
        ScreenProjector.Projected right = ScreenProjector.project(CAMERA, 1, 0, -10);
        assertNotNull(right);
        assertTrue(right.screenX() > 400.0, "世界 +X 在屏幕上应该偏右：" + right.screenX());

        ScreenProjector.Projected up = ScreenProjector.project(CAMERA, 0, 1, -10);
        assertNotNull(up);
        assertTrue(up.screenY() < 300.0, "世界上方在屏幕上应该偏上（y 更小）：" + up.screenY());
    }

    @Test
    void behindCameraIsNull() {
        assertNull(ScreenProjector.project(CAMERA, 0, 0, 10), "相机背后的点必须投影失败");
    }

    @Test
    void cullingRules() {
        ScreenProjector.Projected center = ScreenProjector.project(CAMERA, 0, 0, -10);
        assertTrue(ScreenProjector.visible(CAMERA, center, 100.0), "正前方 10 格应该可见");
        assertFalse(ScreenProjector.visible(CAMERA, center, 5.0), "超过最大距离应该剔除");
        assertFalse(ScreenProjector.visible(CAMERA, null, 100.0), "null 投影必须剔除");

        ScreenProjector.Projected behind = ScreenProjector.project(CAMERA, 0, 0, 10);
        assertFalse(ScreenProjector.visible(CAMERA, behind, 100.0), "背向必须剔除");

        ScreenProjector.Projected farRight = ScreenProjector.project(CAMERA, 1000, 0, -10);
        assertNotNull(farRight);
        assertTrue(farRight.screenX() > 800.0);
        assertFalse(ScreenProjector.visible(CAMERA, farRight, 2000.0), "视口外必须剔除");
    }

    @Test
    void pickChoosesNearestWithinRadius() {
        ScreenProjector.Candidate near = new ScreenProjector.Candidate(1, 11,
                new ScreenProjector.Projected(400, 300, 10, 10));
        ScreenProjector.Candidate far = new ScreenProjector.Candidate(2, 22,
                new ScreenProjector.Projected(420, 300, 10, 10));
        ScreenProjector.Candidate tooFarPixels = new ScreenProjector.Candidate(3, 33,
                new ScreenProjector.Projected(500, 300, 10, 10));

        ScreenProjector.Candidate hit = ScreenProjector.pick(List.of(far, near, tooFarPixels), 405, 300, 40);
        assertSame(near, hit, "40 像素内最近的应该是 near");

        assertNull(ScreenProjector.pick(List.of(far), 0, 0, 40), "都超出 40 像素就返回 null");
    }

    @Test
    void pickSkipsPointsBehindCamera() {
        ScreenProjector.Candidate behind = new ScreenProjector.Candidate(1, 1,
                new ScreenProjector.Projected(400, 300, -5, 10));
        assertNull(ScreenProjector.pick(List.of(behind), 400, 300, 40));
    }
}