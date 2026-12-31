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
    void highMultiplierAdvancesInBoundedStepsToTheTarget() {
        double eyeY = 166.0D;
        double targetY = eyeY + CameraScrollMath.step(100.0D, 10.0D);
        for (int tick = 0; tick < 20; tick++) {
            double nextY = CameraScrollMath.advance(eyeY, targetY);
            assertTrue(nextY > eyeY && nextY - eyeY <= 4.0D);
            eyeY = nextY;
        }
        assertEquals(targetY, eyeY);
        assertEquals(eyeY - 4.0D, CameraScrollMath.advance(eyeY, eyeY - 80.0D));
        assertEquals(eyeY - 0.5D, CameraScrollMath.advance(eyeY, eyeY - 0.5D));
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
