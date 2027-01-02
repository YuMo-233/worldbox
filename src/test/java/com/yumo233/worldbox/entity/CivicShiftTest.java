package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class CivicShiftTest {
    @Test
    void aLateShiftFitsTheNearbyWorkerButNotTheLongCommuteOrTheCaregivingWorker() {
        int remaining = CivicShift.untilEvening(380, 0, 1);
        double local = CivicShift.tripTicks(2, 3, 1, 20, true, 1, false);
        double longTrip = CivicShift.tripTicks(10, 8, 8, 20, true, 1, false);
        double caregiver = CivicShift.tripTicks(2, 3, 1, 20, true, 1, true);

        assertTrue(CivicShift.canStart(true, false, local, remaining));
        assertFalse(CivicShift.canStart(true, false, longTrip, remaining));
        assertFalse(CivicShift.canStart(true, false, caregiver, remaining));
    }

    @Test
    void speedConsumesMoreShiftTimeForTheSameOnScreenWalkingDistance() {
        int remaining = CivicShift.untilEvening(350, 0, 4);
        double atNormalSpeed = CivicShift.tripTicks(4, 4, 3, 20, true, 1, false);
        double atFastSpeed = CivicShift.tripTicks(4, 4, 3, 20, true, 4, false);

        assertTrue(CivicShift.canStart(true, false, atNormalSpeed, remaining));
        assertFalse(CivicShift.canStart(true, false, atFastSpeed, remaining));
        assertEquals(CivicShift.tripTicks(4, 4, 3, 20, false, 1, false),
                CivicShift.tripTicks(4, 4, 3, 20, false, 4, false));
    }

    @Test
    void midnightStillUsesTheWorkersOwnRoutineAndExemptWorkCanContinue() {
        int afterMidnight = CivicShift.untilEvening(0, 0, 1);
        assertFalse(CivicShift.canStart(true, true, 40, afterMidnight));
        assertTrue(CivicShift.canStart(false, true, 40, 0));
        assertEquals(0, CivicShift.untilEvening(450, 0, 1));
        assertEquals(200, CivicShift.untilEvening(-1, 39_900, 2));
    }
}
