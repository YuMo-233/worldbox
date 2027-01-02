package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.*;

import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.HashSet;
import java.util.stream.IntStream;
import net.minecraft.core.Direction;
import org.junit.jupiter.api.Test;

final class ResidentRoutineTest {
    private final SandboxSim sim = new SandboxSim(81, 512);
    private final City city = sim.city(sim.foundCityForce(sim.foundPolity("青川", 0xff66aa88),
            100, 100, 32, "邻里"));

    @Test void familyKeepsItsAddressAfterGrowingUpAndLotsCanBeReordered() {
        var people = sim.residentsOf(city.id);
        Resident parent = people.getFirst();
        Resident child = people.getLast();
        child.parentA = parent.id;
        child.job = ResidentJob.CHILD;
        int family = ResidentRoutine.household(sim, city, child.id);
        assertEquals(parent.id, family);
        child.job = ResidentJob.FARMER;
        assertEquals(family, ResidentRoutine.household(sim, city, child.id));

        var houses = IntStream.range(0, 8).mapToObj(i ->
                new CityLayout.House(i, 80 + i * 5, 110, 5, 72, 82 + i * 5, 110, Direction.NORTH)).toList();
        assertSame(ResidentRoutine.house(city.id, family, houses),
                ResidentRoutine.house(city.id, family, houses.reversed()));
        var occupied = new HashSet<CityLayout.House>();
        for (var person : people) {
            occupied.add(ResidentRoutine.house(city.id, ResidentRoutine.household(sim, city, person.id), houses));
        }
        assertTrue(occupied.size() >= 5, "多个街区应分到住户");

        var parentYard = ResidentRoutine.address(sim, city, parent.id, null).yard();
        var childYard = ResidentRoutine.address(sim, city, child.id, null).yard();
        assertNotEquals(parentYard, childYard);
        assertTrue(Math.hypot(parentYard.x() - childYard.x(), parentYard.z() - childYard.z()) < 4);
    }

    @Test void farResidentKeepsItsIndoorFootAtNightAndWalksToWorkAfterDawn() {
        var person = sim.residentsOf(city.id).getFirst();
        person.job = ResidentJob.MINER;
        var nearby = sim.nearby();
        sim.setSpeed(1);
        var foot = new SimControl.Point(134.5, 137.5);
        assertTrue(nearby.trackResident(person, city, 51, foot.x(), 74, foot.z(), 90, ResidentActivity.SLEEPING));
        nearby.updateResidentRoutines(sim, 18_800, id -> null);
        nearby.releaseResident(person.id, 51);
        nearby.updateResidentRoutines(sim, 19_000, id -> null);
        assertEquals(74, nearby.residentFeet(person));
        assertEquals(ResidentActivity.SLEEPING, nearby.residentActivity(city, person));

        sim.setSpeed(0);
        nearby.updateResidentRoutines(sim, 25_400, id -> null);
        assertEquals(foot.x(), nearby.residentX(city, person));
        assertEquals(foot.z(), nearby.residentZ(city, person));
        sim.setSpeed(1);
        nearby.updateResidentRoutines(sim, 25_400, id -> null);
        assertEquals(2.5, Math.hypot(nearby.residentX(city, person) - foot.x(),
                nearby.residentZ(city, person) - foot.z()), 1e-6);
        assertTrue(Double.isNaN(nearby.residentFeet(person)));
        assertEquals(ResidentActivity.SEEKING_WORK, nearby.residentActivity(city, person));
        assertTrue(nearby.trackResident(person, city, 52, nearby.residentX(city, person), 76,
                nearby.residentZ(city, person), 0, ResidentActivity.SEEKING_WORK));
        nearby.updateResidentRoutines(sim, 25_600, id -> null);
        assertEquals(76, nearby.residentFeet(person));
    }

    @Test void arrivalAtWorkDoesNotShareOneCityCenter() {
        var people = sim.residentsOf(city.id);
        var addresses = new HashSet<SimControl.Point>();
        for (var person : people) {
            var target = ResidentRoutine.workplace(sim, city, ResidentJob.WOODCUTTER, person.id, null);
            assertTrue(Math.hypot(target.x() - city.x, target.z() - city.z) > 0);
            addresses.add(target);
        }
        assertEquals(people.size(), addresses.size());
        assertFalse(ResidentRoutine.homeTime(sim, 26_000, people.getFirst().id));
        assertTrue(ResidentRoutine.homeTime(sim, 18_000, people.getFirst().id));
    }
}
