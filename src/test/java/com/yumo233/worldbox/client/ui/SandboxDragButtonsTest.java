package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 俯瞰段按键路由（ADR 0021 / Item 138）：右键拖动平移、左键只点选。
 * 真实事件链由 {@code /worldbox view drag gesture left|right} 在客户端里复现，
 * 这里钉死纯判断与位移数学。
 */
class SandboxDragButtonsTest {

    @Test
    void 左键拖动不平移() {
        assertTrue(SandboxDragButtons.gestureButton(SandboxDragButtons.LEFT), "左键仍要跟踪手势（区分单击与拖动）");
        assertFalse(SandboxDragButtons.panButton(SandboxDragButtons.LEFT), "左键拖动不接管平移");
        assertTrue(SandboxDragButtons.clickSelectButton(SandboxDragButtons.LEFT), "左键短按 = 点选");
    }

    @Test
    void 右键拖动接管且不平移以外的键不入选() {
        assertTrue(SandboxDragButtons.gestureButton(SandboxDragButtons.RIGHT));
        assertTrue(SandboxDragButtons.panButton(SandboxDragButtons.RIGHT), "右键拖动 = 平移");
        assertFalse(SandboxDragButtons.clickSelectButton(SandboxDragButtons.RIGHT), "右键短按不点选");
        assertFalse(SandboxDragButtons.gestureButton(2), "中键不参与");
    }

    @Test
    void 右键拖200像素位移是318格() {
        // worldPerPixel = 2·halfExtent / 屏幕高像素 = 2×382.344/480 = 1.5931（G 门禁同一读数）
        double perPixel = CameraDragMath.worldPerPixel(382.344, 480.0);
        assertEquals(1.5931, perPixel, 1.0E-4);
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(200.0, 0.0, perPixel, 90.0, 0.0);
        assertEquals(200.0 * 1.5931, delta.dx(), 0.5, "正俯 yaw=0 时 200px → 318.62 格");
        assertEquals(0.0, delta.dz(), 0.5);
        assertEquals(perPixel, delta.worldPerPixel(), 1.0E-9);
    }

    @Test
    void 右键拖动位移随yaw旋转但长度不变() {
        double perPixel = CameraDragMath.worldPerPixel(382.344, 480.0);
        CameraDragMath.GroundDelta delta = CameraDragMath.pan(200.0, 0.0, perPixel, 90.0, 90.0);
        assertEquals(0.0, delta.dx(), 0.5);
        assertEquals(200.0 * 1.5931, delta.dz(), 0.5);
        assertEquals(200.0 * 1.5931, Math.hypot(delta.dx(), delta.dz()), 0.5);
    }
}
