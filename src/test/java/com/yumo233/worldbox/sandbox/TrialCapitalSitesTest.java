package com.yumo233.worldbox.sandbox;

import java.util.Arrays;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrialCapitalSitesTest {
    @Test
    void capitalRejectsRimAndNearbyWaterInvisibleToCardinalPointCheck() {
        int size = 32;
        short[] height = new short[size * size];
        Arrays.fill(height, (short) 68);
        height[9 * size + 9] = 62;
        SandboxHeightmap map = new SandboxHeightmap(size, 65, height, new byte[height.length]);

        assertEquals(SetupSites.Reason.OUT_OF_BOUNDS, TrialCapitalSites.centerReason(map, 6, 3, 0, 0));
        assertEquals(SetupSites.Reason.OUT_OF_BOUNDS, TrialCapitalSites.centerReason(map, 6, 3, 26, 26));
        assertEquals(SetupSites.Reason.WATER, TrialCapitalSites.centerReason(map, 6, 3, 10, 10));
        assertEquals(SetupSites.Reason.OK, TrialCapitalSites.centerReason(map, 8, 3, 16, 16));
        assertEquals(SetupSites.Reason.WATER, TrialCapitalSites.centerReason(map, 8, 7, 16, 16));
    }

    @Test
    void frontierUsesConnectedLandAndRejectsRoutesOverBudget() {
        assertFalse(TrialCapitalSites.canReachFrontier(64, 25, 25, 12, 18,
                (x, z) -> x >= 24 && x <= 26 && z >= 24 && z <= 26));
        assertFalse(TrialCapitalSites.canReachFrontier(64, 25, 25, 12, 11, (x, z) -> true));
        assertTrue(TrialCapitalSites.canReachFrontier(64, 25, 25, 12, 18, (x, z) -> z == 25));
    }
}
