package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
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
        assertFalse(ConstructionCrewRules.arrived(1.6d, 0.0d, 0.0d));
        assertFalse(ConstructionCrewRules.arrived(0.0d, 1.0d, 0.0d));
        assertTrue(ConstructionCrewRules.arrived(1.0d, 0.0d, 1.0d));
    }

    @Test
    void unreachableWorkSiteStopsBlockingTheConstructionQueue() {
        assertFalse(ConstructionCrewRules.readyToPlace(true, false, 199L, 100L, 106L));
        assertTrue(ConstructionCrewRules.readyToPlace(true, false, 200L, 100L, 106L));
        assertTrue(ConstructionCrewRules.readyToPlace(true, true, 106L, 100L, 106L));
    }

    @Test
    void roofWithoutAStandingPlaceKeepsPlacementPacing() {
        assertFalse(ConstructionCrewRules.readyToPlace(false, false, 105L, 100L, 106L));
        assertTrue(ConstructionCrewRules.readyToPlace(false, false, 106L, 100L, 106L));
    }

    @Test
    void onlyAnActualHousingWoodShortfallTriggersHomeGathering() {
        assertTrue(ConstructionCrew.needsHousingWood(5, 6, 2));
        assertFalse(ConstructionCrew.needsHousingWood(6, 6, 2));
        assertFalse(ConstructionCrew.needsHousingWood(0, 6, 8));
        assertFalse(ConstructionCrew.needsHousingWood(0, 0, 0));
    }

    @Test
    void newHousingNeedPrioritizesWoodThenLetsStoneTakeItsTurn() {
        assertEquals(GatherTrip.Kind.WOOD, ConstructionCrew.gatherKind(true, true, true, 1, true));
        assertEquals(GatherTrip.Kind.STONE, ConstructionCrew.gatherKind(true, true, true, 3, false));
        assertEquals(GatherTrip.Kind.STONE, ConstructionCrew.gatherKind(false, true, true, 3, false));
        assertEquals(GatherTrip.Kind.ORE, ConstructionCrew.gatherKind(true, true, false, 2, false));
    }

    @Test
    void placementFeedbackIsDeduplicatedForItsTtl() {
        assertTrue(ConstructionCrewRules.feedbackDue(null, 100L));
        assertFalse(ConstructionCrewRules.feedbackDue(100L, 120L));
        assertTrue(ConstructionCrewRules.feedbackDue(100L, 141L));
    }
}
