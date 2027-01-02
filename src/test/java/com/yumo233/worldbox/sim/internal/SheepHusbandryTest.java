package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;

class SheepHusbandryTest {
    private static final double YARD_X = 132.5, YARD_Z = 132.5;

    @Test
    void tamingConsumesFoodAndCannotRepeatOnTheSameDay() {
        SandboxSim sim = new SandboxSim(28, 512);
        City city = village(sim, 100);
        Creature first = sheep(sim, null, 0);
        Creature second = sheep(sim, null, 1);

        tick(sim, 7);
        assertEquals(city.id, first.herdCityId);
        assertEquals(99, city.food);
        sim.creatures().tick(sim, 8);
        assertEquals(0, second.herdCityId);
        assertEquals(99, city.food);
    }

    @Test
    void parentsProduceOwnedLambInSpringButNotWinter() {
        SandboxSim sim = new SandboxSim(28, 512);
        City city = village(sim, 100);
        sheep(sim, city, 0);
        sheep(sim, city, 1);

        tick(sim, SimRules.DAYS_PER_YEAR - 8);
        assertEquals(2, sim.creatures().count());
        tick(sim, SimRules.DAYS_PER_YEAR);
        var lamb = sim.creatures().all().getLast();
        assertEquals(3, sim.creatures().count());
        assertEquals(city.id, lamb.herdCityId);
        assertEquals(SimRules.DAYS_PER_YEAR, lamb.bornDay);
    }

    @Test
    void barrenWinterPastureUsesSurplusOrCostsHealth() {
        SimTerrain barren = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public double pastureYield(int x, int z) { return 0; }
        };
        SandboxSim sim = new SandboxSim(28, 512, barren);
        City city = village(sim, 100);
        Creature sheep = sheep(sim, city, 0);
        float fullHealth = sheep.health;

        tick(sim, SimRules.DAYS_PER_YEAR - 2);
        assertEquals(99, city.food);
        assertEquals(fullHealth, sheep.health);
        city.food = 0;
        tick(sim, SimRules.DAYS_PER_YEAR - 1);
        assertEquals(0, city.food);
        assertEquals(fullHealth - 1, sheep.health);
    }

    @Test
    void physicalHarvestReservesExistingSheepAndWaitsForDelivery() {
        SimTerrain mapped = new SimTerrain() {
            @Override public boolean isSettleable(int x, int z) { return true; }
            @Override public double surfaceFeet(int x, int z) { return 73; }
        };
        SandboxSim sim = new SandboxSim(28, 512, mapped);
        sim.setTrialFrontier(true);
        City city = village(sim, 100);
        var keeper = sim.residentsOf(city.id).stream()
                .filter(r -> Double.isFinite(sim.nearby().residentFeet(r))).findFirst().orElseThrow();
        assertTrue(sim.nearby().moveUnobservedResident(city, keeper, YARD_X, Double.NaN, YARD_Z,
                ResidentActivity.RESTING));
        for (int i = 0; i < 4; i++) sheep(sim, city, i);

        tick(sim, SimRules.DAYS_PER_YEAR / 2 + 3);
        var order = sim.civic().huntPursuit(city.id);
        assertNotNull(order);
        assertTrue(order.fixedPrey());
        assertEquals(73.0, order.lastY());
        assertEquals(city.id, sim.creatureById(order.prey()).herdCityId);
        assertEquals(4, sim.creatures().count());
        assertEquals(100, city.food);
        assertNull(sim.civic().huntCargo(city.id));
    }

    @Test
    void abstractHarvestConsumesOnlySurplusAdultStock() {
        SandboxSim sim = new SandboxSim(28, 512);
        City city = village(sim, 100);
        for (int i = 0; i < 4; i++) sheep(sim, city, i);

        long autumn = SimRules.DAYS_PER_YEAR / 2 + 3;
        tick(sim, autumn);
        assertEquals(3, sim.creatures().count());
        assertEquals(101, city.food);
        tick(sim, autumn + 3);
        assertEquals(3, sim.creatures().count());
        assertEquals(101, city.food);
    }

    private static City village(SandboxSim sim, int food) {
        sim.creatures().configure(64, 1, 0, false, 30, 60);
        int polity = sim.foundPolity("河谷", 0xFF00BB22);
        City city = sim.city(sim.foundCityForce(polity, 128, 128, 20, "羊场"));
        city.food = food;
        var resident = sim.residentsOf(city.id).stream().filter(r -> r.duty == ResidentDuty.CITIZEN
                && !r.childAt(sim.day())).findFirst().orElseThrow();
        assertTrue(sim.nearby().moveUnobservedResident(city, resident, YARD_X, 65, YARD_Z, ResidentActivity.RESTING));
        return city;
    }

    private static Creature sheep(SandboxSim sim, City owner, int offset) {
        Creature sheep = sim.creatures().add(CreatureSpecies.SHEEP, YARD_X + offset, YARD_Z);
        sheep.herdCityId = owner == null ? 0 : owner.id;
        return sheep;
    }

    private static void tick(SandboxSim sim, long day) {
        sim.state.day = day;
        sim.creatures().tick(sim, day);
    }
}
