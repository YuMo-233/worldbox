package com.yumo233.worldbox.cities;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.CityGrowth;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class GrainReliefTest {
    private final SandboxSim sim = new SandboxSim(913L, 512);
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
        assertEquals(3, CityPlots.filledPlots(city.tier, city.population));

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
        assertEquals(4, CityPlots.filledPlots(city.tier, city.population));
        assertTrue(sim.drainGrowth().isEmpty());
    }

    @Test
    void reliefArrivesBeforeFamineAndNeverDrawsOnAnotherKingdom() {
        City needy = town(home, 200, 30, -6);
        City donor = town(home, 64, 100, 500);
        City foreign = town(sim.foundPolity("山地", 0xFF446633), 220, 100, 1500);
        sim.tick();
        assertEquals(30, needy.population);
        assertEquals(20, needy.food);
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
        City first = town(home, 100, 50, -10);
        City second = town(home, 200, 50, -10);
        City donor = town(home, 300, 100, 490);
        sim.tick();
        assertEquals(50, first.population);
        assertEquals(50, second.population);
        assertEquals(9, first.food);
        assertEquals(1, second.food);
        assertEquals(500, donor.food);
        assertEquals(510, donor.food + first.food + second.food);
    }

    @Test
    void oldFoodDebtCannotConsumeTheLastEmergencyRation() {
        City indebted = town(home, 100, 50, -100_000);
        City recoverable = town(home, 200, 50, -10);
        City donor = town(home, 300, 100, 481);
        sim.tick();
        assertEquals(500, donor.food);
        assertEquals(1, recoverable.food);
        assertEquals(50, recoverable.population);
        assertEquals(-99_990, indebted.food);
        assertEquals(49, indebted.population);
    }

    @Test
    void nearestSurplusIsUsedFirstAndEqualDistancesBreakByCityId() {
        City far = town(home, 32, 100, 700);
        City east = town(home, 320, 100, 700);
        City west = town(home, 192, 100, 700);
        City needy = town(home, 256, 20, -4);
        sim.tick();
        assertEquals(40, needy.food);
        assertEquals(680, east.food);
        assertEquals(720, west.food);
        assertEquals(720, far.food);
    }

    @Test
    void policyAndWarSetTheReserveAndOnlyOneDayCanLeaveTown() {
        City donor = town(home, 64, 100, 605);
        City needy = town(home, 224, 100, -20);
        int other = sim.foundPolity("海岸", 0xFF335577);
        town(other, 400, 100, 500);
        sim.tick();
        assertEquals(525, donor.food);
        assertEquals(100, needy.food);

        sim.setCityPolicy(donor.id, CityPolicy.MUSTER);
        donor.food = 700;
        needy.food = -20;
        sim.tick();
        assertEquals(700, donor.food);
        assertEquals(12, needy.food);

        sim.setCityPolicy(donor.id, CityPolicy.DEFEND);
        donor.food = 980;
        needy.food = -20;
        sim.tick();
        assertEquals(1000, donor.food);
        assertEquals(4, needy.food);

        sim.setStance(home, other, Stance.WAR);
        donor.food = 1000;
        needy.food = -20;
        sim.tick();
        assertEquals(1024, donor.food);
        assertEquals(98, needy.population);
        assertEquals(98, sim.residentsOf(needy.id).size());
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
