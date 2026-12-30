package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class ConstructionCrewTest {
    @Test
    void remoteConstructionDoesNotWaitForAResident() {
        assertTrue(ConstructionCrewRules.isRemoteFastPath(false, true));
        assertTrue(ConstructionCrewRules.isRemoteFastPath(true, false));
    }

    @Test
    void nearbyConstructionNeedsWorkerArrival() {
        assertFalse(ConstructionCrewRules.arrived(1.6d, 0.0d));
        assertTrue(ConstructionCrewRules.arrived(1.0d, 1.0d));
    }

    @Test
    void placementFeedbackIsDeduplicatedForItsTtl() {
        assertTrue(ConstructionCrewRules.feedbackDue(null, 100L));
        assertFalse(ConstructionCrewRules.feedbackDue(100L, 120L));
        assertTrue(ConstructionCrewRules.feedbackDue(100L, 141L));
    }
}
