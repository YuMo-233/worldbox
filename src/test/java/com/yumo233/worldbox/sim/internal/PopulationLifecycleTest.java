package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.Army;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimStateRecord;
import org.junit.jupiter.api.Test;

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

    private static SandboxSim world() {
        SandboxSim sim = new SandboxSim(20261206L, 256);
        sim.setEndingEnabled(false);
        return sim;
    }
}
