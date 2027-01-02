package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;
import org.junit.jupiter.api.Test;

class CreatureContactTest {
    @Test
    void observationBlocksPredationWithoutEitherBody() {
        SandboxSim sim = new SandboxSim(41, 512, SimTerrain.allLand());
        var ledger = sim.creatures();
        Creature wolf = ledger.add(CreatureSpecies.WOLF, 70, 70);
        Creature sheep = ledger.add(CreatureSpecies.SHEEP, 71, 70);
        wolf.state = CreatureState.HUNT;
        wolf.targetCreatureId = sheep.id;
        ledger.setObservedPoints(List.of(new SimControl.Point(70, 70)), 12);

        ledger.tick(sim, 0);

        assertFalse(sim.nearby().hasCreature(wolf));
        assertFalse(sim.nearby().hasCreature(sheep));
        assertEquals(CreatureSpecies.SHEEP.maxHealth(), sheep.health);

        ledger.setObservedPoints(List.of(), 0);
        ledger.tick(sim, 0);

        assertEquals(CreatureSpecies.SHEEP.maxHealth() - SimRules.CREATURE_HIT_DAMAGE, sheep.health);
    }

    @Test
    void residentBodyBlocksBiteAndFarBiteRemovesOnlyTheContactedResident() {
        SandboxSim sim = withCity();
        City city = sim.city(1);
        city.troops = 0;
        List<Resident> residents = sim.residentsOf(city.id);
        Resident target = residents.getFirst();
        Resident last = residents.getLast();
        placeResidents(sim, city, 80, 100);
        assertTrue(sim.nearby().trackResident(target, city, 30, 105, 100, 0));
        Creature wolf = sim.creatures().add(CreatureSpecies.WOLF, 104, 100);
        wolf.state = CreatureState.HUNT;
        wolf.targetCityId = city.id;

        sim.creatures().tick(sim, 0);
        assertEquals(target, sim.resident(target.id));
        assertEquals(last, sim.resident(last.id));

        sim.nearby().releaseResident(target.id, 30);
        placeResident(sim, city, target, 105, 100);
        sim.creatures().tick(sim, 0);

        assertNull(sim.resident(target.id));
        assertEquals(last, sim.resident(last.id));
        assertEquals(39, city.population);
    }

    @Test
    void cityDefenseRequiresTheSoldierToReachTheCreature() {
        SandboxSim sim = withCity();
        City city = sim.city(1);
        sim.syncResidentDuties();
        Resident soldier = sim.residentsOf(city.id).getFirst();
        assertEquals(ResidentDuty.SOLDIER, soldier.duty);
        placeResidents(sim, city, 80, 100);
        Creature wolf = sim.creatures().add(CreatureSpecies.WOLF, 104, 100);
        float health = wolf.health;
        sim.creatures().add(CreatureSpecies.SHEEP, 111, 100);

        sim.creatures().tick(sim, 0);
        assertEquals(health, wolf.health);

        placeResident(sim, city, soldier, 105, 100);
        sim.creatures().tick(sim, 0);

        assertEquals(health - SimRules.CREATURE_HIT_DAMAGE, wolf.health);
        assertEquals(soldier, sim.resident(soldier.id));
    }

    @Test
    void raidDoesNotHurtObservedResidentsOrUnarrivedBandits() {
        SandboxSim sim = withCity();
        City city = sim.city(1);
        sim.syncResidentDuties();
        Resident target = sim.residentsOf(city.id).getFirst();
        placeResidents(sim, city, 80, 100);
        placeResident(sim, city, target, 100, 100);
        var ledger = sim.creatures();
        CreatureRaid raid = ledger.startRaid(sim, city.id, 6);
        assertNotNull(raid);
        Creature first = ledger.all().getFirst();
        Creature distant = ledger.all().getLast();
        first.x = city.x;
        first.z = city.z;
        for (Creature bandit : ledger.all()) {
            if (bandit == first) continue;
            bandit.x = 200 + bandit.id;
            bandit.z = 200;
        }
        ledger.setObservedPoints(List.of(new SimControl.Point(city.x, city.z)), 12);
        int troops = city.troops;

        ledger.tick(sim, 0);

        assertEquals(CreatureRaid.RaidStage.ENGAGED, raid.stage);
        assertEquals(40, city.population);
        assertEquals(troops, city.troops);
        assertEquals(CreatureSpecies.BANDIT.maxHealth(), first.health);
        assertEquals(CreatureSpecies.BANDIT.maxHealth(), distant.health);

        ledger.setObservedPoints(List.of(), 0);
        ledger.tick(sim, 0);

        assertEquals(39, city.population);
        assertNull(sim.resident(target.id));
        assertEquals(troops - 1, city.troops);
        assertEquals(CreatureSpecies.BANDIT.maxHealth() - SimRules.CREATURE_HIT_DAMAGE, first.health);
        assertEquals(CreatureSpecies.BANDIT.maxHealth(), distant.health);
    }

    @Test
    void registeredPreyMovesThroughTheHuntAndRespectsObservationAndBodyOwnership() {
        SandboxSim sim = withCity();
        City city = sim.city(1);
        var ledger = sim.creatures();
        Creature sheep = ledger.add(CreatureSpecies.SHEEP, 132, 130);
        ledger.add(CreatureSpecies.WOLF, 137, 130);
        int hunter = sim.residentsOf(city.id).getFirst().id;
        sim.civic().putHuntPursuit(new HuntPursuit(city.id, city.polityId, hunter, sheep.id, 200,
                true, false, true, 130, 64, 130));

        ledger.tick(sim, 0);
        assertEquals(132, sheep.x);
        assertEquals(130, sheep.z);

        long version = ledger.sampleVersion();
        assertTrue(ledger.moveUnobserved(sim, sheep, 131, 130));
        assertEquals(CreatureState.FLEE, sheep.state);
        assertTrue(ledger.sampleVersion() > version);

        ledger.setObservedPoints(List.of(new SimControl.Point(130, 130)), 0.5);
        assertFalse(ledger.moveUnobserved(sim, sheep, 130, 130));
        assertTrue(sim.nearby().trackCreature(sheep, 49, 131, 130, 0));
        assertFalse(ledger.moveUnobserved(sim, sheep, 132, 130));
        assertEquals(131, sheep.x);
    }

    private static SandboxSim withCity() {
        SandboxSim sim = new SandboxSim(41, 512, SimTerrain.allLand());
        int polity = sim.foundPolity("试验国", 0xff123456);
        sim.foundCityForce(polity, 100, 100, 40, "试验城");
        return sim;
    }

    private static void placeResidents(SandboxSim sim, City city, int x, int z) {
        for (Resident resident : sim.residentsOf(city.id)) placeResident(sim, city, resident, x, z);
    }

    private static void placeResident(SandboxSim sim, City city, Resident resident, int x, int z) {
        assertTrue(sim.nearby().moveUnobservedResident(city, resident, x, 64, z, ResidentActivity.RESTING));
    }
}
