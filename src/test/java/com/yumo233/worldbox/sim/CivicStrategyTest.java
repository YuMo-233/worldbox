package com.yumo233.worldbox.sim;

import static com.yumo233.worldbox.sim.CivicStrategy.Action.COAL;
import static com.yumo233.worldbox.sim.CivicStrategy.Action.EXPAND;
import static com.yumo233.worldbox.sim.CivicStrategy.Action.HARVEST;
import static com.yumo233.worldbox.sim.CivicStrategy.Action.HUNT;
import static com.yumo233.worldbox.sim.CivicStrategy.Action.IRON;
import static com.yumo233.worldbox.sim.CivicStrategy.Action.SOW;
import static com.yumo233.worldbox.sim.CivicStrategy.Action.STONE;
import static com.yumo233.worldbox.sim.CivicStrategy.Action.WOOD;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;
import org.junit.jupiter.api.Test;

class CivicStrategyTest {
    @Test
    void lossOfFoodReplansFromOpeningLandThroughSowingToHarvest() {
        var goals = new CivicStrategy.Goals(3, 10, 0, true, false, true, false, false, 0, 0, 6);

        assertEquals(EXPAND, goals.nextAction(EnumSet.of(EXPAND, COAL, WOOD), false));
        assertNull(goals.nextAction(EnumSet.of(COAL, WOOD), false));
        assertEquals(SOW, goals.nextAction(EnumSet.of(SOW, EXPAND, COAL), false));
        assertEquals(HARVEST, goals.nextAction(EnumSet.of(HARVEST, HUNT, SOW, EXPAND, COAL), false));
    }

    @Test
    void huntingBridgesImmediateNeedAndDeliveredFoodFundsIndustryOnceReserveRecovers() {
        var suddenShortage = new CivicStrategy.Goals(3, 10, 0, false, false, true, false, false, 0, 2, 6);
        var carrying = new CivicStrategy.Goals(3, 10, 20, true, false, true, false, false, 0, 2, 6);
        var stillConserving = new CivicStrategy.Goals(15, 10, 0, true, false, true, false, false, 0, 2, 6);
        var recovered = new CivicStrategy.Goals(20, 10, 0, true, false, true, false, false, 0, 2, 6);
        var work = EnumSet.of(HUNT, SOW, COAL, IRON);

        assertEquals(HUNT, suddenShortage.nextAction(work, false));
        assertNull(suddenShortage.nextAction(EnumSet.of(COAL, IRON), false));
        assertEquals(SOW, carrying.nextAction(work, false));
        assertNull(stillConserving.nextAction(EnumSet.of(COAL, IRON), false));
        assertEquals(COAL, recovered.nextAction(EnumSet.of(COAL, IRON), false));
    }

    @Test
    void oreWorkUsesLivePairedStocksAndResumesAfterResearchSpendsThem() {
        var ores = EnumSet.of(COAL, IRON);
        var empty = new CivicStrategy.Goals(40, 10, 0, false, false, true, false, false, 0, 0, 6);
        var needsCoal = new CivicStrategy.Goals(40, 10, 0, false, false, true, false, false, 0, 6, 6);
        var stocked = new CivicStrategy.Goals(40, 10, 0, false, false, true, false, false, 6, 6, 6);
        var afterResearch = new CivicStrategy.Goals(40, 10, 0, false, false, true, false, false, 5, 5, 6);

        assertEquals(COAL, empty.nextAction(ores, false));
        assertEquals(IRON, empty.nextAction(EnumSet.of(IRON), false));
        assertEquals(COAL, needsCoal.nextAction(ores, false));
        assertNull(stocked.nextAction(ores, false));
        assertEquals(COAL, afterResearch.nextAction(ores, false));
    }

    @Test
    void surplusStillDrivesTheNextHarvestAndNeededExpansion() {
        var stocked = new CivicStrategy.Goals(400, 64, 0, false, false, true, false, false, 0, 0, 6);

        assertEquals(HARVEST, stocked.nextAction(EnumSet.of(HARVEST, COAL), false));
        assertEquals(SOW, stocked.nextAction(EnumSet.of(SOW, COAL), false));
        assertEquals(EXPAND, stocked.nextAction(EnumSet.of(EXPAND, COAL), false));
    }

    @Test
    void expansionComparesEffectiveDailyYieldAgainstConsumptionWithHeadroom() {
        var growing = new CivicStrategy.Goals(400, 64, 0, false, false, true, false, false, 0, 0, 6);

        assertTrue(growing.needsExpansion(0));
        assertTrue(growing.needsExpansion(79));
        assertFalse(growing.needsExpansion(80));
    }

    @Test
    void firstFieldCanGetBuildingMaterialsDuringFoodConservation() {
        var building = new CivicStrategy.Goals(15, 10, 0, true, false, true, true, true, 0, 0, 6);

        assertEquals(HUNT, building.nextAction(EnumSet.of(HUNT, WOOD, STONE), false));
        assertEquals(WOOD, building.nextAction(EnumSet.of(WOOD, STONE, COAL), false));
        assertEquals(STONE, building.nextAction(EnumSet.of(STONE, COAL), false));
    }

    @Test
    void researchCeilingAndExistingDiamondsLimitOreWork() {
        assertEquals(0, CivicStrategy.researchOrePairs(100, 100, 0));
        assertEquals(0, CivicStrategy.researchOrePairs(99, 100, 0));
        assertEquals(1, CivicStrategy.researchOrePairs(98, 100, 0));
        assertEquals(0, CivicStrategy.researchOrePairs(96, 100, 1));
        assertEquals(1, CivicStrategy.researchOrePairs(94, 100, 1));

        var almostDone = new CivicStrategy.Goals(40, 10, 0, false, false, true, false, false, 1, 0, 1);
        assertEquals(IRON, almostDone.nextAction(EnumSet.of(COAL, IRON), false));
        assertNull(almostDone.nextAction(EnumSet.of(COAL), false));
    }
}
