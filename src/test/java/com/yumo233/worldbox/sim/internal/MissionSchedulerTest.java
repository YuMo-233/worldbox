package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.DevelopmentFocus;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.Mission.State;
import com.yumo233.worldbox.sim.Mission.Type;
import com.yumo233.worldbox.sim.SimStateRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MissionSchedulerTest {
    private static final long SEED = 481L;
    private static final int SIZE = 512;
    private static final int ROW = 200;
    private static final int HOME_X = 64;
    private static final int SITE_X = 208;
    private final SandboxSim sim = new SandboxSim(SEED, SIZE);
    private final int polity = sim.foundPolity("西岸", 0xff008833);
    private final int capital = sim.foundCityForce(polity, HOME_X, ROW, 80, "西京");

    @Test
    void populationReviewSetsFocusAndWaitsForExplicitDispatch() {
        Mission mission = sim.createMission(polity, Type.POPULATION_REVIEW, capital, -1, -1, 81);
        assertEquals(DevelopmentFocus.POPULATION, sim.city(capital).developmentFocus);
        assertEquals(State.ACTIVE, mission.state());
        assertThrows(IllegalArgumentException.class, () -> sim.dispatchMission(polity, mission.id()));
        sim.addResidents(capital, 1);
        sim.missions.tick();
        assertEquals(State.NEEDS_REVIEW, find(sim, mission.id()).state());
        assertTrue(sim.armies().isEmpty());

        int food = sim.city(capital).food;
        sim.city(capital).food = 0;
        var rejection = assertThrows(IllegalArgumentException.class, () -> sim.dispatchMission(polity, mission.id()));
        Mission retryable = find(sim, mission.id());
        assertEquals(rejection.getMessage(), retryable.report());
        assertEquals(State.NEEDS_REVIEW, retryable.state());
        assertTrue(sim.armies().isEmpty());
        sim.city(capital).food = food + 40;

        Mission dispatched = sim.dispatchMission(polity, mission.id());
        assertEquals(State.EN_ROUTE, dispatched.state());
        assertEquals(mission.id(), dispatched.id());
        assertNotNull(sim.army(dispatched.armyId()));
        assertThrows(IllegalArgumentException.class, () -> sim.dispatchMission(polity, mission.id()));
    }

    @Test
    void starvationIsVisibleWhileWaitingForPopulation() {
        sim.city(capital).food = 0;
        var m = sim.createMission(polity, Type.POPULATION_REVIEW, capital, -1, -1, 100);
        assertTrue(m.report().contains("粮仓见底"));
        assertEquals(State.ACTIVE, m.state());
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void newestEligibleAutoDispatchWinsAndGoesEast() {
        Mission older = sim.createMission(polity, Type.AUTO_EXPANSION, capital, SITE_X, ROW, 80);
        Mission newer = sim.createMission(polity, Type.AUTO_EXPANSION, capital, SIZE, 0, 80);
        sim.missions.tick();

        Mission result = find(sim, newer.id());
        assertEquals(State.EN_ROUTE, result.state());
        assertTrue(result.x() > HOME_X);
        assertEquals(State.ACTIVE, find(sim, older.id()).state());
        assertEquals(1, sim.armies().size());
    }

    @Test
    void manualDispatchIsTrackedAcrossPauseAndSaveUntilLanding() {
        var order = sim.orderColony(polity, SITE_X, ROW);
        assertTrue(order.success(), order.reason());
        Mission tracked = sim.missions(polity).getFirst();
        assertEquals(tracked, sim.trackExpansion(polity, order));
        var snapshot = sim.snapshot();
        Mission paused = sim.pauseMission(polity, tracked.id());
        assertEquals(State.EN_ROUTE, snapshot.missions(polity).getFirst().state());

        SandboxSim restored = reload(sim);
        assertEquals(paused, find(restored, tracked.id()));
        restored.updateArmies();
        assertEquals(HOME_X, restored.army(order.armyId()).x);
        assertEquals(State.EN_ROUTE, restored.resumeMission(polity, tracked.id()).state());
        marchUntilGone(restored, order.armyId());
        Mission landed = find(restored, tracked.id());
        assertEquals(State.COMPLETED, landed.state());
        assertTrue(landed.report().contains("已建立"));
        assertTrue(landed.revision() > paused.revision());
        assertEquals(2, restored.polity(polity).cityIds.size());
    }

    @Test
    void waitingExpeditionReportsRedirectAndReturnsAsFailureWhenRecalled() {
        int rival = sim.foundPolity("东岸", 0xff3344ff);
        sim.foundCityForce(rival, 320, ROW, 80, "东京");
        sim.setTrialFrontier(true);
        sim.setMarchSpeed(8);
        var slow = sim.orderColony(polity, SITE_X, ROW);
        var fast = sim.orderColony(rival, SITE_X, ROW);
        assertTrue(slow.success(), slow.reason());
        assertTrue(fast.success(), fast.reason());
        int slowMission = sim.missions(polity).getFirst().id();
        for (int day = 0; day < 50 && sim.waitingArmy(polity) == 0; day++) sim.updateArmies();
        assertEquals(State.NEEDS_REVIEW, find(sim, slowMission).state());
        assertEquals(State.COMPLETED, sim.missions(rival).getFirst().state());

        SandboxSim restored = reload(sim);
        restored.setTrialFrontier(true);
        var site = restored.frontierWait(polity).sites().getFirst();
        assertEquals("", restored.redirectColony(polity, slow.armyId(), site.x(), site.z()));
        Mission redirected = find(restored, slowMission);
        assertEquals(State.REDIRECTED, redirected.state());
        assertEquals(site.x(), redirected.x());
        assertEquals(site.z(), redirected.z());
        marchUntilGone(restored, slow.armyId());
        assertEquals(State.COMPLETED, find(restored, slowMission).state());

        assertEquals("", sim.recallColony(polity, slow.armyId()));
        marchUntilGone(sim, slow.armyId());
        assertEquals(State.FAILED, find(sim, slowMission).state());
    }

    @Test
    void guardFloorSurvivesReloadSupportsControlsAndEnforcesOwnership() {
        int rival = sim.foundPolity("东岸", 0xff3344ff);
        City city = sim.city(capital);
        city.troops = 20;
        Mission floor = sim.createMission(polity, Type.GARRISON_FLOOR, capital, 0, 0, 18);
        assertThrows(IllegalArgumentException.class, () -> sim.cancelMission(rival, floor.id()));
        assertTrue(sim.missions(rival).isEmpty());
        assertThrows(IllegalArgumentException.class, () -> sim.spawnArmy(capital, 3));
        assertFalse(sim.orderColony(polity, SITE_X, ROW).success());

        sim.adjustMission(polity, floor.id(), 17);
        SandboxSim restored = reload(sim);
        assertThrows(IllegalArgumentException.class, () -> restored.spawnArmy(capital, 4));
        assertEquals(State.PAUSED, restored.pauseMission(polity, floor.id()).state());
        assertNotNull(restored.army(restored.spawnArmy(capital, 4)));
        assertEquals(State.ACTIVE, restored.resumeMission(polity, floor.id()).state());
        assertThrows(IllegalArgumentException.class, () -> restored.spawnArmy(capital, 1));
        assertEquals(State.CANCELLED, restored.cancelMission(polity, floor.id()).state());
        assertNotNull(restored.army(restored.spawnArmy(capital, 1)));
    }

    @Test
    void cancellingAPausedExpeditionReturnsItsPeopleAndKeepsTheCancelledReport() {
        Mission mission = sim.createMission(polity, Type.EXPANSION, capital, -1, -1, 0);
        sim.updateArmies();
        sim.pauseMission(polity, mission.id());
        Mission cancelled = sim.cancelMission(polity, mission.id());

        SandboxSim restored = reload(sim);
        assertTrue(restored.state.colonyExpeditions.get(mission.armyId()).returning);
        marchUntilGone(restored, mission.armyId());
        assertEquals(80, restored.city(capital).population);
        assertEquals(State.CANCELLED, cancelled.state());
        assertEquals(cancelled, find(restored, mission.id()));
    }

    @Test
    void v22HasNoMissionsButStillRestoresTheOriginalExpedition() {
        var order = sim.orderColony(polity, SITE_X, ROW);
        assertTrue(order.success(), order.reason());
        SimStateRecord old = sim.currentState();
        old.dataVersion = 22;
        SandboxSim restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(old.encode()));

        assertTrue(restored.missions(polity).isEmpty());
        assertTrue(restored.army(order.armyId()).settling);
    }

    private Mission find(SandboxSim current, int id) {
        return current.missions(polity).stream().filter(m -> m.id() == id).findFirst().orElseThrow();
    }

    private static SandboxSim reload(SandboxSim previous) {
        SandboxSim restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(previous.currentState().encode()));
        return restored;
    }

    private static void marchUntilGone(SandboxSim current, int armyId) {
        current.setMarchSpeed(8);
        for (int day = 0; day < 80 && current.army(armyId) != null; day++) current.updateArmies();
        assertNull(current.army(armyId));
    }
}
