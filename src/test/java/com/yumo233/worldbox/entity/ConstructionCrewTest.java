package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import net.minecraft.core.BlockPos;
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
    void roofAssemblyRequiresTheSameHouseWallAndFloorLevel() {
        var home = new com.yumo233.worldbox.build.CityLayout.House(0, 10, 20, 5, 70, 12, 20,
                net.minecraft.core.Direction.NORTH);
        assertTrue(ConstructionCrew.atWall(home, new BlockPos(15, 71, 23)));
        assertTrue(ConstructionCrew.atWall(home, new BlockPos(10, 68, 19)));
        assertFalse(ConstructionCrew.atWall(home, new BlockPos(16, 70, 23)));
        assertFalse(ConstructionCrew.atWall(home, new BlockPos(10, 66, 19)));
        assertFalse(ConstructionCrew.atWall(home, new BlockPos(12, 71, 21)));
    }

    @Test
    void buildersCanWorkFromTheEavesButNotFromAcrossTheHill() {
        assertTrue(ConstructionCrew.inWorkReach(3, -5, 2));
        assertTrue(ConstructionCrew.inWorkReach(-4, -3, 0));
        assertFalse(ConstructionCrew.inWorkReach(4, -6, 4));
        assertFalse(ConstructionCrew.inWorkReach(0, -4, 0));
        assertFalse(ConstructionCrew.inWorkReach(1, -7, 0));
    }

    @Test
    void constructionFootTimesOutWithoutMeaningfulProgress() {
        var progress = new ConstructionCrew.FootProgress();
        progress.start(100, 8.0);
        assertFalse(progress.stalled(199, 7.6));
        assertTrue(progress.stalled(200, 7.9));

        progress.start(201, 5.0);
        assertFalse(progress.stalled(300, 4.5));
        assertFalse(progress.stalled(399, 4.3));
        assertTrue(progress.stalled(400, 4.3));
    }

    @Test
    void retryKeepsFailedWorkersOffTheSameTargetUntilAnotherRound() {
        var retry = new ConstructionCrew.WorkerRetry();
        BlockPos target = new BlockPos(2, 70, 5);
        retry.see(target, 100);
        retry.failedWorkers.add(8);
        retry.see(target, 101);
        assertTrue(retry.failedWorkers.contains(8));

        retry.pause(102);
        assertTrue(retry.failedWorkers.isEmpty());
        retry.see(target, 103);
        assertEquals(122, retry.nextAttempt);
        retry.see(target.east(), 104);
        assertEquals(104, retry.nextAttempt);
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
