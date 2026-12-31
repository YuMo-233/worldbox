package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CameraScrollMathTest {
    @Test
    void multiplierScalesTheMinimumAndHeightBasedSteps() {
        assertEquals(0.5D, CameraScrollMath.step(2.0D, 1.0D));
        assertEquals(0.05D, CameraScrollMath.step(2.0D, 0.1D));
        assertEquals(8.0D, CameraScrollMath.step(100.0D, 1.0D));
        assertEquals(80.0D, CameraScrollMath.step(100.0D, 10.0D));
    }

    @Test
    void everyHeightFinishesInNinetyMillisecondsWithoutOvershoot() {
        for (int height : new int[]{5, 120, 500, 1500}) {
            for (int fps : new int[]{30, 60, 144, 240}) {
                var motion = new CameraScrollMath.Motion();
                double eye = height + 66;
                motion.retarget(eye, 1, 1, 66, 70, 80, 0, false);
                double target = eye + CameraScrollMath.step(height, 1);
                double previous = eye;
                for (long t = 1_000_000_000 / fps; t < 90_000_000; t += 1_000_000_000 / fps) {
                    double current = motion.sample(t);
                    assertTrue(current > previous && current <= target);
                    previous = current;
                }
                assertTrue(motion.finished(90_000_000));
                assertEquals(target, motion.sample(90_000_000));
            }
        }
    }

    @Test void rapidScrollAccumulatesDistanceButReverseStartsAtVisiblePosition() {
        var motion = new CameraScrollMath.Motion();
        double y = 566;
        for (int i = 0; i < 10; i++) motion.retarget(y, 1, 1, 66, 70, 80, i, i > 0);
        assertEquals(66 + 500 * Math.pow(1.08, 10), motion.sample(91_000_000), 1e-6);
        double shown = motion.sample(15_000_000);
        motion.retarget(shown, -1, 1, 66, 70, 80, 15_000_000, true);
        assertEquals(shown, motion.sample(15_000_000), 1e-6);
        assertTrue(motion.sample(16_000_000) < shown);
        assertEquals(shown - (shown - 66) * 0.08, motion.sample(105_000_000), 1e-6);
    }

    @Test void overviewWheelNeverMovesTheBodyEvenOnRapidReversal() {
        double eye = 210;
        for (double desired : new double[]{220, 500, 1760, 2400, 500, 150, 146}) {
            assertEquals(eye, CameraScrollMath.bodyTarget(eye, desired, 146));
            assertEquals(desired, eye + CameraScrollMath.overviewOffset(eye, desired, 146));
        }
        assertEquals(146, CameraScrollMath.bodyTarget(140, 2500, 146));
        assertEquals(136, CameraScrollMath.bodyTarget(eye, 136, 146));
    }

    @Test void continuousHighResolutionInputCannotRestartAtTheSamePositionForever() {
        var motion = new CameraScrollMath.Motion();
        for (int i = 0; i < 16; i++) {
            motion.retarget(566, .125, 1, 66, 70, 80, i * 1_000_000L, i > 0);
        }
        assertTrue(motion.sample(15_000_000L) > 566);
        assertEquals(66 + 500 * Math.pow(1.01, 16), motion.sample(105_000_000L), 1e-6);
    }

    @Test void remoteMovementDoesNotChangeTheVisibleHeight() {
        for (double body = 566; body <= 606; body += 4) {
            assertEquals(606, body + CameraScrollMath.overviewOffset(body, 606, 146));
            assertEquals(566, body + CameraScrollMath.overviewOffset(body, 566, 146));
        }
        assertEquals(-420, CameraScrollMath.overviewOffset(566, 100, 146));
        assertEquals(0, CameraScrollMath.overviewOffset(100, 80, 146));
    }

    @Test
    void minimumEntryCanDescendPastTheExitHeight() {
        int seaLevel = 66;
        assertEquals(68.0D, CameraScrollMath.clampY(0.0D, seaLevel, 70.0D, 80.0D));
        double exitY = seaLevel + 4.0D / 3.0D;
        double bottom = CameraScrollMath.clampY(0.0D, seaLevel, 70.0D, exitY - seaLevel);
        assertTrue(bottom >= seaLevel && bottom < exitY);
    }
}
