package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;

/** 用内存中的模拟核心走真实日结，推进条件与 SimHost 的自动推进分支一致。 */
class SandboxCalendarTest {
    private static SandboxSim newRound(long seed) {
        return new SandboxSim(seed, 128, SimTerrain.allLand());
    }

    private static void serverTicks(SandboxSim sim, int ticks) {
        for (int i = 0; i < ticks; i++) {
            if (sim.speed() != 0 && sim.pollAdvance()) {
                sim.tick();
            }
        }
    }

    @Test
    void aPausedRoundReopensAtTheSameDayAndContinuesFromIt() {
        SandboxSim original = newRound(760L);
        int polity = original.foundPolity("甲", 0xFF112233);
        original.foundCityForce(polity, 32, 32, 60, "一城");
        original.setSpeed(8);
        serverTicks(original, 15);
        assertEquals(3L, original.day());
        original.setSpeed(0);
        serverTicks(original, 80);
        assertEquals(3L, original.day());

        SandboxSim reopened = newRound(760L);
        reopened.restoreState(SimStateRecord.decode(original.currentState().encode()));
        assertEquals(3L, reopened.day());
        assertEquals(0, reopened.speed());
        serverTicks(reopened, 80);
        assertEquals(3L, reopened.day());

        reopened.setSpeed(8);
        serverTicks(reopened, 4);
        assertEquals(3L, reopened.day());
        serverTicks(reopened, 1);
        assertEquals(4L, reopened.day());
    }

    @Test
    void anIndependentRoundDoesNotInheritTheOldDayOrSpeed() {
        SandboxSim previous = newRound(760L);
        previous.setSpeed(8);
        serverTicks(previous, 19);
        assertEquals(3L, previous.day());

        SandboxSim next = newRound(760L);
        assertEquals(0L, next.day());
        assertEquals(0, next.speed());
        serverTicks(next, 80);
        assertEquals(0L, next.day());

        next.setSpeed(8);
        serverTicks(next, 4);
        assertEquals(0L, next.day());
        serverTicks(next, 1);
        assertEquals(1L, next.day());
        assertEquals(3L, previous.day());
    }
}
