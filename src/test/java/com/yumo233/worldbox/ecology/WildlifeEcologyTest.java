package com.yumo233.worldbox.ecology;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.CreatureState;
import com.yumo233.worldbox.sim.SimHazardRules;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.CreatureLedger;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class WildlifeEcologyTest {
    private static SandboxSim world() {
        return new SandboxSim(20261206L, 512);
    }

    private static City settle(SandboxSim sim) {
        int polity = sim.foundPolity("河谷", 0xFF00BB22);
        return sim.city(sim.foundCityForce(polity, 128, 128, 50, "林场"));
    }

    @Test
    void adultsProduceOneNearbyLambPerPairAndDayEvenAfterReload() {
        SandboxSim sim = world();
        CreatureLedger herd = sim.creatures();
        herd.add(CreatureSpecies.SHEEP, 54, 60, 1);
        herd.add(CreatureSpecies.SHEEP, 56, 61, 1);
        herd.dailyRespawn(sim, 2, 32, 2);
        assertEquals(2, herd.countOf("sheep"), "未成年不能繁衍");
        SandboxSim loaded = world();
        loaded.restoreState(sim.currentState());
        for (SandboxSim copy : List.of(sim, loaded)) {
            copy.creatures().dailyRespawn(copy, 2, 32, 5);
            copy.creatures().dailyRespawn(copy, 2, 32, 5);
            assertEquals(3, copy.creatures().countOf("sheep"));
            Creature child = copy.creatures().all().stream()
                    .filter(c -> c.species == CreatureSpecies.SHEEP && c.bornDay == 5).findFirst().orElseThrow();
            assertTrue(Math.hypot(child.x - 56, child.z - 61) <= 7);
        }
        assertEquals(sim.currentState().creatures, loaded.currentState().creatures);
    }

    @Test
    void barrenOrDangerousGroundCannotBeRepopulatedUntilItRecovers() {
        boolean[] fertile = {false};
        boolean[] burning = {false};
        SimTerrain land = new SimTerrain() {
            public boolean isSettleable(int x, int z) { return x < 256; }
            public double foodYield(int x, int z) { return fertile[0] ? 1.4 : 0; }
        };
        SandboxSim sim = new SandboxSim(97, 512, land, (x, z) -> burning[0]
                ? SimHazardRules.Kind.FIRE : SimHazardRules.Kind.SAFE);
        CreatureLedger herd = sim.creatures();
        herd.dailyRespawn(sim, 2, 128, 1);
        assertEquals(0, herd.count());
        fertile[0] = true;
        burning[0] = true;
        herd.dailyRespawn(sim, 2, 128, 2);
        assertEquals(0, herd.count());
        burning[0] = false;
        for (int day = 3; day < 40; day++) herd.dailyRespawn(sim, 2, 128, day);
        assertTrue(herd.all().stream().allMatch(c -> c.x < 256));
        for (String species : List.of("sheep", "rat", "wolf", "boar")) {
            assertTrue(herd.countOf(species) > 0, species);
        }
        assertTrue(herd.count() <= 128 - SimRules.CREATURE_RAID_SIZE);
        assertEquals(0, herd.countOf("locust"));
    }

    @Test
    void winterPausesBreedingThenSpringRestartsIt() {
        SandboxSim sim = world();
        CreatureLedger herd = sim.creatures();
        herd.add(CreatureSpecies.SHEEP, 80, 80);
        herd.add(CreatureSpecies.SHEEP, 82, 81);
        herd.dailyRespawn(sim, 2, 32, SimRules.DAYS_PER_YEAR - 1);
        assertEquals(2, herd.countOf("sheep"));
        herd.dailyRespawn(sim, 2, 32, SimRules.DAYS_PER_YEAR);
        assertEquals(3, herd.countOf("sheep"));
    }

    @Test
    void starvationAndEatingPreyChangeHealthWithoutTouchingRaiders() {
        SandboxSim sim = world();
        CreatureLedger herd = sim.creatures();
        Creature hungry = herd.add(CreatureSpecies.WOLF, 420, 400);
        Creature wolf = herd.add(CreatureSpecies.WOLF, 20, 20);
        Creature sheep = herd.add(CreatureSpecies.SHEEP, 21, 20);
        Creature raider = herd.add(CreatureSpecies.BANDIT, 360, 360);
        sheep.health = 1;
        wolf.health = 12;
        wolf.state = CreatureState.HUNT;
        wolf.targetCreatureId = sheep.id;
        herd.tick(sim, 7);
        assertNull(herd.byId(sheep.id));
        assertTrue(wolf.health > 12);
        assertTrue(hungry.health < hungry.species.maxHealth());
        assertEquals(raider.species.maxHealth(), raider.health);
        float remaining = hungry.health;
        herd.tick(sim, 8);
        assertEquals(remaining, hungry.health, "同日只扣一次饥饿");
    }

    @Test
    void distantWolfDetoursAroundFireBetweenItsStartAndDestination() {
        SandboxSim sim = new SandboxSim(71, 512, SimTerrain.allLand(), (x, z) -> x == 102 && z == 100
                ? SimHazardRules.Kind.FIRE : SimHazardRules.Kind.SAFE);
        CreatureLedger herd = sim.creatures();
        herd.configure(32, 8, 0, false, 30, 60);
        Creature wolf = herd.add(CreatureSpecies.WOLF, 100.5, 100.5);
        wolf.state = CreatureState.WANDER;
        wolf.heading = 0;
        herd.tick(sim, 2);
        assertTrue(Math.abs(wolf.z - 100.5) > 1, "应绕行而非跳过营火或停在原地");
    }

    @Test
    void distantIdleWolfLeavesTheBurningCell() {
        SandboxSim sim = new SandboxSim(71, 512, SimTerrain.allLand(), (x, z) -> x == 100 && z == 100
                ? SimHazardRules.Kind.FIRE : SimHazardRules.Kind.SAFE);
        CreatureLedger herd = sim.creatures();
        herd.configure(32, 8, 0, false, 30, 60);
        Creature wolf = herd.add(CreatureSpecies.WOLF, 100.5, 100.5);
        herd.tick(sim, 2);
        assertTrue(wolf.health < wolf.species.maxHealth() && Math.hypot(wolf.x - 100.5, wolf.z - 100.5) > 1,
                "远景受伤的狼应离开火源");
    }

    @Test
    void anActiveBodyTakesWorldDamageOnlyOnce() {
        SandboxSim sim = new SandboxSim(71, 512, SimTerrain.allLand(), (x, z) -> SimHazardRules.Kind.FIRE);
        CreatureLedger herd = sim.creatures();
        Creature wolf = herd.add(CreatureSpecies.WOLF, 100.5, 100.5);
        wolf.health = 4;
        assertTrue(sim.nearby().trackCreature(wolf, 42, wolf.x, wolf.z, 0));
        herd.tick(sim, 1);
        assertEquals(4, wolf.health, "已有真身承受世界伤害，模拟不能重复扣血");
        sim.nearby().releaseCreature(wolf.id, 42);
        sim.tick();
        assertNull(herd.byId(wolf.id), "离开视野后仍由模拟结算火伤");
    }

    @Test
    void hazardsKillWildlifeAndInjuredSurvivorsRecoverOnPasture() {
        SandboxSim sim = new SandboxSim(71, 512, SimTerrain.allLand(), (x, z) -> x < 100
                ? SimHazardRules.Kind.LAVA : SimHazardRules.Kind.SAFE);
        CreatureLedger herd = sim.creatures();
        Creature lost = herd.add(CreatureSpecies.SHEEP, 20, 20);
        Creature safe = herd.add(CreatureSpecies.SHEEP, 116, 20);
        safe.health = 3;
        herd.tick(sim, 1);
        assertNull(herd.byId(lost.id));
        assertTrue(safe.health > 3);
    }

    @Test
    void locustsActuallyConsumeFoodThenDieOutWithoutRespawning() {
        SandboxSim sim = world();
        City city = settle(sim);
        CreatureLedger herd = sim.creatures();
        herd.configure(128, 1, 0, false, 30, 60);
        for (int i = 0; i < 10; i++) herd.add(CreatureSpecies.LOCUST, 148, 128, 0);
        city.food = 500;
        herd.tick(sim, 1);
        assertTrue(city.food < 500);
        for (int day = 0; day < 20; day++) sim.tick();
        assertEquals(0, herd.countOf("locust"));
    }

    @Test
    void onlyOverstockedPasturesLoseHealth() {
        SimTerrain rough = new SimTerrain() {
            public boolean isSettleable(int x, int z) { return true; }
            public double foodYield(int x, int z) { return x < 128 ? 0.6 : 1.4; }
        };
        SandboxSim sim = new SandboxSim(7, 512, rough);
        CreatureLedger herd = sim.creatures();
        for (int i = 0; i < 8; i++) {
            herd.add(CreatureSpecies.SHEEP, 24 + i, 20);
            herd.add(CreatureSpecies.SHEEP, 250 + i, 20);
        }
        herd.tick(sim, 1);
        for (Creature c : herd.all()) {
            if (c.x < 128) assertTrue(c.health < c.species.maxHealth());
            else assertEquals(c.species.maxHealth(), c.health);
        }
    }

    @Test
    void activeSwarmsPreventRepeatInfestationsWithoutChangingDisasterDates() {
        SandboxSim clear = world();
        SandboxSim infested = world();
        City city = settle(clear);
        City other = settle(infested);
        clear.setAutoDisasterEnabled(true);
        infested.setAutoDisasterEnabled(true);
        int swarms = 0;
        for (int i = 0; i < 3 * SimRules.DAYS_PER_YEAR; i++) {
            city.food = other.food = 500;
            infested.creatures().clear();
            infested.creatures().add(CreatureSpecies.LOCUST, other.x + 20, other.z);
            clear.tick();
            infested.tick();
            var natural = clear.drainAutoDisasters();
            var protectedCity = infested.drainAutoDisasters();
            assertEquals(natural.size(), protectedCity.size());
            assertTrue(protectedCity.stream().noneMatch(d -> d.kindId().equals("swarm")));
            if (natural.stream().anyMatch(d -> d.kindId().equals("swarm"))) swarms++;
        }
        assertTrue(swarms > 0, "对照组至少应抽中一次虫灾");
    }
}
