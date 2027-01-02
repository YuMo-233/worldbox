package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class FarmLaneProfileTest {
    @Test
    void connectsRaisedFieldToPlazaAcrossHillAndWater() {
        int[] floors = FarmLaneProfile.between(new int[] {70, 88, 60, 64, 82, 70}, 72, 70);

        assertArrayEquals(new int[] {72, 73, 72, 71, 71, 70}, floors);
        for (int i = 1; i < floors.length; i++) {
            assertTrue(Math.abs(floors[i - 1] - floors[i]) <= 1);
        }
    }

    @Test
    void budgetsBothWalksFieldEdgeHarvestAndDelivery() {
        assertEquals(440, FarmLaneProfile.roundTripTicks(86, 9, 7));
        assertEquals(480, FarmLaneProfile.roundTripTicks(96, 9, 7));
        assertEquals(484, FarmLaneProfile.roundTripTicks(97, 9, 7));
    }

    @Test
    void refusesAPathTooShortToMeetBothEndpoints() {
        assertEquals(0, FarmLaneProfile.between(new int[] {70, 70, 70}, 74, 71).length);
    }
}