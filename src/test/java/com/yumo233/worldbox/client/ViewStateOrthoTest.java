package com.yumo233.worldbox.client;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sandbox.SandboxParams;

import org.junit.jupiter.api.Test;

/**
 * G61：{@link ViewState#orthoWeight()} 只是 progress 的派生值，
 * {@link ViewState#overviewCameraLocked()} 只在「纯俯瞰、不在渐变」时为真。
 */
class ViewStateOrthoTest {

    private static ViewState machine() {
        return new ViewState(120, 80, 400, 300);
    }

    private static double at(double relative) {
        return SandboxParams.get().seaLevel() + relative;
    }

    @Test
    void nearIsPurePerspectiveAndUnlocked() {
        ViewState view = machine();
        view.update(at(10.0), 0L);
        assertEquals(ViewState.Phase.NEAR, view.phase());
        assertEquals(0.0f, view.orthoWeight(), 1.0e-7f);
        assertFalse(view.overviewCameraLocked());
    }

    @Test
    void overviewIsPureOrthoAndLocked() {
        ViewState view = machine();
        view.update(at(200.0), 0L);
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());
        assertEquals(1.0f, view.orthoWeight(), 1.0e-7f);
        assertTrue(view.overviewCameraLocked(), "纯俯瞰段要锁 90° 正俯");
    }

    /** 渐变过程中权重跟着 progress 单调涨，但镜头还没锁（玩家仍可抬头）。 */
    @Test
    void transitionRampsWeightWithoutLockingTheCamera() {
        ViewState view = machine();
        view.update(at(10.0), 0L);
        view.force(ViewState.Phase.OVERVIEW);
        view.update(at(121.0), 1L);
        assertTrue(view.transitioning());
        assertFalse(view.overviewCameraLocked(), "渐变中不该锁镜头");

        float previous = view.orthoWeight();
        assertEquals(0.0f, previous, 1.0e-6f, "渐变刚起步，权重还是 0");
        for (long t = 31L; t <= 301L; t += 30L) {
            view.update(at(121.0), t);
            float weight = view.orthoWeight();
            assertTrue(weight >= previous, "t=" + t + " 处权重倒退了");
            previous = weight;
        }
        assertEquals(ViewState.Phase.OVERVIEW, view.phase());
        assertEquals(1.0f, view.orthoWeight(), 1.0e-6f);
        assertTrue(view.overviewCameraLocked());
        assertEquals(1.0f, view.progress(), 1.0e-6f, "派生值不许改 progress 本身");
    }
}