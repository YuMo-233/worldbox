package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.google.gson.Gson;
import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import java.util.Arrays;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class WorldProgressSaveTest {
    private static final long SEED = 42L;
    private static final int SIZE = 256;

    @Test
    void restoreKeepsWildlifePhaseAttackDayAlertAndExpansionRequest() {
        var sim = new SandboxSim(SEED, SIZE);
        City city = foundCity(sim);
        sim.tick();
        assertEquals(1L, sim.state.creatureTicks);
        sim.state.lastAttackDay.put(city.polityId, sim.day());
        sim.state.alertCityId = city.id;
        sim.state.alertUntilDay = sim.day() + SimRules.STRATEGIC_ALERT_WINDOW_DAYS;
        sim.state.lastAlertDay = sim.day();
        sim.orderExpand(city.id);
        var saved = sim.currentState();
        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(saved.encode()));

        assertEquals(SimStateRecord.WORLD_PROGRESS_VERSION, saved.dataVersion);
        assertEquals(saved.worldProgress, restored.currentState().worldProgress);
        restored.tick();
        assertEquals(saved.worldProgress.creatureTicks() + 1, restored.state.creatureTicks);

        restored.resetToEmpty();
        assertEquals(SimStateRecord.WorldProgress.EMPTY, restored.currentState().worldProgress);
        assertEquals(SimStateRecord.SANDBOX_VERSION, restored.currentState().dataVersion);
    }

    @Test
    void keepsInjuriesAndSocialStateForCityResidentsAndPassengers() {
        var sim = new SandboxSim(SEED, SIZE);
        City city = foundCity(sim);
        var roster = sim.residentsOf(city.id);
        var wounded = roster.getFirst();
        var leaving = roster.getLast();
        wounded.hazardHealth = 14.25f;
        leaving.hazardHealth = 6.5f;
        wounded.socialCode = 0x1020304L;
        leaving.socialCode = 0x1020304050607080L;
        var passengers = List.of(leaving);
        sim.roster.departExpedition(city.id, passengers);
        int armyId = sim.state.nextArmyId++;
        sim.state.armies.put(armyId, new Army(armyId, city.polityId, city.id, city.x, city.z, 1, 0));
        var expedition = new ColonyExpedition(city.x, city.z, 30, city.x + 2, city.z,
                1, 2, false, 2, null, passengers, true, "");
        expedition.voyage = List.of(new SiteSelector.Point(city.x + 1, city.z),
                new SiteSelector.Point(city.x + 2, city.z));
        sim.state.colonyExpeditions.put(armyId, expedition);
        var saved = sim.currentState();
        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(saved.encode()));

        assertEquals(Map.of(wounded.id, new SimStateRecord.ResidentProgress(14.25f, wounded.socialCode),
                leaving.id, new SimStateRecord.ResidentProgress(6.5f, leaving.socialCode)), saved.residentProgress);
        assertEquals(14.25f, restored.resident(wounded.id).hazardHealth);
        assertEquals(wounded.socialCode, restored.resident(wounded.id).socialCode);
        var restoredPassenger = restored.state.colonyExpeditions.get(armyId).residents.getFirst();
        assertEquals(6.5f, restoredPassenger.hazardHealth);
        assertEquals(leaving.socialCode, restoredPassenger.socialCode);
        assertEquals(expedition.voyage, restored.state.colonyExpeditions.get(armyId).voyage);
        assertEquals(SimHazardRules.RESIDENT_ENV_HEALTH, restored.resident(roster.get(1).id).hazardHealth);

        saved.colonyVoyages.put(armyId, List.of(new SimStateRecord.VoyagePoint(city.x + 2, city.z)));
        restored.restoreState(SimStateRecord.decode(saved.encode()));
        assertTrue(restored.state.colonyExpeditions.get(armyId).voyage.isEmpty());

        saved.colonyVoyages.put(armyId, List.of(new SimStateRecord.VoyagePoint(city.x + 1, city.z),
                new SimStateRecord.VoyagePoint(city.x + 2, city.z)));
        saved.dataVersion = SimStateRecord.REALM_VERSION;
        restored.restoreState(SimStateRecord.decode(saved.encode()));
        assertEquals(SimHazardRules.RESIDENT_ENV_HEALTH, restored.resident(wounded.id).hazardHealth);
        assertEquals(0L, restored.resident(wounded.id).socialCode);
        assertEquals(SimHazardRules.RESIDENT_ENV_HEALTH,
                restored.state.colonyExpeditions.get(armyId).residents.getFirst().hazardHealth);
        assertEquals(0L, restored.state.colonyExpeditions.get(armyId).residents.getFirst().socialCode);
        assertTrue(restored.state.colonyExpeditions.get(armyId).voyage.isEmpty());
    }

    @Test
    void keepsTheIdentityOfAZeroPopulationCityInBinaryAndJson() {
        var sim = new SandboxSim(SEED, SIZE);
        City city = foundCity(sim);
        sim.state.residentsByCity.get(city.id).clear();
        sim.roster.syncPopulation(city.id);
        var saved = sim.currentState();
        var gson = new Gson();
        var binary = SimStateRecord.decode(saved.encode());
        var json = gson.fromJson(gson.toJson(saved), SimStateRecord.class);
        var restored = new SandboxSim(SEED, SIZE);
        for (var snapshot : List.of(binary, json)) {
            assertEquals(0, snapshot.cities.getFirst().population());
            restored.restoreState(snapshot);
            assertEquals(0, restored.city(city.id).population);
            assertEquals(city.polityId, restored.city(city.id).polityId);
            assertTrue(restored.polity(city.polityId).cityIds.contains(city.id));
            assertTrue(restored.residentsOf(city.id).isEmpty());
        }
    }

    @Test
    void queuedDisastersResumeInOrderAndKeepCooldownAndAnnualBudget() {
        var sim = new SandboxSim(SEED, SIZE);
        City city = foundCity(sim);
        sim.setAutoDisasterEnabled(true);
        for (int day = 1; day <= 150; day++) {
            sim.state.day = day;
            sim.autoDisasters.tick(sim, day);
        }
        var progress = sim.currentState().worldProgress.disasters();
        assertEquals(SimRules.DISASTER_AUTO_MAX_PER_YEAR, progress.triggeredThisYear());
        assertEquals(SimRules.DISASTER_AUTO_MAX_PER_YEAR, progress.pending().size());
        assertEquals(progress.pending().getLast().day(), progress.lastHitDays().get(city.id).longValue());

        var restored = new SandboxSim(SEED, SIZE);
        restored.setAutoDisasterEnabled(true);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        assertEquals(progress, restored.currentState().worldProgress.disasters());
        assertEquals(progress.pending(), restored.drainAutoDisasters());
        assertTrue(restored.drainAutoDisasters().isEmpty());
        sim.drainAutoDisasters();
        for (int day = 151; day < SimRules.DAYS_PER_YEAR; day++) {
            restored.state.day = day;
            restored.autoDisasters.tick(restored, day);
            sim.state.day = day;
            sim.autoDisasters.tick(sim, day);
        }
        assertTrue(restored.drainAutoDisasters().isEmpty());
        for (int day = SimRules.DAYS_PER_YEAR; day < SimRules.DAYS_PER_YEAR + 100; day++) {
            sim.state.day = restored.state.day = day;
            sim.autoDisasters.tick(sim, day);
            restored.autoDisasters.tick(restored, day);
        }
        assertEquals(sim.currentState().worldProgress.disasters(), restored.currentState().worldProgress.disasters());
        assertFalse(restored.drainAutoDisasters().isEmpty());

        restored.resetToEmpty();
        assertEquals(SimStateRecord.DisasterProgress.EMPTY, restored.currentState().worldProgress.disasters());
        assertTrue(restored.autoDisasterEnabled());
    }

    @Test
    void grainShipmentsPreserveReturningCargoEvenIfOriginCityIsGone() {
        var sim = new SandboxSim(SEED, SIZE);
        City city = foundCity(sim);
        var shipment = new GrainShipment(city.id + 1, city.polityId, city.id, city.polityId,
                city.x, city.z, 25, true, true);
        sim.state.diplomacy.grainShipments.restore(List.of(shipment));
        var saved = SimStateRecord.decode(sim.currentState().encode());
        assertEquals(SimStateRecord.WORLD_PROGRESS_VERSION, saved.dataVersion);
        assertEquals(List.of(shipment), saved.grainShipments);

        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(saved);
        assertEquals(List.of(shipment), restored.state.diplomacy.grainShipments.snapshot());
        restored.resetToEmpty();
        assertTrue(restored.currentState().grainShipments.isEmpty());

        saved.dataVersion = SimStateRecord.REALM_VERSION;
        assertTrue(SimStateRecord.decode(saved.encode()).grainShipments.isEmpty());
    }

    @Test
    void restoresDomesticSheepAndDefaultsOlderCreaturesToWild() {
        var sim = new SandboxSim(SEED, SIZE);
        City city = foundCity(sim);
        sim.state.creatures.restoreCreature(1, CreatureSpecies.SHEEP, city.x, city.z, 8.0f,
                CreatureState.IDLE, 0, 0, sim.day(), city.id);
        var saved = sim.currentState();
        assertEquals(SimStateRecord.WORLD_PROGRESS_VERSION, saved.dataVersion);
        assertEquals(city.id, saved.creatures.getFirst().herdCityId());

        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(SimStateRecord.decode(saved.encode()));
        assertEquals(city.id, restored.currentState().creatures.getFirst().herdCityId());

        saved.dataVersion = SimStateRecord.REALM_VERSION;
        restored.restoreState(SimStateRecord.decode(saved.encode()));
        assertEquals(0, restored.currentState().creatures.getFirst().herdCityId());
    }

    @Test
    void v31KeepsRealmBlockAndDefaultsWorldProgress() {
        var sim = new SandboxSim(SEED, SIZE);
        City city = foundCity(sim);
        sim.tick();
        sim.state.manpowerDebt.put(city.id, 3);
        var saved = sim.currentState();
        byte[] current = saved.encode();
        assertThrows(IllegalArgumentException.class, () -> SimStateRecord.decode(Arrays.copyOf(current, current.length - 1)));

        saved.dataVersion = SimStateRecord.REALM_VERSION;
        byte[] legacy = saved.encode();
        var decoded = SimStateRecord.decode(legacy);
        assertArrayEquals(legacy, decoded.encode());
        assertEquals(3, decoded.manpowerDebt.get(city.id).intValue());
        assertEquals(SimStateRecord.WorldProgress.EMPTY, decoded.worldProgress);

        sim.restoreState(decoded);
        assertEquals(SimStateRecord.WorldProgress.EMPTY, sim.currentState().worldProgress);
        assertEquals(SimStateRecord.REALM_VERSION, sim.currentState().dataVersion);
    }

    private static City foundCity(SandboxSim sim) {
        int polity = sim.foundPolity("河国", 0xff223344);
        return sim.city(sim.foundCityForce(polity, 128, 128, 40, "河港"));
    }
}
