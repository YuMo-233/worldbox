package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.CityTrend.Cause;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import org.junit.jupiter.api.Test;

import java.util.List;
import java.util.stream.LongStream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class CityTrendTest {
    private static final long SEED = 20261206L;

    @Test
    void rollsBySimulationDayAndSnapshotsKeepTheirOwnWindow() {
        SandboxSim sim = new SandboxSim(SEED, 256);
        City city = foundCity(sim, "甲国", 128, 12);
        assertTrue(sim.cityTrends(city.polityId).getFirst().days().isEmpty());

        sim.tick();
        var snapshot = sim.snapshot();
        CityTrend.Day first = snapshot.cityTrends(city.polityId).getFirst().days().getFirst();
        assertEquals(1L, first.day());
        assertEquals(12, first.foodProduced());
        assertEquals((int) Math.floor(12 * SimRules.FOOD_CONSUMPTION_PER_CAPITA), first.foodConsumed());
        assertEquals(city.population, first.population());
        assertEquals(city.food, first.food());
        assertEquals(city.troops, first.garrison());
        assertTrue(first.causes().contains(Cause.FOUNDED));
        assertThrows(UnsupportedOperationException.class, () -> first.causes().clear());

        for (int i = 0; i < 34; i++) sim.tick();
        List<CityTrend.Day> current = sim.cityTrends(city.polityId).getFirst().days();
        assertEquals(LongStream.rangeClosed(6, 35).boxed().toList(),
                current.stream().map(CityTrend.Day::day).toList());
        assertEquals(List.of(first), snapshot.cityTrends(city.polityId).getFirst().days());
        assertTrue(sim.cityTrends(999).isEmpty());
    }

    @Test
    void actualLossesAppearOnceAndDoNotImplyFamine() {
        SandboxSim sim = new SandboxSim(SEED, 256);
        City city = foundCity(sim, "甲国", 128, 12);
        sim.tick();
        sim.removeResident(sim.residentsOf(city.id).getFirst().id);
        sim.removeResidents(city.id, 1, "战死");
        sim.removeResidents(city.id, 1, "被野兽咬死");
        sim.tick();
        var reasons = sim.cityTrends(city.polityId).getFirst().days().getLast().causes();
        assertTrue(reasons.containsAll(List.of(Cause.RESIDENT_DEATH, Cause.BATTLE_LOSS, Cause.BEAST_LOSS)));
        assertTrue(!reasons.contains(Cause.FAMINE));
        sim.tick();
        assertTrue(!sim.cityTrends(city.polityId).getFirst().days().getLast().causes().contains(Cause.RESIDENT_DEATH));
    }

    @Test
    void expansionAndNewCityAreRecordedOnTheSameDay() {
        SandboxSim sim = new SandboxSim(SEED, 256);
        City mother = foundCity(sim, "甲国", 128, 200);
        sim.setSettleMinDistance(60);
        sim.orderExpand(mother.id);
        sim.setColonyTarget(mother.polityId, 208, 128);

        sim.tick();

        var trends = sim.cityTrends(mother.polityId);
        assertEquals(2, trends.size());
        CityTrend.Day home = trends.getFirst().days().getFirst();
        CityTrend.Day founded = trends.getLast().days().getFirst();
        assertEquals(sim.day(), home.day());
        assertEquals(sim.day(), founded.day());
        assertTrue(home.causes().contains(Cause.EXPANSION));
        assertEquals(List.of(Cause.FOUNDED, Cause.EXPANSION), founded.causes());
        assertEquals(0, founded.foodProduced());
        assertEquals(0, founded.foodConsumed());
    }

    @Test
    void capturedCityDoesNotRevealThePreviousOwnersHistory() {
        SandboxSim sim = new SandboxSim(SEED, 256);
        City captured = foundCity(sim, "甲国", 48, 12);
        City attacker = foundCity(sim, "乙国", 208, 12);
        int formerOwner = captured.polityId;
        sim.tick();
        sim.captureCity(captured, new Army(1, attacker.polityId, attacker.id, captured.x, captured.z, 3, captured.id));
        sim.tick();

        assertTrue(sim.cityTrends(formerOwner).isEmpty());
        CityTrend report = sim.snapshot().cityTrends(attacker.polityId).stream()
                .filter(city -> city.cityId() == captured.id).findFirst().orElseThrow();
        assertEquals(List.of(2L), report.days().stream().map(CityTrend.Day::day).toList());
        assertTrue(report.days().getFirst().causes().contains(Cause.OWNERSHIP_CHANGED));
    }

    @Test
    void saveRoundTripKeepsShortageAndOldSavesStartWithAnEmptyHistory() {
        SimTerrain dry = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public double foodYield(int x, int z) { return 0.5; }
        };
        SandboxSim sim = new SandboxSim(SEED, 256, dry);
        City city = foundCity(sim, "甲国", 128, 12);
        city.food = 0;
        sim.tick();
        List<CityTrend> original = sim.cityTrends(city.polityId);
        CityTrend.Day shortage = original.getFirst().days().getFirst();
        assertEquals(shortage.foodProduced() - shortage.foodConsumed(), shortage.food());
        assertTrue(shortage.food() < 0);
        assertTrue(shortage.causes().contains(Cause.FAMINE));

        SandboxSim restored = new SandboxSim(SEED, 256, dry);
        SimStateRecord state = sim.currentState();
        restored.restoreState(SimStateRecord.decode(state.encode()));
        assertEquals(original, restored.cityTrends(city.polityId));

        state.dataVersion = 23;
        restored.restoreState(SimStateRecord.decode(state.encode()));
        assertNotNull(restored.city(city.id));
        assertTrue(restored.cityTrends(city.polityId).getFirst().days().isEmpty());
        restored.tick();
        assertEquals(2L, restored.cityTrends(city.polityId).getFirst().days().getFirst().day());
    }

    @Test void trialOnlyCountsDeliveredFoodOnceAcrossReload() {
        SandboxSim sim = new SandboxSim(SEED, 256);
        City city = foundCity(sim, "甲国", 128, 80);
        sim.setTrialFrontier(true);
        city.food = 100;
        sim.tick();
        assertEquals(36, city.food);
        assertEquals(0, sim.cityTrends(city.polityId).getFirst().days().getLast().foodProduced());
        assertTrue(sim.deliverFood(city.id, 48, false));
        assertTrue(sim.deliverFood(city.id, 16, true));
        assertEquals(100, city.food);
        var saved = sim.currentState();
        var loaded = new SandboxSim(SEED, 256);
        loaded.restoreState(SimStateRecord.decode(saved.encode()));
        loaded.setTrialFrontier(true);
        loaded.tick();
        var last = loaded.cityTrends(city.polityId).getFirst().days().getLast();
        assertEquals(64, last.foodProduced());
        assertEquals(36, last.food());
        assertTrue(last.causes().containsAll(List.of(Cause.CROP_HARVEST, Cause.HUNT)));
        loaded.tick();
        assertEquals(0, loaded.cityTrends(city.polityId).getFirst().days().getLast().foodProduced());
        assertTrue(loaded.city(city.id).food < 0);
        saved.dataVersion = 24;
        assertTrue(SimStateRecord.decode(saved.encode()).deliveries.isEmpty());
    }

    private static City foundCity(SandboxSim sim, String polityName, int x, int population) {
        int polity = sim.foundPolity(polityName, 0xFF00FF00);
        return sim.city(sim.foundCityForce(polity, x, 128, population, polityName + "城"));
    }
}
