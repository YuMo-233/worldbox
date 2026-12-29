package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.*;

import org.junit.jupiter.api.Test;

class LandingOffsetsTest {
    @Test void touchingNeighboursOnlyNeedToMoveByTheOverlap() {
        var offsets = new LandingOffsets();
        offsets.block(-1.18, 0.02, -0.4, 0.8);
        var first = offsets.candidates().getFirst();
        assertEquals(0.021, first.x(), 1e-6);
        assertEquals(0, first.z());
    }

    @Test void resolvesAStreetCornerInEitherArrivalOrder() {
        var a = new LandingOffsets();
        a.block(-0.95, 0.25, -0.7, 0.5);
        a.block(-0.4, 0.8, -1.05, 0.15);
        var b = new LandingOffsets();
        b.block(-0.4, 0.8, -1.05, 0.15);
        b.block(-0.95, 0.25, -0.7, 0.5);
        var steps = a.candidates();
        assertEquals(steps, b.candidates());
        assertEquals(0.251, steps.getFirst().x(), 1e-6);
        assertEquals(0.151, steps.getFirst().z(), 1e-6);
        assertTrue(steps.stream().allMatch(s -> s.squared() <= 1.25 * 1.25));
    }

    @Test void smallAnimalCanReturnBetweenAResidentAndAWall() {
        var offsets = new LandingOffsets();
        offsets.block(-0.64, 0.12, -0.38, 0.38);
        offsets.block(0.14, 1.4, -1.0, 1.0);
        var gap = offsets.candidates().getFirst();
        assertEquals(0.121, gap.x(), 1e-6);
        assertEquals(0, gap.z());
    }

    @Test void doesNotAssumeASafeSpaceExists() {
        var offsets = new LandingOffsets();
        offsets.block(-2, 2, -2, 2);
        assertTrue(offsets.candidates().isEmpty());
    }
}
