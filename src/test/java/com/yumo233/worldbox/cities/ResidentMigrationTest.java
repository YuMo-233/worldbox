package com.yumo233.worldbox.cities;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.HousingCapacity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class ResidentMigrationTest {
    private static final long SEED = 913L;
    private static final int SIZE = 512;
    private static final int Z = 128;

    @Test
    void chronicFamineMovesNamedCiviliansInsteadOfLosingThemAtHome() {
        SimTerrain terrain = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) { return false; }

            @Override
            public double foodYield(int x, int z) { return x == 256 ? 0.60d : 1.0d; }
        };
        SandboxSim sim = new SandboxSim(SEED, SIZE, terrain);
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City safe = town(sim, kingdom, 64, 100, 1500);
        City source = town(sim, kingdom, 256, 700, 0);
        for (int day = 0; day < 4; day++) {
            sim.tick();
        }
        assertTrue(relocations(sim).isEmpty());
        int sourcePopulation = source.population;
        int total = sim.residentCount();
        Resident resident = sim.residentsOf(source.id).getLast();
        resident.name = "青禾";
        resident.hazardHealth = 7.5f;
        assertEquals(ResidentDuty.CITIZEN, resident.duty);

        sim.tick();

        int dailyLoss = sourcePopulation / SimRules.FAMINE_DIVISOR;
        assertEquals(sourcePopulation - dailyLoss, source.population);
        assertEquals(103, safe.population);
        assertEquals(total - dailyLoss + 3, sim.residentCount());
        Resident relocated = sim.resident(resident.id);
        assertEquals(safe.id, relocated.cityId);
        assertEquals(resident.name, relocated.name);
        assertEquals(resident.bornDay, relocated.bornDay);
        assertEquals(resident.hazardHealth, relocated.hazardHealth);
        assertEquals(ResidentDuty.CITIZEN, relocated.duty);
        assertEquals(1, sim.residentsOf(safe.id).stream().filter(r -> r.id == resident.id).count());
        assertTrue(sim.residentsOf(source.id).stream().noneMatch(r -> r.id == resident.id));
        assertEquals(1, relocations(sim).size());
        assertArrayEquals(new Object[]{source.name, safe.name, 3}, relocations(sim).getFirst().params());
    }

    @Test
    void fireDisplacementUsesExistingHousesAndBreaksDistanceTiesByCityId() {
        int nearX = 176;
        int nearHousing = CityPlots.HOUSE_CAP[4] * HousingCapacity.PER_HOME;
        SimTerrain terrain = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) { return true; }

            @Override
            public double foodYield(int x, int z) { return x == nearX ? 1.10d : 1.0d; }
        };
        Set<Integer> burningCenters = new HashSet<>(Set.of(240));
        SandboxSim sim = withFiresAt(terrain, burningCenters);
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City near = town(sim, kingdom, nearX, nearHousing - 1, nearHousing * SimRules.START_FOOD_DAYS);
        City other = town(sim, kingdom, 304, 100, 900);
        City foreign = town(sim, sim.foundPolity("海岸", 0xFF335577), 230, 100, 900);
        City source = town(sim, kingdom, 240, 150, 1000);
        Resident first = sim.residentsOf(source.id).getLast();
        SandboxSim restored = withFiresAt(terrain, burningCenters);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));

        sim.tick();
        restored.tick();

        assertEquals(147, source.population);
        assertEquals(nearHousing, near.population);
        assertEquals(102, other.population);
        assertEquals(100, foreign.population);
        assertEquals(near.id, sim.resident(first.id).cityId);
        assertEquals(2, relocations(sim).size());
        for (City city : sim.cities()) {
            List<Integer> ids = sim.residentsOf(city.id).stream().map(r -> r.id).toList();
            assertEquals(city.population, ids.size());
            assertEquals(ids, restored.residentsOf(city.id).stream().map(r -> r.id).toList());
        }
        burningCenters.clear();
        sim.tick();
        assertEquals(2, relocations(sim).size(), "火灾结束后停止撤离");
    }

    @Test
    void overloadedCityRelocatesToAPlaceWithTerrainCapacity() {
        int fullCapacity = SimRules.capacityFor(0.78d);
        SimTerrain terrain = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) { return true; }

            @Override
            public double foodYield(int x, int z) { return x == 64 ? 0.78d : 1.0d; }
        };
        SandboxSim sim = new SandboxSim(SEED, SIZE, terrain);
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City full = town(sim, kingdom, 64, fullCapacity, 12_000);
        sim.setCityPolicy(full.id, CityPolicy.DEFEND);
        City spare = town(sim, kingdom, 384, 100, 900);
        int sourceCapacity = SimRules.capacityFor(1.0d);
        City source = town(sim, kingdom, 128, sourceCapacity + 3, 10_000);
        int total = sim.residentCount();

        sim.tick();

        assertEquals(sourceCapacity, source.population);
        assertEquals(fullCapacity, full.population);
        assertEquals(103, spare.population);
        assertEquals(total, sim.residentCount());
        assertEquals(1, relocations(sim).size());
    }

    @Test
    void competingSourcesShareTheSamePostHarvestFoodReserve() {
        SandboxSim sim = withFiresAt(SimTerrain.allLand(), Set.of(224, 384));
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City safe = town(sim, kingdom, 64, 100, 485); // 当天净收 20，保留 5 天口粮后只够加一人。
        City first = town(sim, kingdom, 224, 150, 1000);
        City second = town(sim, kingdom, 384, 150, 1000);

        sim.tick();

        assertEquals(101, safe.population);
        assertEquals(101 * SimRules.START_FOOD_DAYS, safe.food);
        assertEquals(149, first.population);
        assertEquals(150, second.population);
        assertEquals(1, relocations(sim).size());
    }

    @Test
    void aPresentResidentStaysInTheCityWhileOtherCiviliansEvacuate() {
        SandboxSim sim = withFiresAt(SimTerrain.allLand(), Set.of(256));
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City safe = town(sim, kingdom, 64, 100, 1000);
        City source = town(sim, kingdom, 256, 150, 1000);
        List<Resident> residents = sim.residentsOf(source.id);
        Resident near = residents.getLast();
        Resident other = residents.get(residents.size() - 2);
        assertTrue(sim.nearby().trackResident(near, source, 42, source.x + 3.0d, source.z, 0.0f));

        sim.tick();

        assertEquals(147, source.population);
        assertEquals(103, safe.population);
        assertEquals(source.id, sim.resident(near.id).cityId);
        assertEquals(safe.id, sim.resident(other.id).cityId);
        assertTrue(sim.residentsOf(safe.id).stream().noneMatch(r -> r.id == near.id));
    }

    @Test
    void fireEvacuationLeavesTheLastResidentInTheSourceCity() {
        SandboxSim sim = new SandboxSim(SEED, SIZE, SimTerrain.allLand(), (x, z) ->
                x == 256 && z == Z ? SimHazardRules.Kind.FIRE : SimHazardRules.Kind.SAFE);
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City safe = town(sim, kingdom, 64, 100, 500);
        City source = town(sim, kingdom, 256, 2, -1000);

        sim.tick();

        assertEquals(1, source.population);
        assertEquals(1, sim.residentsOf(source.id).size());
        assertEquals(101, safe.population);
        assertEquals(1, relocations(sim).size());
    }

    @Test
    void singleEvacueeDoesNotReserveGarrisonForUnusedPlaces() {
        SandboxSim sim = withFiresAt(SimTerrain.allLand(), Set.of(256));
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City receiver = town(sim, kingdom, 64, 10, 900);
        City source = town(sim, kingdom, 256, 60, 1000);
        Resident displaced = sim.residentsOf(source.id).getLast();
        // 接收城的前十名居民更早入籍，其余居民在日结对账时加入。
        receiver.population = 108;
        receiver.tier = SimRules.tierForPopulation(receiver.population);

        sim.tick();

        assertEquals(59, source.population);
        assertEquals(109, receiver.population);
        assertEquals(10, receiver.troops);
        assertEquals(receiver.id, sim.resident(displaced.id).cityId);
        assertEquals(ResidentDuty.CITIZEN, sim.resident(displaced.id).duty);
        assertEquals(168, sim.residentCount());
    }

    @Test
    void relocatedCiviliansOffsetOvercapacityShrinkOnce() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int kingdom = sim.foundPolity("河谷", 0xFF552211);
        City receiver = town(sim, kingdom, 64, 100, 900);
        int capacity = SimRules.capacityFor(1.0d);
        City source = town(sim, kingdom, 256, capacity + 151, 10_000);
        int openingPopulation = sim.residentCount();

        sim.tick();

        assertEquals(103, receiver.population);
        assertEquals(capacity + 147, source.population);
        assertEquals(openingPopulation - 1, sim.residentCount());
        assertEquals(1, relocations(sim).size());
    }

    @Test
    void garrisonAndManualPolicyOnlyDeductArmiesOfTheCurrentOwner() {
        SandboxSim sim = new SandboxSim(SEED, SIZE);
        int first = sim.foundPolity("河谷", 0xFF552211);
        int second = sim.foundPolity("海岸", 0xFF335577);
        City captured = town(sim, first, 64, 100, 1000);
        town(sim, first, 256, 100, 1000);
        town(sim, second, 400, 100, 1000);
        int armyId = sim.spawnArmy(captured.id, 8);
        sim.setCityPolicy(captured.id, CityPolicy.EXPAND);
        assertEquals(2, captured.troops);

        captured.polityId = second;
        sim.tick();

        assertEquals(10, captured.troops);
        sim.setCityPolicy(captured.id, CityPolicy.MUSTER);
        assertEquals(SimRules.garrisonForPopulation(captured.population, CityPolicy.MUSTER), captured.troops);
        assertEquals(first, sim.army(armyId).polityId);
        assertEquals(8, sim.army(armyId).strength);
    }

    private static SandboxSim withFiresAt(SimTerrain terrain, Set<Integer> burningCenters) {
        return new SandboxSim(SEED, SIZE, terrain, (x, z) ->
                z == Z && burningCenters.contains(x) ? SimHazardRules.Kind.FIRE : SimHazardRules.Kind.SAFE);
    }

    private static City town(SandboxSim sim, int kingdom, int x, int population, int food) {
        City city = sim.city(sim.foundCityForce(kingdom, x, Z, population, "镇" + x));
        city.food = food;
        return city;
    }

    private static List<SimEvent> relocations(SandboxSim sim) {
        return sim.recentEvents(32).stream().filter(event -> event.kind() == SimEventKind.RESIDENT_RELOCATED).toList();
    }
}
