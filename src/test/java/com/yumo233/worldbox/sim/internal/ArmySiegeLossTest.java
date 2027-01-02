package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood.HuntCargo;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.SimWorldProbe;
import com.yumo233.worldbox.sim.Stance;
import org.junit.jupiter.api.Test;

class ArmySiegeLossTest {
    @Test
    void nearAndFarSiegeDeductNamedGuardsOnceAndPreserveVisibleWorkers() {
        var scene = siege();
        var sim = scene.sim();
        var city = scene.city();
        sim.roster.syncDuties(city);
        var residents = sim.residentsOf(city.id);
        var firstGuard = residents.get(0);
        var secondGuard = residents.get(1);
        var carrier = residents.get(2);
        var bystander = residents.getLast();
        var cargo = new HuntCargo(city.id, city.polityId, carrier.id, 12, false);
        assertEquals(ResidentDuty.SOLDIER, carrier.duty);
        sim.civic().putHuntCargo(cargo);
        assertTrue(sim.nearby().trackResident(carrier, city, 101, city.x, city.z, 0));
        assertTrue(sim.nearby().trackResident(bystander, city, 102, city.x, city.z, 0));
        int originalPopulation = city.population;

        FrontBattle.attach(sim, (x, z) -> true);
        sim.army.resolveBattle(scene.army(), city);
        long front = FrontBattle.active(sim).getFirst().id();
        assertTrue(FrontBattle.report(sim, front, 15, 2));
        assertFalse(FrontBattle.report(sim, front, 15, 2));
        assertEquals(2, city.troops);
        assertEquals(1, sim.manpowerDebtOf(city.id));
        assertEquals(1, sim.manpowerDebtOf(scene.army().homeCityId));
        assertEquals(originalPopulation - 1, city.population);
        assertNull(sim.resident(secondGuard.id));
        assertSame(firstGuard, sim.resident(firstGuard.id));
        assertSame(carrier, sim.resident(carrier.id));
        assertSame(cargo, sim.civic().huntCargo(city.id));
        assertSame(bystander, sim.resident(bystander.id));
        assertEquals(SimRules.tierForPopulation(city.population), city.tier);
        assertEquals(0, city.walls);
        var growth = sim.drainGrowth();
        assertEquals(1, growth.size());
        assertEquals(originalPopulation, growth.getFirst().popBefore());
        assertEquals(city.population, growth.getFirst().popAfter());

        FrontBattle.attach(sim, (x, z) -> false);
        FrontBattle.reconcile(sim, ignored -> false);
        assertFalse(FrontBattle.report(sim, front, 15, 0));
        assertNull(sim.resident(firstGuard.id));
        assertSame(carrier, sim.resident(carrier.id));
        assertSame(bystander, sim.resident(bystander.id));
        assertEquals(ResidentDuty.CITIZEN, carrier.duty);
        assertEquals(originalPopulation - 2, city.population);
        assertEquals(city.population, sim.residentsOf(city.id).size());
        assertEquals(3, sim.manpowerDebtOf(city.id));
        assertEquals(scene.army().polityId, city.polityId);
        assertTrue(city.troops > 0);
        var transferred = sim.civic().huntCargo(city.id);
        assertEquals(city.polityId, transferred.owner());
        assertEquals(carrier.id, transferred.worker());
        assertEquals(cargo.amount(), transferred.amount());
        var battles = sim.drainBattles();
        assertEquals(1, battles.size());
        assertEquals(3, battles.getFirst().defenderLosses());
        assertEquals(battles.getFirst().attackerLosses(), sim.manpowerDebtOf(scene.army().homeCityId));
        assertTrue(battles.getFirst().cityCaptured());
    }

    @Test
    void legacyWallCountDoesNotImproveDefenseOrAppearInSnapshots() {
        var plain = siege();
        var legacy = siege();
        legacy.city().walls = 100;
        assertEquals(0, new City(legacy.city()).walls);

        plain.sim().army.resolveBattle(plain.army(), plain.city());
        legacy.sim().army.resolveBattle(legacy.army(), legacy.city());

        var plainBattle = plain.sim().drainBattles().getFirst();
        var legacyBattle = legacy.sim().drainBattles().getFirst();
        assertTrue(plainBattle.cityCaptured());
        assertEquals(plainBattle, legacyBattle);
    }

    @Test
    void unnamedGarrisonLossesDoNotSelectCivilians() {
        var scene = siege();
        var sim = scene.sim();
        var city = scene.city();
        var originalRoster = sim.residentsOf(city.id);
        assertTrue(originalRoster.stream().allMatch(person -> person.duty == ResidentDuty.CITIZEN));

        sim.army.resolveBattle(scene.army(), city);

        assertEquals(scene.army().polityId, city.polityId);
        assertEquals(3, sim.manpowerDebtOf(city.id));
        assertEquals(originalRoster, sim.residentsOf(city.id));
        assertEquals(originalRoster.size(), city.population);
    }

    private static Scene siege() {
        var sim = new SandboxSim(481L, 192, SimTerrain.allLand(), SimWorldProbe.SAFE);
        sim.setTrialFrontier(true);
        int attacker = sim.foundPolity("甲国", 0xffaa1111);
        int defender = sim.foundPolity("乙国", 0xff1111aa);
        int home = sim.foundCityForce(attacker, 48, 64, 320, "甲城");
        sim.foundCityForce(defender, 128, 128, 80, "乙国都城");
        var city = sim.city(sim.foundCityForce(defender, 80, 64, SimRules.TIER2_POPULATION, "乙国边城"));
        city.troops = 3;
        sim.setStance(attacker, defender, Stance.WAR);
        var army = sim.army(sim.spawnArmy(home, 16));
        sim.orderArmy(army.id, city.id);
        army.x = city.x;
        army.z = city.z;
        return new Scene(sim, city, army);
    }

    private record Scene(SandboxSim sim, City city, Army army) {}
}
