package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.HousingCapacity;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimResidentDeath;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import org.junit.jupiter.api.Test;

import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;

class PopulationLifecycleTest {
    @Test void childrenInheritACooldownFromAParentAndKeepItAfterMovingAndLoading() {
        SandboxSim sim = world();
        int kingdom = sim.foundPolity("河谷", 0xff997744);
        int city = sim.foundCityForce(kingdom, 128, 128, 12, "河谷镇");
        assertTrue(sim.residentsOf(city).stream().mapToInt(person -> person.ageAt(sim.day())).distinct().count() > 1);

        assertEquals(1, sim.roster.births(sim.city(city), 1));
        Resident child = sim.residentsOf(city).getLast();
        Resident parentA = sim.resident(child.parentA);
        Resident parentB = sim.resident(child.parentB);
        assertTrue(child.temperament() == parentA.temperament() || child.temperament() == parentB.temperament());
        assertFalse(child.canParentAt(child.bornDay + Resident.CHILD_DAYS - 1));
        assertFalse(parentA.canParentAt(sim.day() + parentA.temperament().birthInterval() - 1));
        assertTrue(parentA.canParentAt(sim.day() + parentA.temperament().birthInterval()));
        assertEquals(child.temperament(), child.moveTo(city + 1).temperament());

        SandboxSim loaded = world();
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        assertEquals(child.temperament(), loaded.resident(child.id).temperament());
        assertEquals(parentA.lifespanDays(), loaded.resident(parentA.id).lifespanDays());
    }

    @Test void oldAgeMakesRoomForAGenuineBirthBeforeAndAfterReloading() {
        var fixture = growthFixture(false);
        var loaded = growthWorld();
        loaded.restoreState(SimStateRecord.decode(fixture.sim().currentState().encode()));
        int firstBirth = fixture.sim().nextResidentId();

        for (SandboxSim sim : List.of(fixture.sim(), loaded)) {
            List<SimResidentDeath> deaths = new ArrayList<>();
            sim.setResidentDeathSink(deaths::add);
            sim.tick();

            assertNull(sim.resident(fixture.elder().id));
            assertEquals(List.of(fixture.elder().id), deaths.stream().map(SimResidentDeath::residentId).toList());
            assertEquals(SimResidentDeath.Cause.OLD_AGE, deaths.getFirst().cause());
            assertEquals(sim.day(), deaths.getFirst().day());
            assertEquals(64, sim.city(fixture.city().id).population);
            assertEquals(64, sim.rosterSize(fixture.city().id));
            assertEquals(firstBirth + 1, sim.nextResidentId());
            Resident child = sim.resident(firstBirth);
            assertNotNull(child);
            assertEquals(sim.day(), child.bornDay);
            assertNotEquals(child.parentA, child.parentB);
            assertEquals(fixture.city().id, sim.resident(child.parentA).cityId);
            assertEquals(fixture.city().id, sim.resident(child.parentB).cityId);
            assertEquals(sim.day(), sim.resident(child.parentA).lastBirthDay);
            assertEquals(sim.day(), sim.resident(child.parentB).lastBirthDay);
        }
    }

    @Test void replacementAndRegularGrowthShareTheSameSeedGrain() {
        var fixture = growthFixture(true);
        var city = fixture.city();
        var sim = fixture.sim();
        sim.life().setCompletedHomes(city.id, 64 / HousingCapacity.PER_HOME + 1);
        city.food = CivicFood.dailyNeed(city) + 64 * SimRules.EXPAND_MIN_FOOD_DAYS;
        city.growthResidue = 0.99d;
        int firstBirth = sim.nextResidentId();

        sim.tick();

        assertEquals(firstBirth + 1, sim.nextResidentId());
        assertEquals(64, city.population);
        assertEquals(city.population, city.food / SimRules.EXPAND_MIN_FOOD_DAYS);
    }

    @Test void replacementAndRegularGrowthShareTheSameCompletedHousing() {
        var fixture = growthFixture(true);
        var city = fixture.city();
        var sim = fixture.sim();
        sim.life().setCompletedHomes(city.id, 64 / HousingCapacity.PER_HOME);
        city.growthResidue = 0.99d;
        int firstBirth = sim.nextResidentId();

        sim.tick();

        assertEquals(firstBirth + 1, sim.nextResidentId());
        assertEquals(64, city.population);
        assertTrue(city.food / SimRules.EXPAND_MIN_FOOD_DAYS > city.population);
    }

    @Test void aReplacementCannotPairSiblingsOrWaitUntilOtherParentsAreReady() {
        var fixture = growthFixture(false);
        var city = fixture.city();
        var sim = fixture.sim();
        var residents = sim.residentsOf(city.id);
        residents.forEach(person -> person.lastBirthDay = sim.day());
        for (Resident sibling : residents.subList(3, 5)) {
            sibling.parentA = residents.get(1).id;
            sibling.parentB = residents.get(2).id;
            sibling.lastBirthDay = -1;
            assertTrue(sibling.canParentAt(sim.day() + 1));
        }
        int firstBirth = sim.nextResidentId();

        sim.tick();
        assertNull(sim.resident(fixture.elder().id));
        assertEquals(63, city.population);
        assertEquals(firstBirth, sim.nextResidentId());

        sim.residentsOf(city.id).forEach(person -> person.lastBirthDay = -1);
        sim.tick();
        assertEquals(63, city.population);
        assertEquals(firstBirth, sim.nextResidentId());
    }

    @Test void lastResidentsDeathAbandonsTheCapitalAndKeepsTheOtherCity() {
        SandboxSim sim = world();
        int kingdom = sim.foundPolity("河谷", 0xff997744);
        int capital = sim.foundCityForce(kingdom, 64, 64, 1, "旧都");
        Resident elder = sim.residentsOf(capital).getFirst();
        sim.state.day = elder.lifespanDays() - elder.ageAt(0) - 1L;
        int refuge = sim.foundCityForce(kingdom, 192, 192, 8, "新城");

        sim.tick();

        assertNull(sim.resident(elder.id));
        assertNull(sim.city(capital));
        assertEquals(refuge, sim.polity(kingdom).capitalCityId);
        assertTrue(sim.residentsOf(refuge).stream().anyMatch(person -> person.duty == ResidentDuty.KING));
    }

    @Test void genuineZeroPopulationSurvivesSaveLoadUntilNormalAbandonment() {
        SandboxSim sim = world();
        int kingdom = sim.foundPolity("河谷", 0xff997744);
        int city = sim.foundCityForce(kingdom, 128, 128, 1, "河谷镇");
        sim.removeResident(sim.residentsOf(city).getFirst().id);
        assertEquals(0, sim.city(city).population);

        SandboxSim loaded = world();
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        assertEquals(0, loaded.city(city).population);
        assertEquals(0, loaded.residentCount());

        loaded.tick();
        assertNull(loaded.city(city));
        assertNull(loaded.polity(kingdom));
        assertEquals(0, loaded.residentCount());
    }

    @Test void anActiveExpeditionCanReturnToAnEmptyHomeWithItsOriginalIdentity() {
        SandboxSim sim = world();
        int kingdom = sim.foundPolity("河谷", 0xff997744);
        int city = sim.foundCityForce(kingdom, 128, 128, 1, "河谷镇");
        List<Resident> passengers = sim.residentsOf(city);
        Resident traveler = passengers.getFirst();
        sim.roster.departExpedition(city, passengers);
        Army army = new Army(1, kingdom, city, 129, 128, 1, 0);
        army.settling = true;
        sim.state.armies.put(army.id, army);
        var expedition = new ColonyExpedition(128, 128, 32, 154, 128, 1, 3,
                true, 1, null, passengers, false, "");
        sim.state.colonyExpeditions.put(army.id, expedition);

        AbandonedSettlements.settle(sim);
        assertEquals(0, sim.city(city).population);
        assertNotNull(sim.polity(kingdom));
        sim.roster.settleExpedition(sim.city(city), expedition);
        assertEquals(1, sim.city(city).population);
        assertEquals(traveler.id, sim.residentsOf(city).getFirst().id);
    }

    private record GrowthFixture(SandboxSim sim, City city, Resident elder) {}

    private static GrowthFixture growthFixture(boolean physicalFood) {
        SandboxSim sim = growthWorld();
        sim.setTrialFrontier(physicalFood);
        int kingdom = sim.foundPolity("河谷", 0xff997744);
        City city = sim.city(sim.foundCity(kingdom, 128, 128, 1, "河谷镇"));
        Resident elder = sim.residentsOf(city.id).getFirst();
        long dayBeforeDeath = elder.lifespanDays() - elder.ageAt(0) - 1L;
        sim.state.day = dayBeforeDeath - Resident.CHILD_DAYS;
        sim.addResidents(city.id, 63);
        sim.state.day = dayBeforeDeath;
        city.food = 640;
        return new GrowthFixture(sim, city, elder);
    }

    private static SandboxSim growthWorld() {
        SandboxSim sim = new SandboxSim(20261206L, 256, (x, z) -> x == 128 && z == 128);
        sim.setEndingEnabled(false);
        return sim;
    }

    private static SandboxSim world() {
        SandboxSim sim = new SandboxSim(20261206L, 256);
        sim.setEndingEnabled(false);
        return sim;
    }
}
