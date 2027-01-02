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
    void residentBodyBlocksBanditAndFarHitsAccumulateOnlyOnTheContactedResident() {
        SandboxSim sim = withCity();
        City city = sim.city(1);
        sim.syncResidentDuties();
        List<Resident> residents = sim.residentsOf(city.id);
        Resident target = residents.stream().filter(r -> r.duty != ResidentDuty.SOLDIER).findFirst().orElseThrow();
        Resident last = residents.getLast();
        placeResidents(sim, city, 80, 100);
        assertTrue(sim.nearby().trackResident(target, city, 30, 105, 100, 0));
        var ledger = sim.creatures();
        assertNotNull(ledger.startRaid(sim, city.id, 1));
        Creature bandit = ledger.all().getFirst();
        bandit.x = 104;
        bandit.z = 100;
        float fullHealth = SimHazardRules.RESIDENT_ENV_HEALTH;

        ledger.tick(sim, 0);
        assertEquals(target, sim.resident(target.id));
        assertEquals(fullHealth, target.hazardHealth);

        sim.nearby().releaseResident(target.id, 30);
        placeResident(sim, city, target, 105, 100);
        for (int hit = 1; hit <= 3; hit++) {
            ledger.tick(sim, 0);
            assertEquals(target, sim.resident(target.id));
            assertEquals(fullHealth * (1 - hit * 0.25f), target.hazardHealth, 0.0001f);
            assertTrue(bandit.health < CreatureSpecies.BANDIT.maxHealth(), "成年居民在遭袭后还手");
            assertEquals(40, city.population);
        }
        ledger.tick(sim, 0);

        assertNull(sim.resident(target.id));
        assertEquals(last, sim.resident(last.id));
        assertEquals(fullHealth, last.hazardHealth);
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
        assertEquals(SimHazardRules.RESIDENT_ENV_HEALTH * 0.75f, soldier.hazardHealth);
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
        assertEquals(SimHazardRules.RESIDENT_ENV_HEALTH, target.hazardHealth);
        assertEquals(CreatureSpecies.BANDIT.maxHealth(), first.health);
        assertEquals(CreatureSpecies.BANDIT.maxHealth(), distant.health);

        ledger.setObservedPoints(List.of(), 0);
        ledger.tick(sim, 0);

        assertEquals(40, city.population);
        assertEquals(target, sim.resident(target.id));
        assertEquals(troops, city.troops);
        assertEquals(SimHazardRules.RESIDENT_ENV_HEALTH * 0.75f, target.hazardHealth);
        assertEquals(CreatureSpecies.BANDIT.maxHealth() - SimRules.CREATURE_HIT_DAMAGE, first.health);
        assertEquals(CreatureSpecies.BANDIT.maxHealth(), distant.health);
    }

    @Test
    void arrivingRaidStealsStockOnceEvenWhenTheCityIsObserved() {
        SandboxSim sim = withCity();
        City city = sim.city(1);
        city.troops = 0;
        city.food = 50;
        var ledger = sim.creatures();
        var raid = ledger.startRaid(sim, city.id, 2);
        assertNotNull(raid);
        var bandits = ledger.all();
        bandits.getFirst().x = city.x;
        bandits.getFirst().z = city.z;
        ledger.setObservedPoints(List.of(new SimControl.Point(city.x, city.z)), 12);

        ledger.tick(sim, 0);

        assertEquals(50, city.food);
        assertFalse(raid.over());
        bandits.getLast().x = city.x;
        bandits.getLast().z = city.z;
        ledger.tick(sim, 0);

        assertEquals(CreatureRaid.RaidOutcome.SACKED, raid.outcome);
        assertTrue(city.food >= 0 && city.food < 50);
        int remainingStock = city.food;
        ledger.tick(sim, 0);
        assertEquals(remainingStock, city.food);
        assertEquals(40, city.population);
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

    @Test
    void wallBlocksBothSidesAndExposedCiviliansStayUnhurt() {
        ContactWall wall = new ContactWall();
        SandboxSim sim = withCity(wall);
        City city = sim.city(1);
        sim.syncResidentDuties();
        Resident guard = sim.residentsOf(city.id).getFirst();
        assertEquals(ResidentDuty.SOLDIER, guard.duty);
        Resident civilian = sim.residentsOf(city.id).stream()
                .filter(r -> r.duty != ResidentDuty.SOLDIER).findFirst().orElseThrow();
        placeResidents(sim, city, 80, 100);
        placeResident(sim, city, guard, 107, 100);
        placeResident(sim, city, civilian, 104, 101);
        Creature wolf = sim.creatures().add(CreatureSpecies.WOLF, 104, 100);
        // 视距内保留猎物，隔离日结的饥饿伤害。
        sim.creatures().add(CreatureSpecies.SHEEP, 104, 110);
        float wolfHealth = wolf.health;
        float guardHealth = guard.hazardHealth;
        float civilianHealth = civilian.hazardHealth;

        sim.creatures().tick(sim, 0);

        assertEquals(wolfHealth, wolf.health);
        assertEquals(guardHealth, guard.hazardHealth);
        assertEquals(civilianHealth, civilian.hazardHealth);

        wall.closed = false;
        sim.creatures().tick(sim, 0);

        assertEquals(wolfHealth - SimRules.CREATURE_HIT_DAMAGE, wolf.health);
        assertEquals(guardHealth * 0.75f, guard.hazardHealth);
        assertEquals(civilianHealth, civilian.hazardHealth);

        wolf.health = 8.0f;
        sim.creatures().tick(sim, 0);

        assertEquals(8.0f - SimRules.CREATURE_HIT_DAMAGE, wolf.health);
        assertEquals(guardHealth * 0.75f, guard.hazardHealth);
    }

    @Test
    void huntingStepAndBiteCannotCrossAWall() {
        ContactWall wall = new ContactWall();
        SandboxSim sim = new SandboxSim(41, 512, SimTerrain.allLand(), wall);
        var ledger = sim.creatures();
        Creature wolf = ledger.add(CreatureSpecies.WOLF, 104, 100);
        Creature sheep = ledger.add(CreatureSpecies.SHEEP, 107, 100);
        wolf.state = CreatureState.HUNT;
        wolf.targetCreatureId = sheep.id;

        ledger.tick(sim, 0);

        assertEquals(104, wolf.x);
        assertEquals(CreatureSpecies.SHEEP.maxHealth(), sheep.health);
    }

    private static final class ContactWall implements SimWorldProbe {
        private boolean closed = true;

        @Override
        public SimHazardRules.Kind hazardAt(int x, int z) {
            return SimHazardRules.Kind.SAFE;
        }

        @Override
        public double contactFeet(int x, int z) {
            return 64;
        }

        @Override
        public boolean clearContactLine(double x, double y, double z, double targetX, double targetY, double targetZ) {
            return !closed || (x < 106) == (targetX < 106);
        }
    }

    private static SandboxSim withCity() {
        return withCity(SimWorldProbe.SAFE);
    }

    private static SandboxSim withCity(SimWorldProbe probe) {
        SandboxSim sim = new SandboxSim(41, 512, SimTerrain.allLand(), probe);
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
