package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ColonyOrderResult;
import com.yumo233.worldbox.sim.SimTerrain;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class MaritimeColonizationTest {
    private static final int PORT_X = 54;
    private static final int LATITUDE = 64;
    private static final int LANDING_X = 66;

    private static final class Strait implements SimTerrain {
        boolean shoal;
        boolean blockedPortApproach;
        boolean blockedLanding;
        boolean bridge;

        @Override public boolean isSettleable(int x, int z) {
            if (blockedLanding && x >= 60 || blockedPortApproach && x == 52) return false;
            if (bridge && z == LATITUDE + 1) return true;
            return x < 55 || x >= 60;
        }

        @Override public boolean isNavigableWater(int x, int z) {
            return x >= 55 && x < 60 && (!shoal || x != 57) && (!bridge || z != LATITUDE + 1);
        }
    }

    private final Strait terrain = new Strait();
    private final SandboxSim sim = sandbox();
    private final int polity = sim.foundPolity("西岸", 0xff008833);
    private final City home = sim.city(sim.foundCityForce(polity, 48, LATITUDE, 80, "西港"));

    MaritimeColonizationTest() {
        sim.bindPlayerPolity("player", polity);
        sim.syncResidentDuties();
        home.wood = 100;
        home.food = 1_000;
    }

    private SandboxSim sandbox() {
        var result = new SandboxSim(481L, 128, terrain);
        result.setTrialFrontier(true);
        result.setSettleMinDistance(16);
        result.setMarchSpeed(1);
        result.setHarborCheck((id, x, z, waterX, waterZ) -> x == PORT_X && z == LATITUDE
                && waterX == PORT_X + 1 && waterZ == LATITUDE);
        return result;
    }

    @Test void needsARealHarborTimberAndAConnectedWaterway() {
        sim.setHarborCheck(null);
        assertFalse(order().success());
        sim.setHarborCheck((id, x, z, waterX, waterZ) -> true);
        home.wood = 0;
        assertFalse(order().success());
        home.wood = 100;
        home.food = 0;
        assertFalse(order().success());
        home.food = 1_000;
        terrain.shoal = true;
        assertFalse(order().success());
        assertTrue(sim.armies().isEmpty());
        assertEquals(100, home.wood);
        assertEquals(1_000, home.food);
        assertEquals(80, home.population);
    }

    @Test void inaccessibleHarborCannotLaunchAColony() {
        terrain.blockedPortApproach = true;
        assertFalse(order().success());
        assertEquals(100, home.wood);
        assertTrue(sim.armies().isEmpty());
    }

    @Test void leavesByLandWhenBridgeIsPassable() {
        terrain.bridge = true;
        var order = order();
        assertTrue(order.success(), order.reason());
        assertTrue(sim.state.colonyExpeditions.get(order.armyId()).voyage.isEmpty());
        assertEquals(100, home.wood);
    }

    @Test void loadedVoyageContinuesToLandAndDebitsGrainOnlyOnWater() {
        var survey = sim.surveyColonySite(polity, LANDING_X, LATITUDE);
        assertFalse(survey.candidates().isEmpty(), survey.reason());
        assertTrue(survey.candidates().getFirst().bySea());
        var order = order();
        assertTrue(order.success(), order.reason());
        assertEquals(survey.candidates().getFirst().food(), order.food());
        assertTrue(home.wood < 100);
        assertEquals(1_000 - order.food(), home.food);
        var voyage = sim.state.colonyExpeditions.get(order.armyId());
        var resident = voyage.residents.getFirst();
        for (int i = 0; i < 8; i++) sim.army.updateArmies();
        assertEquals(56, sim.army(order.armyId()).x);
        assertEquals(order.food() - 2, voyage.food);

        var loaded = sandbox();
        loaded.restoreState(sim.currentState());
        assertEquals(voyage.voyage, loaded.state.colonyExpeditions.get(order.armyId()).voyage);
        for (int i = 0; i < 20 && loaded.army(order.armyId()) != null; i++) loaded.army.updateArmies();
        assertEquals(2, loaded.cities().size());
        var colony = loaded.city(loaded.resident(resident.id).cityId);
        assertEquals(LANDING_X, colony.x);
        assertEquals(order.food() - 5, colony.food);
    }

    @Test void spoiledLandingSendsPassengersAndRemainingGrainHomeAcrossWater() {
        var order = order();
        assertTrue(order.success(), order.reason());
        var expedition = sim.state.colonyExpeditions.get(order.armyId());
        var resident = expedition.residents.getFirst();
        for (int i = 0; i < 11; i++) sim.army.updateArmies();
        assertEquals(59, sim.army(order.armyId()).x);
        assertEquals(order.food() - 5, expedition.food);
        terrain.blockedLanding = true;
        for (int i = 0; i < 20 && sim.army(order.armyId()) != null; i++) sim.army.updateArmies();
        assertEquals(1, sim.cities().size());
        assertEquals(80, home.population);
        assertEquals(home.id, sim.resident(resident.id).cityId);
        assertEquals(1_000 - 9, home.food);
        assertTrue(home.wood < 100);
    }

    private ColonyOrderResult order() {
        return sim.orderExactColony(polity, home.id, LANDING_X, LATITUDE);
    }
}
