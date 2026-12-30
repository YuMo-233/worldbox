package com.yumo233.worldbox.client.render;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class SpriteMotionTest {
    private static final SpriteMotion.Passage OPEN = (from, to) -> true;

    @Test
    void fractionalPositionAdvancesEveryFrameAndDoesNotExtrapolateAfterDroppedFrames() {
        var start = point(0.25f, 0.25f);
        var end = point(2.25f, 0.25f);
        var path = SpriteMotion.observe(SpriteMotion.Path.still(start), end, 2, 1, 2, OPEN);
        for (int frame = 0; frame < 60; frame++) {
            assertEquals(0.25f + frame / 30f, path.at(2 + frame / 60f).x(), 1e-5f);
        }
        assertEquals(end, path.at(10));
        assertSame(path, SpriteMotion.observe(path, end, 10, 1, 2, OPEN));
    }

    @Test
    void midSegmentTurnRetainsTheObservedCorner() {
        var start = point(0.25f, 0.25f);
        var turn = point(2.25f, 0.25f);
        var end = point(2.25f, 2.25f);
        var original = SpriteMotion.Path.step(start, turn, 0, 2);
        var changed = SpriteMotion.observe(original, end, 1, 3, 2, OPEN);
        assertEquals(original.at(1), changed.at(1));
        assertEquals(turn, changed.at(2));
        assertEquals(point(2.25f, 1.25f), changed.at(3));
        assertEquals(end, changed.at(4));
    }

    @Test
    void aTeleportOrUnavailablePathRebasesImmediately() {
        var start = point(0.25f, 0.25f);
        var path = SpriteMotion.Path.step(start, point(1.25f, 0.25f), 1, 2);
        var jump = point(40, 40);
        assertEquals(jump, SpriteMotion.observe(path, jump, 1.5f, 1, 2, OPEN).at(1.5f));
        assertEquals(jump, SpriteMotion.observe(null, jump, 1.5f, 1, 2, OPEN).at(1.5f));
        var blocked = point(1.25f, 1.25f);
        assertEquals(blocked, SpriteMotion.observe(path, blocked, 1.5f, 1, 2, (a, b) -> false).at(1.5f));
    }

    @Test
    void waterWallAndDiagonalCornerAreRejected() {
        var start = point(0.5f, 0.5f);
        var end = point(1.5f, 1.5f);
        assertTrue(SpriteMotion.followsGround(start, end, (x, z) -> 64, 64));
        assertFalse(SpriteMotion.followsGround(start, end, (x, z) -> x != z ? 63 : 64, 64));
        assertFalse(SpriteMotion.followsGround(start, end, (x, z) -> x == 1 && z == 1 ? 66 : 64, 64));
        assertFalse(SpriteMotion.followsGround(start, end, (x, z) -> x == 1 && z == 1 ? 63 : 64, 64));
    }

    @Test
    void pauseAndRestartPreserveMovementAndPoseClock() {
        var motion = new SpriteMotion.Clock();
        assertEquals(0f, motion.advance(100, true));
        assertEquals(0.1f, motion.advance(200, true), 1e-5f);
        assertEquals(0.1f, motion.advance(250, false), 1e-5f);
        assertEquals(0.1f, motion.advance(5000, true), 1e-5f);
        assertEquals(0.2f, motion.advance(5100, true), 1e-5f);

        var animation = new SpriteMotion.TickClock();
        assertEquals(0.0, animation.advance(100.25, true));
        assertEquals(0.5, animation.advance(100.75, true));
        assertEquals(0.5, animation.advance(101.25, false));
        assertEquals(0.5, animation.advance(200.75, true));
        assertEquals(1.0, animation.advance(201.25, true));
        animation.reset();
        assertEquals(0.0, animation.advance(3.25, true));
    }

    private static SpriteMotion.Point point(float x, float z) {
        return new SpriteMotion.Point(x, 65.03f, z);
    }
}
