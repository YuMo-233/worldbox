package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.*;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;
import org.junit.jupiter.api.Test;

final class NearbyActorsTest {
    private final SandboxSim sim = new SandboxSim(20261206L, 512);
    private final NearbyActors actors = sim.nearby();

    private Resident citizen() {
        int nation = sim.foundPolity("平洲", 0xFF338822);
        int town = sim.foundCityForce(nation, 100, 100, 32, "汀州");
        return sim.residentsOf(town).getFirst();
    }

    @Test void allObserversSeeTheSameWalkerEvenOutsideItsCity() {
        Resident r = citizen();
        City city = sim.city(r.cityId);
        assertTrue(actors.trackResident(r, city, 37, 147.5, 119.25, 73));
        assertFalse(actors.trackResident(r, city, 42, 108, 109, 0));
        actors.releaseResident(r.id, 42);
        assertTrue(actors.hasResident(r.id));
        assertEquals(73, actors.facing(r, 0));
        var spot = sim.boardResidentSpots(16, 64).getFirst();
        assertEquals(147.5, spot.x());
        assertEquals(119.25, spot.z());
        assertEquals(r.id, sim.nearestResident(147.5, 119.25, 1).resident().id);
        assertEquals(spot, sim.activeResidentSpots(List.of(new SandboxSim.Spot(147.5, 119.25)), 1, 2).getFirst());
        actors.releaseResident(r.id, 37);
        assertFalse(actors.hasResident(r.id));
        assertEquals(spot, sim.boardResidentSpots(16, 64).getFirst());
        actors.advance(sim);
        double distance = Math.hypot(actors.residentX(city, r) - spot.x(), actors.residentZ(city, r) - spot.z());
        assertEquals(2, distance, 1e-6);
        for (int i = 0; i < 40; i++) actors.advance(sim);
        assertEquals(12, actors.residentReach(city));
        assertEquals(45, actors.facing(r, 45));
    }

    @Test void aChangedOwnerCannotMoveTheReturnPointAndWalkingInvalidatesHeight() {
        Resident r = citizen();
        City city = sim.city(r.cityId);
        assertTrue(Double.isNaN(actors.residentFeet(r)));
        assertTrue(actors.trackResident(r, city, 87, 133.25, 76.9375, 94.75, 15));
        assertFalse(actors.trackResident(r, city, 88, 135, 60, 94, 15));
        actors.releaseResident(r.id, 87);
        assertEquals(76.9375, actors.residentFeet(r));
        assertEquals(133.25, actors.residentX(city, r));
        actors.advance(sim);
        assertTrue(Double.isNaN(actors.residentFeet(r)));
    }

    @Test void aBlockedAnimalDoesNotAdvanceOnTheBoard() {
        var ledger = sim.creatures();
        ledger.configure(24, 100, 0, false, 30, 60);
        Creature c = ledger.add(CreatureSpecies.SHEEP, 104, 103);
        c.state = CreatureState.WANDER;
        assertTrue(actors.trackCreature(c, 84, 105.5, 102.5, -90));
        assertFalse(actors.trackCreature(c, 93, 0, 0, 90));
        for (long time = 2; time < 10; time++) ledger.tick(sim, time);
        assertEquals(105.5, c.x);
        assertEquals(102.5, c.z);
        assertNotNull(actors.destination(c));
        assertTrue(actors.trackCreature(c, 84, 105.5, 72.9375, 104.125, -90));
        actors.releaseCreature(c.id, 93);
        assertTrue(actors.hasCreature(c));
        actors.releaseCreature(c.id, 84);
        assertFalse(actors.hasCreature(c));
        assertNull(actors.destination(c));
        assertFalse(actors.steer(c, 90, 95));
        assertEquals(72.9375, actors.creatureFeet(c));
        ledger.tick(sim, 10);
        assertTrue(Double.isNaN(actors.creatureFeet(c)));
        assertEquals(105.5 + c.species.moveSpeed(), c.x, 1e-5);
        assertEquals(104.125, c.z, 1e-5);
    }

    @Test void reloadDoesNotKeepAClaimEvenWithReusedIds() {
        Resident r = citizen();
        assertFalse(actors.trackResident(r, sim.city(r.cityId), 44, Double.NaN, 39, 0));
        assertTrue(actors.trackResident(r, sim.city(r.cityId), 44, 139, 141, 35));
        Creature c = sim.creatures().add(CreatureSpecies.WOLF, 111, 87);
        actors.trackCreature(c, 27, 117, 93, 0);
        sim.restoreState(sim.currentState());
        assertFalse(sim.nearby().hasResident(r.id));
        assertFalse(sim.nearby().hasCreature(c));
        assertEquals(117, sim.creatureById(c.id).x);
        assertEquals(93, sim.creatureById(c.id).z);
    }
}
