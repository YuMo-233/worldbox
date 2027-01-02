package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimStateRecord;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ColonyMigrationIdentityTest {
    private static final long SEED = 20261206L;
    private static final int HOME_X = 64;
    private static final int SITE_X = 178;
    private static final int Z = 128;
    private static final int POPULATION = 240;
    private static final int TRAVEL_FOOD = 24;
    private static final String REASON = "母城住房不足";

    @Test
    void familyGoesTogetherAndReturnsFromSaveWithTheSameIdentities() {
        assertResettledAfterReload(true);
    }

    @Test
    void familyFoundingAColonyAfterReloadDoesNotConsumeResidentIds() {
        assertResettledAfterReload(false);
    }

    @Test
    void legacyExpeditionRestoresWithAHeadcountAndNoIdentities() {
        Journey journey = depart(true);
        SimStateRecord saved = journey.sim.currentState();
        saved.dataVersion = 26;
        SandboxSim restored = reload(saved);
        ColonyExpedition expedition = restored.state.colonyExpeditions.get(journey.armyId);
        assertNotNull(expedition);
        assertTrue(expedition.residents.isEmpty());
        assertFalse(expedition.autonomous);
        assertEquals("", expedition.reason);
        assertEquals(3, expedition.population);

        restored.expansion.settleColonyArrival(restored.army(journey.armyId));
        assertEquals(POPULATION, restored.city(journey.homeId).population);
        assertEquals(saved.nextResidentId + 3, restored.nextResidentId());
        for (Resident passenger : journey.passengers) assertNull(restored.resident(passenger.id));
    }

    @Test
    void saveCannotAssignOneResidentToBothACityAndAnExpedition() {
        Journey journey = depart(true);
        SimStateRecord saved = journey.sim.currentState();
        saved.residents.add(saved.colonyExpeditions.getFirst().residents().getFirst());
        assertThrows(IllegalArgumentException.class, () -> reload(saved));
    }

    @Test
    void rejectedDepartureDoesNotRemoveAnyoneOrAllocateIds() {
        SandboxSim sim = new SandboxSim(SEED, 512);
        int home = foundHome(sim);
        List<Resident> before = sim.roster.residentsOf(home);
        int cursor = sim.nextResidentId();
        assertTrue(sim.roster.departExpedition(home, 3, Integer.MAX_VALUE).isEmpty());
        assertTrue(sim.roster.departExpedition(home, POPULATION, before.getLast().id).isEmpty());
        assertEquals(before, sim.roster.residentsOf(home));
        assertEquals(cursor, sim.nextResidentId());
    }

    private static void assertResettledAfterReload(boolean returning) {
        Journey journey = depart(returning);
        SimStateRecord saved = journey.sim.currentState();
        // 模拟档案的发号游标落后，并让还在城里的一人需要补齐。
        saved.nextResidentId = 1;
        saved.residents.removeFirst();
        SandboxSim restored = reload(saved);
        restored.setHomesteadCheck((x, z, population) -> x == SITE_X && z == Z && population == 3);
        ColonyExpedition expedition = restored.state.colonyExpeditions.get(journey.armyId);
        assertNotNull(expedition);
        assertTrue(expedition.autonomous);
        assertEquals(REASON, expedition.reason);
        assertEquals(returning, expedition.returning);
        assertEquals(3, expedition.residents.size());
        assertEquals(TRAVEL_FOOD, expedition.food);
        for (int i = 0; i < expedition.residents.size(); i++) {
            Resident passenger = expedition.residents.get(i);
            assertIdentity(journey.passengers.get(i), passenger);
            assertNull(restored.resident(passenger.id));
        }
        assertNotNull(restored.resident(journey.sim.nextResidentId()));

        int cursor = restored.nextResidentId();
        int homeFood = restored.city(journey.homeId).food;
        restored.expansion.settleColonyArrival(restored.army(journey.armyId));
        assertNull(restored.state.colonyExpeditions.get(journey.armyId));
        assertEquals(cursor, restored.nextResidentId());
        int destination = returning ? journey.homeId : restored.state.cities.values().stream()
                .filter(city -> city.x == SITE_X && city.z == Z).findFirst().orElseThrow().id;
        assertEquals(returning ? POPULATION : 3, restored.city(destination).population);
        assertEquals(returning ? homeFood + TRAVEL_FOOD : TRAVEL_FOOD, restored.city(destination).food);
        for (Resident passenger : journey.passengers) {
            Resident settled = restored.resident(passenger.id);
            assertNotNull(settled);
            assertEquals(destination, settled.cityId);
            assertIdentity(passenger, settled);
        }
    }

    private static Journey depart(boolean returning) {
        SandboxSim sim = new SandboxSim(SEED, 512);
        int homeId = foundHome(sim);
        var home = sim.city(homeId);
        List<Resident> roster = sim.roster.residentsOf(homeId);
        Resident initiator = roster.getLast();
        Resident coParent = roster.get(POPULATION - 10);
        Resident child = roster.get(POPULATION - 11);
        initiator.name = "江小禾";
        initiator.lastBirthDay = sim.day();
        child.name = "江小苗";
        child.parentA = initiator.id;
        child.parentB = coParent.id;

        List<Resident> passengers = sim.roster.departExpedition(homeId, 3, initiator.id);
        assertEquals(List.of(initiator, coParent, child), passengers);
        assertEquals(POPULATION - 3, home.population);
        assertEquals(initiator.id + 1, sim.nextResidentId());
        for (Resident passenger : passengers) assertNull(sim.resident(passenger.id));

        int armyId = sim.state.nextArmyId++;
        Army army = new Army(armyId, home.polityId, homeId, returning ? HOME_X : SITE_X, Z, 2, 0);
        army.settling = true;
        sim.state.armies.put(armyId, army);
        sim.state.colonyExpeditions.put(armyId, new ColonyExpedition(HOME_X, Z, 128, SITE_X, Z, 3, TRAVEL_FOOD,
                returning, 0, null, passengers, true, REASON));
        return new Journey(sim, homeId, armyId, passengers);
    }

    private static void assertIdentity(Resident expected, Resident actual) {
        assertEquals(expected.id, actual.id);
        assertEquals(expected.name, actual.name);
        assertEquals(expected.bornDay, actual.bornDay);
        assertEquals(expected.parentA, actual.parentA);
        assertEquals(expected.parentB, actual.parentB);
        assertEquals(expected.lastBirthDay, actual.lastBirthDay);
        assertEquals(expected.appearance.packed(), actual.appearance.packed());
    }

    private static int foundHome(SandboxSim sim) {
        int polity = sim.foundPolity("东", 0xFF00FF00);
        return sim.foundCityForce(polity, HOME_X, Z, POPULATION, "母城");
    }

    private static SandboxSim reload(SimStateRecord state) {
        SandboxSim sim = new SandboxSim(SEED, 512);
        sim.restoreState(SimStateRecord.decode(state.encode()));
        return sim;
    }

    private record Journey(SandboxSim sim, int homeId, int armyId, List<Resident> passengers) {}
}
