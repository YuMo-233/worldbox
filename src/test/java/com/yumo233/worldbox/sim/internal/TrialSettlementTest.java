package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.HousingCapacity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimHazardRules.Kind;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimWorldProbe;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TrialSettlementTest {
    private static final class TestWorld implements SimWorldProbe {
        private record Column(int x, int z) {}

        private final Set<Column> campfires = new HashSet<>();
        private final Set<Column> fires = new HashSet<>();

        @Override public Kind hazardAt(int x, int z) {
            return campfires.contains(new Column(x, z)) ? Kind.FIRE : settlementHazardAt(x, z);
        }

        @Override public Kind settlementHazardAt(int x, int z) {
            return fires.contains(new Column(x, z)) ? Kind.FIRE : Kind.SAFE;
        }
    }

    @Test void surveyedHousingOnlyAcceptsResidentsIntoFinishedSpace() {
        TestWorld world = new TestWorld();
        SandboxSim sim = trial(SimTerrain.allLand(), world);
        int nation = sim.foundPolity("河岸", 0xff008833);
        City receiver = sim.city(sim.foundCityForce(nation, 192, 256, 29, "西城"));
        City origin = sim.city(sim.foundCityForce(nation, 256, 256, 30, "东城"));
        origin.policy = CityPolicy.DEFEND;
        world.fires.add(new TestWorld.Column(origin.x, origin.z));
        receiver.food = 10 * receiver.population;
        int homesToFitAnotherResident = Math.ceilDiv(receiver.population + 1, HousingCapacity.PER_HOME);
        sim.life().setCompletedHomes(receiver.id, homesToFitAnotherResident - 1);
        // Keep existing parents inside their cooldown on both days.
        sim.residentsOf(receiver.id).forEach(person -> person.lastBirthDay = sim.day());
        List<Integer> receiverIds = residentIds(sim, receiver);
        int migrant = sim.residentsOf(origin.id).getLast().id;
        int nextId = sim.nextResidentId();

        harvestAndTick(sim, receiver);
        assertEquals(receiverIds, residentIds(sim, receiver));
        assertEquals(origin.id, sim.resident(migrant).cityId);

        sim.life().completeHome(receiver.id);
        harvestAndTick(sim, receiver);
        assertEquals(30, receiver.population);
        assertEquals(29, origin.population);
        assertEquals(receiver.id, sim.resident(migrant).cityId);
        assertTrue(residentIds(sim, receiver).containsAll(receiverIds));
        assertEquals(nextId, sim.nextResidentId());
    }

    @Test void crowdedCityCanHaveAFirstChildAndMustWaitForTheNextBirthWindow() {
        SandboxSim sim = trial(SimTerrain.allLand(), SimWorldProbe.SAFE);
        int nation = sim.foundPolity("河岸", 0xff008833);
        City city = sim.city(sim.foundCityForce(nation, 256, 256, 12, "新城"));
        sim.life().setCompletedHomes(city.id, 0);
        int firstChildId = sim.nextResidentId();

        harvestAndTick(sim, city);
        Resident child = sim.resident(firstChildId);
        assertNotNull(child);
        assertTrue(child.parentA > 0 && child.parentB > 0);
        assertNotEquals(child.parentA, child.parentB);
        assertEquals(sim.day(), sim.resident(child.parentA).lastBirthDay);
        assertEquals(sim.day(), sim.resident(child.parentB).lastBirthDay);
        assertEquals(13, city.population);

        for (int day = 1; day < Resident.BIRTH_INTERVAL; day++) {
            harvestAndTick(sim, city);
            assertEquals(13, city.population, "Births must wait through the whole crowded-city interval");
        }

        harvestAndTick(sim, city);
        assertEquals(child.bornDay + Resident.BIRTH_INTERVAL, sim.day());
        assertEquals(14, city.population);
        Resident nextChild = sim.resident(firstChildId + 1);
        assertNotNull(nextChild);
        assertEquals(sim.day(), nextChild.bornDay);
    }

    @Test void aCampfireHurtsItsResidentWithoutMakingTheCityUnsafe() {
        TestWorld world = new TestWorld();
        SandboxSim sim = trial(SimTerrain.allLand(), world);
        City city = expansionCapital(sim);
        Resident resident = sim.residentsOf(city.id).getLast();
        int x = (int) Math.floor(sim.nearby().residentX(city, resident));
        int z = (int) Math.floor(sim.nearby().residentZ(city, resident));
        world.campfires.add(new TestWorld.Column(x, z));
        world.campfires.add(new TestWorld.Column(city.x, city.z));
        float health = resident.hazardHealth;

        sim.applyEnvironmentalHazards();

        assertEquals(health - Kind.FIRE.dailyDamage(), resident.hazardHealth);
        assertTrue(Homestead.safeAt(sim, city.x, city.z));
        assertFalse(ResidentMigration.disasterDamage(sim, city));
        sim.updateExpansion();
        assertEquals(1, sim.state.colonyExpeditions.size());
    }

    @Test void aFirePreventsAutomaticExpansionUntilTheCapitalIsSafe() {
        TestWorld world = new TestWorld();
        SandboxSim sim = trial(SimTerrain.allLand(), world);
        City city = expansionCapital(sim);
        world.fires.add(new TestWorld.Column(city.x, city.z));
        List<Integer> residents = residentIds(sim, city);
        int stock = city.food;

        sim.updateExpansion();

        assertTrue(sim.state.colonyExpeditions.isEmpty());
        assertTrue(sim.armies().isEmpty());
        assertEquals(residents, residentIds(sim, city));
        assertEquals(stock, city.food);

        world.fires.clear();
        sim.updateExpansion();
        assertEquals(1, sim.state.colonyExpeditions.size());
        assertEquals(1, sim.armies().size());
    }

    @Test void aCapitalWithHuntCargoWaitsEvenAfterAPartialDelivery() {
        SimTerrain terrain = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public double foodYield(int x, int z) { return x >= 72 ? 1.4 : 0.3; }
        };
        SandboxSim sim = trial(terrain, SimWorldProbe.SAFE);
        int nation = sim.foundPolity("河岸", 0xff008833);
        City city = sim.city(sim.foundCityForce(nation, 48, 64, 80, "荒城"));
        sim.setMarchSpeed(24);
        int dailyNeed = CivicFood.dailyNeed(city);
        int seedGrain = Math.toIntExact(CityGrowth.seedReserve(city.population));
        int openingFood = 4 * dailyNeed + seedGrain;
        city.food = openingFood;
        List<Integer> residents = residentIds(sim, city);
        int hunter = residents.getLast();
        sim.civic().putHuntCargo(new CivicFood.HuntCargo(city.id, nation, hunter, 12, false));

        sim.tick();
        assertFalse(sim.relocating(city.id));
        assertEquals(openingFood - dailyNeed, city.food);
        assertEquals(12, sim.civic().huntCargo(city.id).amount());
        // Simulate the two depot receipts at the food ledger boundary.
        assertTrue(sim.deliverFood(city.id, 5, true));
        sim.civic().putHuntCargo(new CivicFood.HuntCargo(city.id, nation, hunter, 7, false));
        sim.tick();
        assertFalse(sim.relocating(city.id));
        assertEquals(residents, residentIds(sim, city));
        assertEquals(openingFood + 5 - 2 * dailyNeed, city.food);
        assertEquals(7, sim.civic().huntCargo(city.id).amount());

        assertTrue(sim.deliverFood(city.id, 7, true));
        sim.civic().clearHuntCargo(city.id);
        sim.tick();
        assertTrue(sim.relocating(city.id));
        assertEquals(48, city.x);
        assertEquals(residents, residentIds(sim, city));
        assertEquals(openingFood + 12 - 3 * dailyNeed, city.food);
        assertEquals(72, sim.life().refuge(city.id).targetX());
    }

    private static SandboxSim trial(SimTerrain terrain, SimWorldProbe probe) {
        SandboxSim sim = new SandboxSim(481L, 512, terrain, probe);
        sim.setTrialFrontier(true);
        sim.setSettleMinDistance(16);
        sim.setSpeed(1);
        return sim;
    }

    private static City expansionCapital(SandboxSim sim) {
        int nation = sim.foundPolity("河岸", 0xff008833);
        City city = sim.city(sim.foundCityForce(nation, 256, 256, 80, "首都"));
        sim.bindPlayerPolity("player", nation);
        sim.setHomesteadCheck((x, z, population) -> true);
        sim.state.day = 17;
        sim.syncResidentDuties();
        city.wood = 0;
        city.stone = 10;
        return city;
    }

    private static void harvestAndTick(SandboxSim sim, City city) {
        assertTrue(sim.deliverFood(city.id, CivicFood.dailyNeed(city), false));
        sim.tick();
    }

    private static List<Integer> residentIds(SandboxSim sim, City city) {
        return sim.residentsOf(city.id).stream().map(person -> person.id).toList();
    }
}
