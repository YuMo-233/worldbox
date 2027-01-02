package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FishingTripTest {
    @Test
    void firstLossAtALateGameTickStillWaitsForTheFish() {
        var window = new FishingTrip.CatchWindow();

        assertFalse(window.waitExpired(100_000));
        assertFalse(window.waitExpired(100_079));
        assertTrue(window.waitExpired(100_080));
    }

    @Test
    void seeingTheFishAgainStartsANewWaitAfterItLeaves() {
        var window = new FishingTrip.CatchWindow();
        assertFalse(window.waitExpired(300));

        window.resetWait();

        assertFalse(window.waitExpired(400));
        assertTrue(window.waitExpired(480));
    }

    @Test
    void cannotAdvanceTheCatchTwiceInOneCooldown() {
        var window = new FishingTrip.CatchWindow();

        assertTrue(window.advance(20));
        assertFalse(window.advance(20));
        assertFalse(window.advance(23));
        assertTrue(window.advance(24));
    }
}
