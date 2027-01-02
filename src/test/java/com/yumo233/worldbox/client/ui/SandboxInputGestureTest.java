package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SandboxInputGestureTest {
    private final SandboxInputHandler.PointerMotion motion = new SandboxInputHandler.PointerMotion();

    @Test
    void 小幅晃动仍然算短按() {
        motion.start(100, 100);
        motion.observe(102, 102);
        motion.observe(101, 100);

        assertFalse(motion.dragging);
    }

    @Test
    void 拖回按下点仍然算拖动() {
        motion.start(100, 100);
        motion.observe(100 + CameraDragMath.CLICK_PIXEL_THRESHOLD, 100);
        motion.observe(100, 100);

        assertTrue(motion.dragging);
    }

    @Test
    void 下一次按下重置拖动与位移起点() {
        motion.start(100, 100);
        motion.observe(125, 100);
        motion.start(200, 300);

        assertFalse(motion.dragging);
        assertEquals(200.0, motion.lastX);
        assertEquals(300.0, motion.lastY);
    }
}
