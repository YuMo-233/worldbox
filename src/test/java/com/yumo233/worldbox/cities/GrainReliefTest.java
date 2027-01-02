package com.yumo233.worldbox.cities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.HashSet;
import java.util.Map;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.CityGrowth;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class GrainReliefTest {
    private final Map<Integer, Double> localYields = new HashMap<>();
    private final SandboxSim sim = new SandboxSim(913L, 512, new SimTerrain() {
        @Override
        public boolean isSettleable(int x, int z) { return true; }

        @Override
        public double foodYield(int x, int z) { return localYields.getOrDefault(x, 1.0d); }
    });
    private final int home = sim.foundPolity("河谷", 0xFF552211);

    private City town(int polity, int x, int population, int food) {
        City city = sim.city(sim.foundCityForce(polity, x, 128, population, "镇" + x));
        city.food = food;
        return city;
    }

    @Test
    void seedGrainComesBeforeTheNextHouse() {
        City city = town(home, 128, 29, 40); // 日净收 6，播种需 58，安置第 30 人需 60。
        int happiness = city.happiness;
        sim.tick();
        sim.tick();
        assertEquals(29, city.population);
        assertEquals(happiness, city.happiness);
        assertFalse(CityPlots.planted(city.population, city.food));
        assertEquals(5, CityPlots.filledPlots(city.tier, city.population));

        sim.tick();
        assertEquals(58, city.food);
        assertTrue(CityPlots.planted(city.population, city.food));
        assertEquals(29, city.population);
        var changes = sim.drainGrowth();
        assertEquals(1, changes.size());
        assertEquals(CityGrowth.FoodState.SEEDED, changes.getFirst().foodAfter());
        assertTrue(changes.getFirst().describe().contains("恢复播种"));

        sim.tick();
        assertEquals(30, city.population);
        assertEquals(30, sim.residentsOf(city.id).size());
        assertEquals(5, CityPlots.filledPlots(city.tier, city.population));
        assertTrue(sim.drainGrowth().isEmpty());
    }

    @Test
    void reliefArrivesBeforeFamineAndNeverDrawsOnAnotherKingdom() {
        City needy = town(home, 200, 30, -6);
        City donor = town(home, 64, 100, 500);
        City foreign = town(sim.foundPolity("山地", 0xFF446633), 220, 100, 1500);
        sim.tick();
        assertEquals(30, needy.population);
        assertEquals(26, needy.food);
        assertEquals(500, donor.food);
        assertEquals(1520, foreign.food);
        var changes = sim.drainGrowth();
        assertEquals(1, changes.size());
        CityGrowth change = changes.getFirst();
        assertEquals(CityGrowth.FoodState.FAMINE, change.foodBefore());
        assertEquals(CityGrowth.FoodState.RATIONED, change.foodAfter());
        assertEquals(20, change.relief());
        assertTrue(change.describe().contains("收到救济粮 20"));
        sim.tick();
        assertTrue(sim.drainGrowth().isEmpty(), "连续救济不重复刷同一个状态");
    }

    @Test
    void feedsAllStarvingTownsBeforeRestockingOneAndDebitsOnlyOnce() {
        localYields.put(100, 0.60d);
        localYields.put(200, 0.60d);
        City first = town(home, 100, 50, 0);
        City second = town(home, 200, 50, 0);
        City donor = town(home, 300, 100, 510);
        sim.tick();
        assertEquals(50, first.population);
        assertEquals(50, second.population);
        assertEquals(10, first.food);
        assertEquals(0, second.food);
        assertEquals(500, donor.food);
        assertEquals(510, donor.food + first.food + second.food);
    }

    @Test
    void oldFoodDebtCannotConsumeTheLastEmergencyRation() {
        localYields.put(200, 0.78d);
        City indebted = town(home, 100, 50, -100_000);
        City needy = town(home, 200, 50, 0);
        City donor = town(home, 300, 100, 481);
        sim.tick();
        assertEquals(500, donor.food);
        assertEquals(0, needy.food);
        assertEquals(50, needy.population);
        assertEquals(10, indebted.food);
        assertEquals(50, indebted.population);
    }

    @Test
    void oneRationCoversTheSmallestShortfallBeforeRestockingAnEmptyTown() {
        localYields.put(100, 0.76d);
        localYields.put(200, 0.78d);
        localYields.put(224, 0.80d);
        City biggerShortfall = town(home, 100, 50, 0);
        City smallerShortfall = town(home, 200, 50, 0);
        City balanced = town(home, 224, 50, 0);
        City donor = town(home, 300, 100, 481);

        sim.tick();

        assertEquals(500, donor.food);
        assertEquals(0, smallerShortfall.food);
        assertEquals(50, smallerShortfall.population);
        assertEquals(0, balanced.food);
        assertEquals(50, balanced.population);
        assertEquals(-2, biggerShortfall.food);
        assertEquals(49, biggerShortfall.population);
    }

    @Test
    void nearestSurplusIsUsedFirstAndEqualDistancesBreakByCityId() {
        City far = town(home, 32, 100, 700);
        City east = town(home, 320, 100, 700);
        City west = town(home, 192, 100, 700);
        City needy = town(home, 256, 20, -4);
        sim.tick();
        assertEquals(40, needy.food);
        assertEquals(684, east.food);
        assertEquals(720, west.food);
        assertEquals(720, far.food);
    }

    @Test
    void policyAndWarSetTheReserveAndOnlyOneDayCanLeaveTown() {
        City donor = town(home, 64, 100, 605);
        localYields.put(224, 0.80d);
        City needy = town(home, 224, 100, 0);
        sim.setCityPolicy(needy.id, CityPolicy.MUSTER);
        int other = sim.foundPolity("海岸", 0xFF335577);
        town(other, 400, 100, 500);
        sim.tick();
        assertEquals(525, donor.food);
        assertEquals(92, needy.food);

        sim.setCityPolicy(donor.id, CityPolicy.MUSTER);
        donor.food = 700;
        needy.food = -20;
        sim.tick();
        assertEquals(700, donor.food);
        assertEquals(4, needy.food);

        sim.setCityPolicy(donor.id, CityPolicy.DEFEND);
        donor.food = 980;
        needy.food = -20;
        sim.tick();
        assertEquals(1000, donor.food);
        assertEquals(-4, needy.food);
        assertEquals(98, needy.population);

        sim.setStance(home, other, Stance.WAR);
        donor.food = 1000;
        needy.food = -20;
        sim.tick();
        assertEquals(1024, donor.food);
        assertEquals(97, needy.population);
        assertEquals(97, sim.residentsOf(needy.id).size());
    }

    @Test
    void aDamagedTownRecoversWhileItsNeighborPaysOnlyFromSustainableSurplus() {
        SimTerrain terrain = new SimTerrain() {
            @Override
            public boolean isSettleable(int x, int z) { return false; }

            @Override
            public double foodYield(int x, int z) { return x == 208 ? 0.70d : 1.0d; }
        };
        // 灾民依据现场火情迁居。火只影响本次日结，读档对照从灭火后开始。
        boolean[] burning = {true};
        SandboxSim recovery = new SandboxSim(913L, 512, terrain, new com.yumo233.worldbox.sim.SimWorldProbe() {
            public com.yumo233.worldbox.sim.SimHazardRules.Kind hazardAt(int x, int z) {
                return com.yumo233.worldbox.sim.SimHazardRules.Kind.SAFE;
            }

            public com.yumo233.worldbox.sim.SimHazardRules.Kind settlementHazardAt(int x, int z) {
                return burning[0] && x == 224 && z == 128 ? com.yumo233.worldbox.sim.SimHazardRules.Kind.FIRE
                        : com.yumo233.worldbox.sim.SimHazardRules.Kind.SAFE;
            }
        });
        recovery.setAutoDisasterEnabled(false);
        int kingdom = recovery.foundPolity("河谷", 0xFF552211);
        City donor = recovery.city(recovery.foundCityForce(kingdom, 64, 128, 100, "粮仓"));
        City fragile = recovery.city(recovery.foundCityForce(kingdom, 208, 128, 100, "薄田"));
        City damaged = recovery.city(recovery.foundCityForce(kingdom, 224, 128, 100, "受灾"));
        City intact = recovery.city(recovery.foundCityForce(kingdom, 376, 128, 100, "余粮不足"));
        City indebted = recovery.city(recovery.foundCityForce(kingdom, 480, 128, 100, "旧粮债"));
        donor.food = 900;
        fragile.food = 900;
        damaged.food = -15;
        intact.food = 0;
        indebted.food = -150;
        Resident displaced = recovery.residentsOf(damaged.id).getLast();
        int openingFood = recovery.cities().stream().mapToInt(city -> Math.max(0, city.food)).sum();

        recovery.tick();
        burning[0] = false;

        assertEquals(820, donor.food);
        assertEquals(890, fragile.food);
        assertEquals(120, damaged.food);
        assertEquals(20, intact.food);
        assertEquals(20, indebted.food);
        assertEquals(openingFood + 70, recovery.cities().stream().mapToInt(city -> city.food).sum());
        assertEquals(500, recovery.residentCount());
        assertEquals(98, damaged.population);
        assertEquals(102, donor.population);
        assertEquals(donor.id, recovery.resident(displaced.id).cityId);
        assertTrue(donor.food >= donor.population * SimRules.START_FOOD_DAYS);
        assertEquals(500, recovery.maxResidentId());
        assertEquals(501, recovery.nextResidentId());

        SandboxSim restored = new SandboxSim(913L, 512, terrain);
        restored.restoreState(SimStateRecord.decode(recovery.currentState().encode()));
        assertEquals(recovery.nextResidentId(), restored.nextResidentId());
        restored.setAutoDisasterEnabled(false);
        for (int day = 0; day < 40; day++) {
            recovery.tick();
            restored.tick();
            var ids = new HashSet<Integer>();
            for (City city : recovery.cities()) {
                City copy = restored.city(city.id);
                var residents = recovery.residentsOf(city.id).stream().map(r -> r.id).toList();
                assertEquals(city.population, residents.size());
                assertEquals(copy.population, city.population);
                assertEquals(copy.food, city.food);
                assertEquals(restored.residentsOf(city.id).stream().map(r -> r.id).toList(), residents);
                assertTrue(city.food <= city.population * SimRules.FOOD_STORE_MAX_DAYS);
                for (int id : residents) {
                    assertTrue(ids.add(id), "同一居民只能在一座城");
                }
            }
            assertEquals(recovery.residentCount(), ids.size());
        }
        assertTrue(CityPlots.planted(damaged.population, damaged.food));
        assertTrue(damaged.population > 98);
        assertEquals(donor.id, recovery.resident(displaced.id).cityId);
    }

    @Test
    void restoredShortageKeepsFractionalGrowthAndReliefInStep() {
        City needy = town(home, 120, 100, -20);
        needy.growthResidue = 0.97;
        town(home, 240, 100, 500);
        sim.tick();
        assertEquals(0.97, needy.growthResidue);
        sim.drainGrowth();
        SandboxSim restored = new SandboxSim(913L, 512);
        restored.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        for (int day = 0; day < 20; day++) {
            sim.tick();
            restored.tick();
            assertEquals(sim.drainGrowth(), restored.drainGrowth());
            for (City city : sim.cities()) {
                City copy = restored.city(city.id);
                assertEquals(city.food, copy.food);
                assertEquals(city.population, copy.population);
                assertEquals(city.growthResidue, copy.growthResidue);
                assertEquals(city.happiness, copy.happiness);
            }
        }
        assertTrue(needy.population > 100);
    }
}
