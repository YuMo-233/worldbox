package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.SimControl.Point;
import com.yumo233.worldbox.sim.SimHazardRules.Kind;
import com.yumo233.worldbox.sim.SimTerrain;

class EmbodiedEnvironmentalDamageTest {
    @Test
    void residentKeepsItsRosterEntryUntilLeavingTheEntityLayer() {
        var sim = new SandboxSim(71, 512, SimTerrain.allLand(),
                (x, z) -> x == 192 && z == 192 ? Kind.LAVA : Kind.SAFE);
        int polity = sim.foundPolity("河谷", 0xFF00BB22);
        var city = sim.city(sim.foundCityForce(polity, 128, 128, 50, "林场"));
        var resident = sim.residentsOf(city.id).getLast();
        float openingHealth = resident.hazardHealth;
        assertTrue(sim.nearby().trackResident(resident, city, 42, 192.5, 192.5, 0));

        sim.applyEnvironmentalHazards();

        assertSame(resident, sim.resident(resident.id));
        assertEquals(openingHealth, resident.hazardHealth);
        sim.nearby().releaseResident(resident.id, 42);
        sim.applyEnvironmentalHazards();

        assertNull(sim.resident(resident.id));
    }

    @Test
    void wildlifeStarvationAndSwarmDeclineResumeWhenUnobserved() {
        var sim = new SandboxSim(71, 512, SimTerrain.allLand());
        var ledger = sim.creatures();
        var wolf = ledger.add(CreatureSpecies.WOLF, 100.5, 100.5);
        var locust = ledger.add(CreatureSpecies.LOCUST, 120.5, 120.5);
        ledger.setHealth(wolf, 0.5f);
        ledger.setHealth(locust, 1.0f);
        assertTrue(sim.nearby().trackCreature(wolf, 42, wolf.x, wolf.z, 0));
        assertTrue(sim.nearby().trackCreature(locust, 43, locust.x, locust.z, 0));

        new WildlifeEcology(sim, ledger, 1).survive();

        assertSame(wolf, ledger.byId(wolf.id));
        assertSame(locust, ledger.byId(locust.id));
        assertEquals(0.5f, wolf.health);
        assertEquals(1.0f, locust.health);
        sim.nearby().releaseCreature(wolf.id, 42);
        sim.nearby().releaseCreature(locust.id, 43);
        ledger.setObservedPoints(List.of(new Point(wolf.x, wolf.z), new Point(locust.x, locust.z)), 1);
        new WildlifeEcology(sim, ledger, 2).survive();

        assertSame(wolf, ledger.byId(wolf.id));
        assertSame(locust, ledger.byId(locust.id));
        ledger.setObservedPoints(List.of(), 0);
        new WildlifeEcology(sim, ledger, 3).survive();

        assertNull(ledger.byId(wolf.id));
        assertNull(ledger.byId(locust.id));
    }

    @Test
    void onlyRemoteRatsWithoutBodiesCanDrainAnAbstractWarehouse() {
        var sim = new SandboxSim(71, 512);
        int polity = sim.foundPolity("河谷", 0xFF00BB22);
        var city = sim.city(sim.foundCityForce(polity, 128, 128, 50, "林场"));
        city.food = 100;
        city.troops = 0;
        var ledger = sim.creatures();
        var embodiedRat = ledger.add(CreatureSpecies.RAT, 145.5, 128.5);
        var watchedRat = ledger.add(CreatureSpecies.RAT, 147.5, 128.5);
        var otherRat = ledger.add(CreatureSpecies.RAT, 149.5, 128.5);
        var ecology = new WildlifeEcology(sim, ledger, 1);
        for (var rat : List.of(embodiedRat, watchedRat, otherRat)) {
            assertTrue(ecology.guide(rat));
        }

        ledger.setObservedPoints(List.of(new Point(city.x, city.z)), 1);
        ecology.settleCropLoss();
        assertEquals(100, city.food);

        assertTrue(sim.nearby().trackCreature(embodiedRat, 42, embodiedRat.x, embodiedRat.z, 0));
        ledger.setObservedPoints(List.of(new Point(watchedRat.x, watchedRat.z)), 1);
        ecology.settleCropLoss();
        assertEquals(100, city.food);

        sim.nearby().releaseCreature(embodiedRat.id, 42);
        ledger.setObservedPoints(List.of(), 0);
        ecology.settleCropLoss();
        assertEquals(98, city.food);
    }

    @Test
    void ratsCannotForageFromPhysicalFoodStock() {
        var sim = new SandboxSim(71, 512);
        sim.setTrialFrontier(true);
        int polity = sim.foundPolity("河谷", 0xFF00BB22);
        var city = sim.city(sim.foundCityForce(polity, 128, 128, 50, "林场"));
        city.food = 100;
        city.troops = 0;
        var ledger = sim.creatures();
        var ratA = ledger.add(CreatureSpecies.RAT, 145.5, 128.5);
        var ratB = ledger.add(CreatureSpecies.RAT, 147.5, 128.5);
        var ecology = new WildlifeEcology(sim, ledger, 1);

        assertFalse(ecology.guide(ratA));
        assertFalse(ecology.guide(ratB));
        ecology.settleCropLoss();
        assertEquals(100, city.food);
    }
}
