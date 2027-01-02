package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.SimTerrain;
import org.junit.jupiter.api.Test;

class FrontierRaceTest {
    private static final int WEST_X = 128;
    private static final int EAST_X = 320;
    private static final int SITE_X = 224;
    private static final int ROW = 256;
    private static final int SPACING = 80;
    private static final int OTHER_SITE_X = 440;

    @Test
    void firstArrivalWinsAndTheWaitingExpeditionCanRedirectBeyondItsOriginalStepBudget() {
        Race race = new Race(SimTerrain.allLand(), true);
        ColonyOrderResult westOrder = race.order(race.west);
        ColonyOrderResult eastOrder = race.order(race.east);
        Army eastArmy = race.sim.army(eastOrder.armyId());
        City eastHome = race.sim.city(race.eastHome);
        int populationAfterDispatch = eastHome.population;
        int foodAfterDispatch = eastHome.food;
        int troopsAfterDispatch = eastHome.troops;

        assertNotEquals("", race.sim.expansion.redirect(race.east, eastArmy.id, OTHER_SITE_X, ROW));
        march(race.sim, eastArmy, EAST_X - (SITE_X + SPACING));
        march(race.sim, race.sim.army(westOrder.armyId()), westOrder.distance());

        ColonyExpedition waiting = race.sim.state.colonyExpeditions.get(eastArmy.id);
        assertEquals(ColonyExpedition.MAX_WAIT_MILLIS, waiting.waitMillis);
        assertFalse(eastArmy.marching);
        assertFalse(race.sim.site.foreignProtected(race.east, eastArmy.x, eastArmy.z));
        race.sim.updateArmies();
        assertEquals(SITE_X + SPACING, eastArmy.x);
        assertEquals(1, race.citiesAt(SITE_X));
        assertTrue(race.sim.polity(race.west).cityIds.stream().map(race.sim::city).anyMatch(city -> city.x == SITE_X));

        var sites = race.sim.expansion.alternatives(eastArmy.id);
        assertFalse(sites.isEmpty());
        assertTrue(sites.size() <= 3);
        for (var point : sites) {
            assertTrue(race.sim.site.colonyLandingOpen(point.x(), point.z(), eastArmy.id));
            assertNotNull(race.sim.site.colonyRouteTo(eastArmy, waiting, point, Integer.MAX_VALUE));
        }
        assertNotEquals("", race.sim.expansion.redirect(race.west, eastArmy.id, OTHER_SITE_X, ROW));
        assertNotEquals("", race.sim.expansion.redirect(race.east, eastArmy.id, OTHER_SITE_X + 1, ROW));
        assertEquals(ColonyExpedition.MAX_WAIT_MILLIS, waiting.waitMillis);
        assertEquals("", race.sim.expansion.redirect(race.east, eastArmy.id, OTHER_SITE_X, ROW));
        assertEquals(0, waiting.waitMillis);
        assertTrue(waiting.remainingSteps > waiting.radius);
        assertEquals(populationAfterDispatch, eastHome.population);
        assertEquals(foodAfterDispatch, eastHome.food);
        assertEquals(troopsAfterDispatch, eastHome.troops);
        march(race.sim, eastArmy, waiting.remainingSteps);
        assertEquals(1, race.citiesAt(OTHER_SITE_X));
        assertEquals(1, race.citiesAt(SITE_X));
        assertFalse(race.sim.state.colonyExpeditions.containsKey(eastArmy.id));
    }

    @Test
    void nearbyForeignReservationsDoNotBlockAnExactOrderOrTheFirstArrival() {
        Race race = new Race(SimTerrain.allLand(), true);
        ColonyOrderResult westOrder = race.order(race.west);
        ColonyOrderResult eastOrder = race.sim.orderColony(race.east, SITE_X + 1, ROW);
        assertTrue(eastOrder.success(), eastOrder.reason());
        assertEquals(SITE_X + 1, eastOrder.x());
        assertEquals(ROW, eastOrder.z());
        Army eastArmy = race.sim.army(eastOrder.armyId());
        march(race.sim, eastArmy, EAST_X - (SITE_X + SPACING));
        march(race.sim, race.sim.army(westOrder.armyId()), westOrder.distance());

        assertEquals(1, race.citiesAt(SITE_X));
        assertEquals(0, race.citiesAt(SITE_X + 1));
        assertEquals(ColonyExpedition.MAX_WAIT_MILLIS, race.sim.state.colonyExpeditions.get(eastArmy.id).waitMillis);
    }

    @Test
    void simultaneousArrivalsUseArmyOrderAndTheLoserLeavesProtectionOneTileAtATime() {
        Race race = new Race(SimTerrain.allLand(), true);
        // 让东队拿到较小军号，抵达后的现有遍历顺序决定建城。
        ColonyOrderResult eastOrder = race.order(race.east);
        ColonyOrderResult westOrder = race.order(race.west);
        Army westArmy = race.sim.army(westOrder.armyId());
        march(race.sim, race.sim.army(eastOrder.armyId()), eastOrder.distance() - 1);
        march(race.sim, westArmy, westOrder.distance() - 1);
        race.sim.state.marchSpeed = 1;
        race.sim.updateArmies();

        assertEquals(1, race.citiesAt(SITE_X));
        assertTrue(race.sim.polity(race.east).cityIds.stream().map(race.sim::city).anyMatch(city -> city.x == SITE_X));
        assertEquals(SITE_X, westArmy.x);
        ColonyExpedition loser = race.sim.state.colonyExpeditions.get(westArmy.id);
        assertEquals(0, loser.waitMillis);
        for (int step = 1; step <= SPACING; step++) {
            int x = westArmy.x;
            int z = westArmy.z;
            race.sim.updateArmies();
            assertEquals(1, Math.abs(westArmy.x - x) + Math.abs(westArmy.z - z));
            if (step < SPACING) {
                assertEquals(0, loser.waitMillis);
            }
        }
        assertEquals(ColonyExpedition.MAX_WAIT_MILLIS, loser.waitMillis);
        assertFalse(race.sim.site.foreignProtected(race.west, westArmy.x, westArmy.z));
        assertNull(race.sim.expansion.nextColonyStep(westArmy));
    }

    @Test
    void aDisconnectedSiteCannotRedirectAndRecallReturnsTheOriginalSupplies() {
        Race race = new Race((x, z) -> z == ROW && x != 390, true);
        City eastHome = race.sim.city(race.eastHome);
        int population = eastHome.population;
        int food = eastHome.food;
        int troops = eastHome.troops;
        ColonyOrderResult westOrder = race.order(race.west);
        ColonyOrderResult eastOrder = race.order(race.east);
        Army eastArmy = race.sim.army(eastOrder.armyId());
        int stepsHome = EAST_X - (SITE_X + SPACING);
        march(race.sim, eastArmy, stepsHome);
        march(race.sim, race.sim.army(westOrder.armyId()), westOrder.distance());

        assertEquals("开拓队无法在母城原供给范围内沿陆路抵达指定坐标",
                race.sim.expansion.redirect(race.east, eastArmy.id, OTHER_SITE_X, ROW));
        assertTrue(race.sim.expansion.alternatives(eastArmy.id).isEmpty());
        assertEquals("", race.sim.expansion.recall(race.east, eastArmy.id));
        assertNotEquals("", race.sim.expansion.recall(race.east, eastArmy.id));
        march(race.sim, eastArmy, stepsHome);
        assertEquals(population, eastHome.population);
        assertEquals(food, eastHome.food);
        assertEquals(troops, eastHome.troops);
        assertFalse(race.sim.state.colonyExpeditions.containsKey(eastArmy.id));
    }

    @Test
    void ordinaryModeKeepsSiteReservations() {
        Race race = new Race(SimTerrain.allLand(), false);
        race.order(race.west);
        assertFalse(race.sim.orderColony(race.east, SITE_X, ROW).success());
    }

    @Test
    void queuedExpansionWorksForBothKingdomsAndUsesAnUnclaimedSite() {
        Race race = new Race(SimTerrain.allLand(), true);
        race.sim.setPlayerPolity(race.west);
        race.sim.expansion.updateExpansion();
        assertTrue(race.sim.state.colonyExpeditions.isEmpty(), "开局没有分城令，双方都不应立即派队");

        race.sim.setColonyTarget(race.west, SITE_X, ROW);
        race.sim.orderExpand(race.westHome);
        race.sim.expansion.updateExpansion();
        assertEquals(1, race.sim.state.colonyExpeditions.size(), "玩家城的分城令应由日结派队");
        var westernOrder = race.sim.state.colonyExpeditions.entrySet().iterator().next();
        assertEquals(race.west, race.sim.army(westernOrder.getKey()).polityId);
        assertEquals(SITE_X, westernOrder.getValue().siteX);
        assertEquals(ROW, westernOrder.getValue().siteZ);

        race.sim.setColonyTarget(race.east, SITE_X, ROW);
        race.sim.orderExpand(race.eastHome);
        race.sim.expansion.updateExpansion();
        assertEquals(2, race.sim.state.cities.size());
        assertEquals(2, race.sim.state.colonyExpeditions.size());
        var easternOrder = race.sim.state.colonyExpeditions.entrySet().stream()
                .filter(entry -> race.sim.army(entry.getKey()).polityId == race.east).findFirst().orElseThrow().getValue();
        assertTrue(SiteSelector.squaredDistance(SITE_X, ROW, easternOrder.siteX, easternOrder.siteZ)
                >= (long) SPACING * SPACING, "日结派队应避开他国开拓队预留范围");
    }

    private static void march(SandboxSim sim, Army army, int steps) {
        for (int i = 0; i < steps; i++) {
            var step = sim.expansion.nextColonyStep(army);
            assertNotNull(step, "开拓队应能继续前进");
            army.x = step.x();
            army.z = step.z();
            sim.expansion.movedColony(army);
            sim.expansion.settleColonyArrival(army);
        }
    }

    private static final class Race {
        final SandboxSim sim;
        final int west;
        final int east;
        final int westHome;
        final int eastHome;

        Race(SimTerrain terrain, boolean trial) {
            sim = new SandboxSim(1L, 512, terrain);
            sim.setSettleMinDistance(SPACING);
            west = sim.foundPolity("西国", 0xFF00FF00);
            east = sim.foundPolity("东国", 0xFF0000FF);
            westHome = sim.foundCityForce(west, WEST_X, ROW, 200, "西城");
            eastHome = sim.foundCityForce(east, EAST_X, ROW, 200, "东城");
            sim.setTrialFrontier(trial);
        }

        ColonyOrderResult order(int polityId) {
            ColonyOrderResult result = sim.orderColony(polityId, SITE_X, ROW);
            assertTrue(result.success(), result.reason());
            assertEquals(SITE_X, result.x());
            assertEquals(ROW, result.z());
            return result;
        }

        long citiesAt(int x) {
            return sim.state.cities.values().stream().filter(city -> city.x == x && city.z == ROW).count();
        }
    }
}
