package com.yumo233.worldbox.far;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SeamStabilityTest {
    @Test
    void samplesTheCameraWindowAndClampsToTheBoard() {
        var probe = new SeamStability();
        probe.sample(512.5, 512.5, 192, 8, 1024);
        assertEquals(49 * 49, probe.samples());

        probe.reset();
        probe.sample(1016.5, 1016.5, 192, 8, 1024);
        assertEquals(25 * 25, probe.samples());

        probe.reset();
        probe.sample(1500.0, 1500.0, 192, 8, 1024);
        assertEquals(0, probe.samples());
        assertEquals(0, probe.releasedCells());
    }

    @Test
    void changedRenderDistanceStartsANewComparison() {
        var probe = new SeamStability();
        probe.sample(512.5, 512.5, 32, 8, 1024);
        int initialSamples = probe.samples();
        assertTrue(initialSamples > 0);
        assertTrue(probe.releasedCells() > 0);

        probe.sample(513.5, 513.5, 192, 8, 1024);
        var fresh = new SeamStability();
        fresh.sample(513.5, 513.5, 192, 8, 1024);
        assertEquals(initialSamples + fresh.samples(), probe.samples());
        assertEquals(fresh.releasedCells(), probe.releasedCells());
        assertEquals(0, probe.flips());

        probe.reset();
        assertEquals(0, probe.samples());
        assertEquals(0, probe.releasedCells());
        assertEquals(0, probe.flips());
    }
}
