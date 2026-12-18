package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HudRevealTest {
    @Test
    void opens_ease_out_within_two_hundred_ms() {
        HudReveal reveal = new HudReveal();
        assertEquals(0.0d, reveal.update(true, 1000L, true), 1e-9);
        double quarter = reveal.update(true, 1000L + HudReveal.DURATION_MS / 4L, true);
        double half = reveal.update(true, 1000L + HudReveal.DURATION_MS / 2L, true);
        assertTrue(quarter > 0.0d && quarter < half && half < 1.0d);
        // ease-out: first half of time covers more than half the distance
        assertTrue(half > 0.5d);
        assertEquals(1.0d, reveal.update(true, 1000L + 200L, true), 1e-9);
        assertEquals(1.0d, reveal.update(true, 1000L + 400L, true), 1e-9);
    }

    @Test
    void closes_back_to_zero_and_retargets_smoothly() {
        HudReveal reveal = new HudReveal();
        reveal.update(true, 0L, true);
        assertEquals(1.0d, reveal.update(true, HudReveal.DURATION_MS, true), 1e-9);
        assertEquals(1.0d, reveal.update(false, 200L, true), 1e-9);
        double half = reveal.update(false, 200L + HudReveal.DURATION_MS / 2L, true);
        assertTrue(half > 0.0d && half < 0.5d);
        assertEquals(0.0d, reveal.update(false, 200L + HudReveal.DURATION_MS, true), 1e-9);
        // re-open halfway through a close must not snap
        reveal.update(true, 500L, true);
        reveal.update(false, 550L, true);
        double before = reveal.progress();
        double retarget = reveal.update(true, 560L, true);
        assertTrue(retarget >= before && retarget < 1.0d);
    }

    @Test
    void reduced_motion_snaps_immediately() {
        HudReveal reveal = new HudReveal();
        assertEquals(1.0d, reveal.update(true, 1000L, false), 1e-9);
        assertEquals(1.0d, reveal.progress(), 1e-9);
        assertEquals(0.0d, reveal.update(false, 1001L, false), 1e-9);
    }
}
