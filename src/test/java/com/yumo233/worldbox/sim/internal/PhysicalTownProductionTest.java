package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.PhysicalTownProduction;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class PhysicalTownProductionTest {
    @Test
    void workshopNeedsARecordedDeliveryAndWearsOutUntilAnotherBatchIsAvailable() {
        var sim = new SandboxSim(41L, 256);
        var city = establishTown(sim);
        var town = sim.civic().manage(city);
        city.coal = city.iron = 2;
        int foodBefore = city.food;

        sim.tick();
        assertTrue(city.food < foodBefore);
        assertEquals(50, PhysicalTownProduction.workTicks(sim, city, 50));
        assertEquals(2, city.coal);
        assertEquals(2, city.iron);

        assertTrue(sim.deliverFood(city.id, 20, false));
        sim.tick();
        assertEquals(40, PhysicalTownProduction.workTicks(sim, city, 50));
        assertEquals(sim.day() + 7, town.toolsUntilDay);
        assertEquals(1, city.coal);
        assertEquals(1, city.iron);

        assertTrue(sim.deliverFood(city.id, 20, true));
        sim.tick();
        assertEquals(1, city.coal);
        assertEquals(40, PhysicalTownProduction.workTicks(sim, city, 50));

        for (int i = 0; i < 6; i++) sim.tick();
        assertEquals(50, PhysicalTownProduction.workTicks(sim, city, 50));
        assertTrue(sim.deliverFood(city.id, 20, false));
        sim.tick();
        assertEquals(50, PhysicalTownProduction.workTicks(sim, city, 50));
        assertEquals(1, city.coal);
        assertEquals(1, city.iron);

        city.coal++;
        city.iron++;
        assertTrue(sim.deliverFood(city.id, 20, false));
        sim.tick();
        assertEquals(40, PhysicalTownProduction.workTicks(sim, city, 50));
        assertEquals(1, city.coal);
        assertEquals(1, city.iron);
    }

    @Test
    void trainingSpendsOneCoalAndIronAndPreservesTheLastResearchBatch() {
        var sim = new SandboxSim(42L, 256);
        var city = establishTown(sim);
        city.coal = city.iron = 2;
        sim.state.manpowerDebt.put(city.id, 8);

        assertEquals(16, sim.replenishTroops(city.id, 20));
        assertEquals(3, sim.manpowerDebtOf(city.id));
        assertEquals(1, city.coal);
        assertEquals(1, city.iron);

        assertEquals(17, sim.replenishTroops(city.id, 20));
        assertEquals(2, sim.manpowerDebtOf(city.id));
        assertEquals(1, city.coal);
        assertEquals(1, city.iron);
        DayLedger.useResearchMaterials(city, sim.techFoodThreshold());
        assertEquals(1, city.tech);
        assertEquals(0, city.coal);
        assertEquals(0, city.iron);
    }

    @Test
    void atTheResearchCapMineSuppliesStillServeWorkshopAndTraining() {
        var sim = new SandboxSim(43L, 256);
        var city = establishTown(sim);
        int cap = sim.techFoodThreshold();
        city.tech = cap;

        assertEquals(1, PhysicalTownProduction.targetOrePairs(city, cap, 0));
        assertEquals(2, PhysicalTownProduction.targetOrePairs(city, cap, 8));
        city.coal = 1;
        sim.state.manpowerDebt.put(city.id, 8);
        assertEquals(12, sim.replenishTroops(city.id, 20));
        assertEquals(7, sim.manpowerDebtOf(city.id));
        assertEquals(1, city.coal);

        city.iron = 1;
        assertEquals(17, sim.replenishTroops(city.id, 20));
        assertEquals(2, sim.manpowerDebtOf(city.id));
        assertEquals(0, city.coal);
        assertEquals(0, city.iron);
    }

    private static City establishTown(SandboxSim sim) {
        sim.setTrialFrontier(true);
        int polity = sim.foundPolity("山国", 0xff668811);
        var city = sim.city(sim.foundCityForce(polity, 128, 128, 80, "山城"));
        city.food = 2_000;
        city.tech = 0;
        return city;
    }
}
