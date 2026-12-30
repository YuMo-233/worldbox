package com.yumo233.worldbox.client.render;

import static com.yumo233.worldbox.client.render.ResidentMotion.Signals.NONE;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.yumo233.worldbox.client.render.ResidentMotion.Action;
import com.yumo233.worldbox.client.render.ResidentMotion.Face;
import com.yumo233.worldbox.client.render.ResidentMotion.Pose;
import com.yumo233.worldbox.client.render.ResidentMotion.Signals;
import org.junit.jupiter.api.Test;

class ResidentMotionTest {
    private final ResidentMotion actor = new ResidentMotion();

    private Pose at(double t, double x, double z, Signals event) {
        return actor.sample(0, t, x, z, 1, 0, event); // 相机 yaw = 180°
    }

    @Test void distanceDrivesTheWalkEvenAcrossSkippedFrames() {
        assertEquals(Action.IDLE, at(0, 0, 0, NONE).action());
        Pose slow = at(5, 0.5, 0, NONE);
        assertEquals(new Pose(Face.RIGHT, Action.WALK, 2), slow);
        ResidentMotion fine = new ResidentMotion();
        for (int i = 0; i < 5; i++) fine.sample(0, i, i * 0.1, 0, 1, 0, NONE);
        assertEquals(slow, fine.sample(0, 5, 0.5, 0, 1, 0, NONE));
        assertSame(slow, at(6, 0.5, 0, NONE));
        assertEquals(Action.IDLE, at(7, 0.5, 0, NONE).action());
        assertEquals(Action.RUN, at(8, 0.8, 0, NONE).action());
        assertEquals(Action.IDLE, at(9, 100, 0, NONE).action());
        assertEquals(Action.IDLE, at(23, 100.3, 0, NONE).action());
        assertEquals(Action.IDLE, at(0, 100, 0, NONE).action());
    }

    @Test void pausedCameraChangesDirectionWithoutAdvancingFeetOrGesture() {
        at(0, 0, 0, NONE);
        Pose before = at(1, 0, -0.3, NONE);
        assertEquals(Face.BACK, before.face());
        Pose rotated = actor.sample(0, 1, 0, -0.3, 0, -1, new Signals(0, 4, 1, true, 1, 1));
        assertEquals(new Pose(Face.RIGHT, before.action(), before.frame()), rotated);
        assertEquals(Face.LEFT, actor.sample(0, 1, 0, -0.3, 0, 1, NONE).face());
        assertEquals(Face.FRONT, actor.sample(0, 1, 0, -0.3, -1, 0, NONE).face());
    }

    @Test void diagonalsHaveHysteresisButAPivotTurnsImmediately() {
        at(0, 0, 0, NONE);
        assertEquals(Face.RIGHT, at(1, 0.1, 0, NONE).face());
        assertEquals(Face.RIGHT, at(2, 0.2, 0.11, NONE).face());
        assertEquals(Face.FRONT, at(3, 0.2, 0.21, NONE).face());
        assertEquals(Face.LEFT, at(5, 0.2, 0.21, new Signals(90, -1, -1, false, -1, -1)).face());
    }

    @Test void eventPriorityAndGestureWindowsMatchTheEntity() {
        assertEquals(Action.HURT, at(0, 0, 0, new Signals(0, 1, 1, true, 0.3f, 0.7f)).action());
        assertEquals(Action.STRIKE, at(1, 0, 0, new Signals(0, 1, 1, true, 0.3f, -1)).action());
        assertEquals(Action.CARRY, at(2, 0.15, 0, new Signals(0, 1, 1, true, -1, -1)).action());
        assertEquals(Action.WALK, at(3, 0.3, 0, new Signals(0, 1, 1, false, -1, -1)).action());
        assertEquals(Action.EAT, at(5, 0.3, 0, new Signals(0, 2, 5, false, -1, -1)).action());
        assertEquals(Action.WORK, at(6, 0.3, 0, new Signals(0, 5, 2, false, -1, -1)).action());
        assertEquals(Action.IDLE, at(7, 0.3, 0, new Signals(0, 28, 22, false, -1, -1)).action());
        assertEquals(Action.IDLE, at(8, 0.3, 0, NONE).action());
    }
}
