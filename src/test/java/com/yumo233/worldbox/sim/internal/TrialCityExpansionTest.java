package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SiteResources;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TrialCityExpansionTest {
    private static final String PLAYER = "00000000-0000-0000-0000-000000000481";
    private static final int POPULATION = 80;
    private static final SimTerrain WOODED_PLAIN = new SimTerrain() {
        @Override public boolean isSettleable(int x, int z) { return true; }
        @Override public SiteResources siteResources(int x, int z) { return new SiteResources(3, 60, 0); }
    };

    private final SandboxSim sim = newSim();
    private final int polity = sim.foundPolity("西岸", 0xff008833);
    private final int defend = sim.foundCityForce(polity, 160, 256, POPULATION, "石门城");
    private final int expand = sim.foundCityForce(polity, 352, 256, POPULATION, "松林城");

    TrialCityExpansionTest() {
        sim.setTrialFrontier(true);
        sim.bindPlayerPolity(PLAYER, polity);
        sim.setCityPolicy(defend, CityPolicy.DEFEND);
        sim.setCityPolicy(expand, CityPolicy.EXPAND);
        sim.syncResidentDuties();
        for (City city : sim.cities()) {
            city.wood = 0;
            city.stone = 10;
        }
    }

    @Test void onlyTheExpandingCitySendsAnAutonomousExpedition() {
        checkOnCityDay(sim, defend);
        assertNoDeparture(sim);

        checkOnCityDay(sim, expand);

        var team = assertDeparture(sim, expand, true);
        assertEquals(POPULATION, sim.city(defend).population);
        assertEquals(POPULATION, sim.city(expand).population + team.population);
        assertTrue(team.reason.contains("家乡缺木料"), team.reason);
        assertPolicies(sim);
    }

    @Test void realmPauseSurvivesReloadAndResumingUsesTheSavedCityPolicies() {
        sim.polity(polity).expansionPaused = true;
        checkOnCityDay(sim, expand);
        assertNoDeparture(sim);

        SandboxSim restored = reload(sim);
        assertEquals(polity, restored.playerPolityId(PLAYER));
        assertTrue(restored.polity(polity).expansionPaused);
        assertPolicies(restored);
        checkOnCityDay(restored, expand);
        assertNoDeparture(restored);

        var refused = restored.orderPlayerExpansion(polity, defend, false);
        assertFalse(refused.success());
        assertTrue(refused.reason().contains("王国已暂停外出建城"), refused.reason());
        assertNoDeparture(restored);

        restored.polity(polity).expansionPaused = false;
        checkOnCityDay(restored, defend);
        assertNoDeparture(restored);
        checkOnCityDay(restored, expand);
        assertDeparture(restored, expand, true);
        assertPolicies(restored);
    }

    @Test void aNamedOrderCanDispatchTheDefendingCityWithoutChangingEitherPolicy() {
        checkOnCityDay(sim, defend);
        assertNoDeparture(sim);

        var order = sim.orderPlayerExpansion(polity, defend, false);

        assertTrue(order.success(), order.reason());
        assertEquals(defend, order.sourceCityId());
        var team = assertDeparture(sim, defend, false);
        assertEquals(POPULATION, sim.city(defend).population + team.population);
        assertEquals(POPULATION, sim.city(expand).population);
        assertPolicies(sim);

        SandboxSim restored = reload(sim);
        assertDeparture(restored, defend, false);
        assertPolicies(restored);
    }

    @Test void surveyedDestinationAndOneTimeCostsSurviveReloadThroughArrival() {
        sim.setSettleMinDistance(60);
        var mother = sim.city(defend);
        int food = mother.food, troops = mother.troops;
        var tooFar = sim.surveyColonySite(polity, 160, 352);
        assertTrue(tooFar.candidates().isEmpty());
        assertTrue(tooFar.reason().contains("超出供给范围"), tooFar.reason());
        assertNoDeparture(sim);
        var survey = sim.surveyColonySite(polity, 160, 336);
        assertFalse(survey.candidates().isEmpty(), survey.reason());
        var preview = survey.candidates().getFirst();
        assertEquals(defend, preview.cityId());
        assertEquals(160, preview.landing().x());
        assertEquals(336, preview.landing().z());
        assertNoDeparture(sim);
        var order = sim.orderColony(polity, 160, 336);
        assertTrue(order.success(), order.reason());
        assertEquals(preview.cityId(), order.sourceCityId());
        assertEquals(preview.migrants(), order.population());
        assertEquals(preview.food(), order.food());
        assertEquals(preview.escort(), order.escortStrength());
        sim.army.updateArmies();
        var restored = reload(sim);
        var team = assertDeparture(restored, defend, false);
        assertEquals(160, team.siteX);
        assertEquals(336, team.siteZ);
        restored.setMarchSpeed(8);
        restored.setSpeed(8);
        for (int step = 0; step < 100 && restored.army(order.armyId()) != null; step++) {
            restored.army.updateArmies();
        }
        assertTrue(restored.state.colonyExpeditions.isEmpty());
        assertEquals(3, restored.cities().size());
        var founded = restored.cities().stream().filter(c -> c.x == 160 && c.z == 336).findFirst().orElseThrow();
        assertEquals(polity, founded.polityId);
        assertEquals(preview.migrants(), founded.population);
        assertEquals(POPULATION - preview.migrants(), restored.city(defend).population);
        assertEquals(food - preview.food(), restored.city(defend).food);
        assertEquals(troops - preview.escort(), restored.city(defend).troops);
        assertEquals(POPULATION, restored.city(expand).population);
        assertPolicies(restored);
    }

    private static SandboxSim newSim() {
        SandboxSim result = new SandboxSim(481L, 512, WOODED_PLAIN);
        result.setHomesteadCheck((x, z, people) -> true);
        return result;
    }

    private static SandboxSim reload(SandboxSim before) {
        SandboxSim restored = newSim();
        restored.restoreState(SimStateRecord.decode(before.currentState().encode()));
        // 读档会重置世界提供的地形检查，和实际挂载世界时一样重新绑定。
        restored.setHomesteadCheck((x, z, people) -> true);
        return restored;
    }

    private static void checkOnCityDay(SandboxSim target, int cityId) {
        // 两城轮到的日子不同，确保每次实际经过指定城市的检查窗。
        long firstDay = Math.max(12L, target.day() + 1);
        target.state.day = firstDay + Math.floorMod(-firstDay - cityId, 6L);
        target.updateExpansion();
    }

    private static void assertNoDeparture(SandboxSim target) {
        assertEquals(2, target.cities().size());
        assertTrue(target.armies().isEmpty());
        assertTrue(target.state.colonyExpeditions.isEmpty());
    }

    private static ColonyExpedition assertDeparture(SandboxSim target, int cityId, boolean autonomous) {
        assertEquals(2, target.cities().size());
        assertEquals(1, target.armies().size());
        var army = target.armies().iterator().next();
        assertTrue(army.settling);
        assertEquals(cityId, army.homeCityId);
        assertEquals(1, target.state.colonyExpeditions.size());
        var team = target.state.colonyExpeditions.get(army.id);
        assertNotNull(team);
        assertEquals(autonomous, team.autonomous);
        return team;
    }

    private void assertPolicies(SandboxSim target) {
        assertEquals(CityPolicy.DEFEND, target.city(defend).policy);
        assertEquals(CityPolicy.EXPAND, target.city(expand).policy);
    }
}
