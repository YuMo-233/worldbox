package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood.HuntCargo;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimResidentDeath;
import com.yumo233.worldbox.sim.SimResidentDeath.Cause;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.TrialLifeState.RefugeJourney;
import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResidentMortalityTest {
    private static final SimTerrain TERRAIN = SimTerrain.allLand();
    private final List<SimResidentDeath> deaths = new ArrayList<>();
    private final SandboxSim sim = new SandboxSim(20261206L, 256, TERRAIN);
    private final int kingdom = sim.foundPolity("河谷", 0xff997744);

    ResidentMortalityTest() {
        sim.setEndingEnabled(false);
        sim.setResidentDeathSink(deaths::add);
    }

    @Test
    void oldAgeRecordsTheFinalResidentBeforeCityAbandonment() {
        City city = town(64, 1);
        var elder = sim.residentsOf(city.id).getFirst();
        long finalDay = elder.bornDay + elder.lifespanDays() - elder.ageAt(elder.bornDay);
        sim.state.day = finalDay - 1;
        sim.roster.settleNaturalDeaths();
        assertTrue(deaths.isEmpty());

        sim.tick();
        sim.roster.settleNaturalDeaths();

        assertNull(sim.resident(elder.id));
        assertNull(sim.city(city.id));
        assertEquals(List.of(new SimResidentDeath(elder.id, city.id, "human", elder.duty,
                finalDay, Cause.OLD_AGE)), deaths);
    }

    @Test
    void dailyLedgerRecordsStarvationAndOvercapacityOnlyForPeopleActuallyRemoved() {
        sim.setTrialFrontier(true);
        sim.state.day = 12;
        City hungry = town(64, 5);
        var hungryRoster = sim.residentsOf(hungry.id);
        var worker = hungryRoster.getLast();
        var victim = hungryRoster.get(hungryRoster.size() - 2);
        sim.civic().putHuntCargo(new HuntCargo(hungry.id, kingdom, worker.id, 12, false));
        hungry.food = 0;

        int capacity = SimRules.capacityFor(TERRAIN.foodYield(192, 64));
        City crowded = town(192, capacity + 1);
        var overflow = sim.residentsOf(crowded.id).getLast();
        crowded.food = crowded.population * 10;

        sim.updateCityDaily(hungry);
        sim.updateCityDaily(crowded);

        assertSame(worker, sim.resident(worker.id));
        assertNull(sim.resident(victim.id));
        assertNull(sim.resident(overflow.id));
        assertEquals(List.of(
                new SimResidentDeath(victim.id, hungry.id, "human", victim.duty, 12, Cause.STARVATION),
                new SimResidentDeath(overflow.id, crowded.id, "human", overflow.duty, 12, Cause.OVERCAPACITY)), deaths);
    }

    @Test
    void battleRecordsNamedGuardsAndDoesNotTurnMissingTroopsIntoCivilianDeaths() {
        City city = town(64, 5);
        var guard = sim.residentsOf(city.id).getFirst();
        sim.state.day = 100;
        sim.polity(kingdom).race = "skeleton";
        city.troops = 2;
        guard.duty = ResidentDuty.SOLDIER;
        assertFalse(guard.childAt(sim.day()));

        sim.roster.removeGarrisonCasualties(city, 2);
        sim.roster.removeGarrisonCasualties(city, 2);

        assertNull(sim.resident(guard.id));
        assertEquals(4, city.population);
        assertEquals(List.of(new SimResidentDeath(guard.id, city.id, "skeleton", ResidentDuty.SOLDIER,
                100, Cause.BATTLE_LOSS)), deaths);
    }

    @Test
    void onlyTheResidentWhoStarvesDuringRefugeIsRecorded() {
        sim.setTrialFrontier(true);
        sim.setSpeed(1);
        sim.state.day = 12;
        City city = town(64, 24);
        var victim = sim.residentsOf(city.id).getLast();
        sim.life().setRefuge(new RefugeJourney(city.id, kingdom, 0, 96, 64, 72, 64));
        assertTrue(deaths.isEmpty());

        city.food = 0;
        RefugeMigration.settleInTransit(sim);

        assertTrue(sim.relocating(city.id));
        assertNull(sim.resident(victim.id));
        assertEquals(23, city.population);
        assertEquals(List.of(new SimResidentDeath(victim.id, city.id, "human", ResidentDuty.CITIZEN,
                12, Cause.STARVATION)), deaths);
    }

    @Test
    void migrationAndPopulationReconciliationDoNotRecordDeaths() {
        City origin = town(64, 5);
        City destination = town(192, 3);
        var traveler = sim.residentsOf(origin.id).getFirst();
        sim.roster.departExpedition(origin.id, List.of(traveler));
        sim.roster.settlePassengers(destination, List.of(traveler));
        sim.roster.removeResidents(origin.id, 1, "分城迁出");
        sim.roster.transferRefuge(origin.id, destination.id);
        sim.roster.removeResidents(destination.id, 1, "对账");

        assertNotNull(sim.resident(traveler.id));
        assertEquals(destination.id, sim.resident(traveler.id).cityId);
        assertEquals(6, destination.population);
        assertTrue(deaths.isEmpty());
    }

    private City town(int x, int population) {
        return sim.city(sim.foundCityForce(kingdom, x, 64, population, "河谷镇"));
    }
}
