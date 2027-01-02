package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotSame;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimStateRecord;
import java.util.ArrayDeque;
import java.util.List;
import org.junit.jupiter.api.Test;

class ResidentRosterIndexTest {
    @Test
    void lookupReturnsTheCurrentRosterObjectAfterMovingAndReturning() {
        var sim = new SandboxSim(71, 512);
        int polity = sim.foundPolity("河谷", 0xff00bb22);
        var home = sim.city(sim.foundCityForce(polity, 128, 128, 50, "林场"));
        var destination = sim.city(sim.foundCityForce(polity, 256, 128, 50, "渡口"));
        Resident original = sim.residentsOf(destination.id).getLast();
        assertSame(original, sim.resident(original.id));

        assertEquals(1, sim.roster.relocateCivilians(destination, home, new ArrayDeque<>(List.of(original)), 1));
        Resident relocated = sim.residentsOf(home.id).getLast();
        assertEquals(original.id, relocated.id);
        assertNotSame(original, relocated);
        assertSame(relocated, sim.resident(original.id));

        Resident moved = sim.moveRoyalResident(relocated, home, destination);
        assertSame(moved, sim.resident(original.id));
        assertNotSame(relocated, moved);

        sim.transferResidents(destination.id, home.id);
        Resident passenger = sim.residentsOf(home.id).getLast();
        assertEquals(original.id, passenger.id);
        assertNotSame(moved, passenger);
        assertSame(passenger, sim.resident(original.id));

        sim.roster.departExpedition(home.id, List.of(passenger));
        assertNull(sim.resident(original.id));
        sim.roster.settlePassengers(home, List.of(passenger));
        Resident returned = sim.residentsOf(home.id).getLast();
        assertNotSame(passenger, returned);
        assertSame(returned, sim.resident(original.id));

        int population = home.population;
        assertSame(returned, sim.removeResident(original.id));
        assertEquals(population - 1, home.population);
        assertNull(sim.resident(original.id));
        assertNull(sim.removeResident(original.id));
    }

    @Test
    void restoreAndRestartReplacePreviouslyIndexedObjects() {
        var sim = new SandboxSim(71, 512);
        int polity = sim.foundPolity("河谷", 0xff00bb22);
        int city = sim.foundCityForce(polity, 128, 128, 50, "林场");
        Resident original = sim.residentsOf(city).getFirst();
        assertSame(original, sim.resident(original.id));

        sim.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        Resident restored = sim.residentsOf(city).getFirst();
        assertNotSame(original, restored);
        assertSame(restored, sim.resident(original.id));

        sim.resetToEmpty();
        assertNull(sim.resident(original.id));
        polity = sim.foundPolity("平原", 0xff0088bb);
        city = sim.foundCityForce(polity, 256, 256, 50, "营地");
        Resident restarted = sim.residentsOf(city).getFirst();
        assertEquals(original.id, restarted.id);
        assertSame(restarted, sim.resident(original.id));
        assertNotSame(restored, restarted);
    }

    @Test
    void directFixtureChangesAndCityRemovalAreVisibleToLookup() {
        var sim = new SandboxSim(71, 512);
        int polity = sim.foundPolity("河谷", 0xff00bb22);
        int city = sim.foundCityForce(polity, 128, 128, 50, "林场");
        List<Resident> roster = sim.state.residentsByCity.get(city);
        Resident original = roster.getFirst();
        assertSame(original, sim.resident(original.id));

        Resident replacement = new Resident(original.id, city, "居民", ResidentDuty.CITIZEN, 0);
        roster.set(0, replacement);
        assertSame(replacement, sim.resident(original.id));
        roster.clear();
        assertNull(sim.resident(original.id));

        roster.add(replacement);
        assertSame(replacement, sim.resident(original.id));
        assertTrue(sim.removePolity(polity));
        assertNull(sim.resident(original.id));
    }
}
