package com.yumo233.worldbox.ecology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.CreatureLedger;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class FoodWebTest {
    private static CreatureLedger ledger(SandboxSim sim) {
        CreatureLedger herd = sim.creatures();
        herd.configure(128, 100, 0, false, 30, 60);
        return herd;
    }

    @Test
    void nearbySheepWarnTheHerdWithoutSpookingAnIsolatedSheepAtTheSameDistance() {
        SandboxSim sim = new SandboxSim(71, 512);
        CreatureLedger herd = ledger(sim);
        Creature lookout = herd.add(CreatureSpecies.SHEEP, 111.5, 96);
        Creature companion = herd.add(CreatureSpecies.SHEEP, 116.5, 96);
        Creature isolated = herd.add(CreatureSpecies.SHEEP, 100, 112.5);
        herd.add(CreatureSpecies.WOLF, 100, 96);

        herd.tick(sim, 60);

        assertEquals(CreatureState.FLEE, lookout.state);
        assertEquals(CreatureState.FLEE, companion.state);
        assertEquals(CreatureState.IDLE, isolated.state);
        assertEquals(111.5 + lookout.species.moveSpeed(), lookout.x, 1.0e-9);
        assertEquals(116.5 + companion.species.moveSpeed(), companion.x, 1.0e-9);
        assertEquals(112.5, isolated.z, 1.0e-9);
    }

    @Test
    void fleeUsesTheNearViewPositionAndLeavesTheNextStepToItsOwner() {
        SandboxSim sim = new SandboxSim(79, 512);
        CreatureLedger herd = ledger(sim);
        Creature sheep = herd.add(CreatureSpecies.SHEEP, 150, 96);
        herd.add(CreatureSpecies.WOLF, 100, 96);
        assertTrue(sim.nearby().trackCreature(sheep, 84, 111.5, 96, -90));

        herd.tick(sim, 60);

        assertEquals(CreatureState.FLEE, sheep.state);
        assertEquals(111.5, sheep.x, 1.0e-9);
        assertEquals(96, sheep.z, 1.0e-9);
        var destination = sim.nearby().destination(sheep);
        assertNotNull(destination);
        assertTrue(destination.x() > sheep.x);
    }

    @Test
    void barrenPastureStartsTheSameBoundedMigrationAfterRestoring() {
        SimTerrain terrain = new SimTerrain() {
            public boolean isSettleable(int x, int z) { return true; }
            public double foodYield(int x, int z) { return x < 100 ? 0 : 1.4; }
        };
        SandboxSim original = new SandboxSim(72, 512, terrain);
        Creature sheep = ledger(original).add(CreatureSpecies.SHEEP, 98, 100);
        SandboxSim restored = new SandboxSim(72, 512, terrain);
        restored.restoreState(original.currentState());
        CreatureLedger restoredHerd = ledger(restored);
        Creature restoredSheep = restoredHerd.byId(sheep.id);

        original.creatures().tick(original, 60);
        restoredHerd.tick(restored, 60);

        assertEquals(CreatureState.WANDER, sheep.state);
        assertTrue(sheep.x > 98);
        assertEquals(sheep.species.moveSpeed(), Math.hypot(sheep.x - 98, sheep.z - 100), 1.0e-9);
        assertEquals(sheep.x, restoredSheep.x, 1.0e-9);
        assertEquals(sheep.z, restoredSheep.z, 1.0e-9);
    }

    @Test
    void hungryWolfMovesTowardPreyBeyondOrdinarySight() {
        SandboxSim sim = new SandboxSim(73, 512);
        CreatureLedger herd = ledger(sim);
        Creature wolf = herd.add(CreatureSpecies.WOLF, 96, 100);
        wolf.health = 12;
        Creature sheep = herd.add(CreatureSpecies.SHEEP, 120, 100);

        herd.tick(sim, 60);

        assertEquals(CreatureState.WANDER, wolf.state);
        assertEquals(96 + wolf.species.moveSpeed(), wolf.x, 1.0e-9);
        assertEquals(0, wolf.targetCreatureId);
        assertEquals(sheep.species.maxHealth(), sheep.health);
    }

    @Test
    void distantSheepDoNotSupportAnotherWolfUntilLocalPreyReturns() {
        SimTerrain terrain = new SimTerrain() {
            public boolean isSettleable(int x, int z) { return true; }
            public double foodYield(int x, int z) { return x < 150 ? 1.4 : 0; }
        };
        SandboxSim sim = new SandboxSim(77, 512, terrain);
        CreatureLedger herd = ledger(sim);
        herd.dailyRespawn(sim, 2, 128, 1);
        assertEquals(0, herd.countOf("wolf"));

        herd.add(CreatureSpecies.SHEEP, 100, 100, 9);
        herd.add(CreatureSpecies.WOLF, 100, 100, 9);
        for (int i = 0; i < 8; i++) {
            herd.add(CreatureSpecies.SHEEP, 360, 360 + i, 9);
        }
        herd.dailyRespawn(sim, 1, 128, 9);
        assertEquals(1, herd.countOf("wolf"));

        herd.add(CreatureSpecies.SHEEP, 100, 100, 10);
        herd.dailyRespawn(sim, 1, 128, 10);
        assertEquals(2, herd.countOf("wolf"));
        assertTrue(herd.all().stream().filter(c -> c.species == CreatureSpecies.WOLF)
                .allMatch(c -> Math.hypot(c.x - 100, c.z - 100) <= 40));
    }

    @Test
    void recoveringPastureFeedsTheSameHerdOnTheNextDay() {
        boolean[] recovered = {false};
        SimTerrain terrain = new SimTerrain() {
            public boolean isSettleable(int x, int z) { return true; }
            public double foodYield(int x, int z) { return recovered[0] ? 1.4 : 0; }
        };
        SandboxSim sim = new SandboxSim(78, 512, terrain);
        Creature sheep = ledger(sim).add(CreatureSpecies.SHEEP, 100, 100);
        sheep.health = 5;

        sim.tick();
        assertEquals(4.5f, sheep.health);
        recovered[0] = true;
        sim.tick();
        assertEquals(5f, sheep.health);
    }

    @Test
    void grazingPressureStaysLocalAndEasesWhenTheHerdThins() {
        SimTerrain sparsePasture = new SimTerrain() {
            public boolean isSettleable(int x, int z) { return true; }
            public double foodYield(int x, int z) { return 0.2; }
        };
        SandboxSim sim = new SandboxSim(80, 512, sparsePasture);
        CreatureLedger herd = ledger(sim);
        Creature crowded = herd.add(CreatureSpecies.SHEEP, 100, 100);
        Creature neighbor = herd.add(CreatureSpecies.SHEEP, 101, 100);
        Creature third = herd.add(CreatureSpecies.SHEEP, 102, 100);
        Creature remote = herd.add(CreatureSpecies.SHEEP, 300, 300);
        crowded.health = 5;
        remote.health = 5;

        sim.tick();
        assertEquals(4.5f, crowded.health);
        assertEquals(5.5f, remote.health);

        herd.remove(neighbor.id, "测试疏散");
        herd.remove(third.id, "测试疏散");
        sim.tick();
        assertEquals(5f, crowded.health);
        assertEquals(6f, remote.health);
    }

    @Test
    void cityFoodDrawsRatsTowardFarmsAtTheirWalkingSpeed() {
        SandboxSim sim = new SandboxSim(74, 512);
        City city = farmTown(sim);
        CreatureLedger herd = ledger(sim);
        Creature rat = herd.add(CreatureSpecies.RAT, city.x + 32, city.z);

        herd.tick(sim, 60);

        assertEquals(CreatureState.WANDER, rat.state);
        assertEquals(city.x + 32 - rat.species.moveSpeed(), rat.x, 1.0e-9);
        assertEquals(100, city.food);
    }

    @Test
    void patrolsAndBoarsReduceTheSameRatPressure() {
        SandboxSim open = new SandboxSim(75, 512);
        SandboxSim guarded = new SandboxSim(75, 512);
        SandboxSim hunted = new SandboxSim(75, 512);
        City openCity = farmTown(open);
        City guardedCity = farmTown(guarded);
        City huntedCity = farmTown(hunted);
        addRats(ledger(open), openCity, 4);
        addRats(ledger(guarded), guardedCity, 4);
        Creature victim = addRats(ledger(hunted), huntedCity, 4);
        guardedCity.troops = 9;
        victim.health = 1;
        Creature boar = hunted.creatures().add(CreatureSpecies.BOAR, huntedCity.x + 22, huntedCity.z);
        boar.state = CreatureState.HUNT;
        boar.targetCreatureId = victim.id;

        open.creatures().tick(open, 60);
        guarded.creatures().tick(guarded, 60);
        hunted.creatures().tick(hunted, 60);

        assertEquals(97, openCity.food);
        assertEquals(100, guardedCity.food);
        assertEquals(100, huntedCity.food);
        assertNull(hunted.creatures().byId(victim.id));
        assertTrue(hunted.creatures().all().stream().filter(c -> c.species == CreatureSpecies.RAT)
                .allMatch(c -> c.state == CreatureState.FLEE));
    }

    @Test
    void ratLossIsBoundedByTheDailyLimitAndAvailableFood() {
        SandboxSim abundant = new SandboxSim(76, 512);
        SandboxSim scarce = new SandboxSim(76, 512);
        City abundantCity = farmTown(abundant);
        City scarceCity = farmTown(scarce);
        addRats(ledger(abundant), abundantCity, 16);
        addRats(ledger(scarce), scarceCity, 16);
        scarceCity.food = 2;

        abundant.creatures().tick(abundant, 60);
        scarce.creatures().tick(scarce, 60);
        abundant.creatures().tick(abundant, 61);

        assertEquals(92, abundantCity.food);
        assertEquals(0, scarceCity.food);
    }

    private static City farmTown(SandboxSim sim) {
        int polity = sim.foundPolity("河谷", 0xFF00BB22);
        City city = sim.city(sim.foundCityForce(polity, 128, 128, 50, "林场"));
        city.food = 100;
        city.troops = 0;
        return city;
    }

    private static Creature addRats(CreatureLedger herd, City city, int count) {
        Creature first = herd.add(CreatureSpecies.RAT, city.x + 19, city.z);
        for (int i = 1; i < count; i++) {
            herd.add(CreatureSpecies.RAT, city.x + 19, city.z + i * 0.1);
        }
        return first;
    }
}
