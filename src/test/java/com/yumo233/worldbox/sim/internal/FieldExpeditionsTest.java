package com.yumo233.worldbox.sim.internal;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.FieldOrder.Mode;
import com.yumo233.worldbox.sim.FieldOrder.State;
import com.yumo233.worldbox.sim.Mission;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimStateRecord;
import com.yumo233.worldbox.sim.SimTerrain;
import org.junit.jupiter.api.Test;

class FieldExpeditionsTest {
    @Test
    void dispatchChargesGarrisonAndRecallReturnsOnlyOnArrival() {
        World world = world(SimTerrain.allLand());
        var sim = world.sim();
        var report = sim.dispatchField(world.self(), world.home(), Mode.GARRISON, 68, 64, 3);
        int id = report.armyId();
        assertEquals(State.OUTBOUND, report.order().state());
        assertEquals(64, sim.army(id).x);
        assertEquals(9, sim.city(world.home()).troops);
        assertThrows(IllegalArgumentException.class, () -> sim.recallField(world.other(), id));

        sim.updateArmies();
        assertEquals(65, sim.army(id).x);
        for (int step = 0; step < 3; step++) {
            sim.updateArmies();
        }
        assertEquals(State.GARRISONED, sim.army(id).fieldOrder.state());
        assertFalse(sim.army(id).marching);
        assertEquals(2, sim.cities().size());

        assertEquals(State.RETURNING, sim.recallField(world.self(), id).order().state());
        sim.updateArmies();
        assertEquals(9, sim.city(world.home()).troops);
        for (int step = 0; step < 3; step++) {
            sim.updateArmies();
        }
        assertNull(sim.army(id));
        assertEquals(12, sim.city(world.home()).troops);
        assertTrue(sim.fieldReport(world.self(), id).contains("已经归队"));
        assertEquals(State.RETURNED, sim.recallField(world.self(), id).order().state());
        assertEquals(12, sim.city(world.home()).troops);
    }

    @Test
    void dailyGarrisonCountsAnExpeditionOnlyOnce() {
        World world = world(SimTerrain.allLand());
        var sim = world.sim();
        sim.dispatchField(world.self(), world.home(), Mode.GARRISON, 68, 64, 3);

        sim.loop.daily.tick();

        var city = sim.city(world.home());
        int full = SimRules.garrisonForPopulation(city.population, city.policy);
        assertEquals(full - 3, city.troops);
    }

    @Test
    void surveyRequiresArrivalAndPatrolResumesAfterReload() {
        World world = world(SimTerrain.allLand());
        int id = world.sim().dispatchField(world.self(), world.home(), Mode.PATROL, 70, 64, 2).armyId();
        assertFalse(world.sim().fieldReport(world.self(), id).contains("现场查看"));
        for (int step = 0; step < 6; step++) {
            world.sim().updateArmies();
        }
        assertEquals(State.PATROL_OUT, world.sim().army(id).fieldOrder.state());
        assertTrue(world.sim().fieldReport(world.self(), id).contains("现场查看"));
        SandboxSim restored = new SandboxSim(42, 512);
        restored.restoreState(SimStateRecord.decode(world.sim().currentState().encode()));
        assertNotNull(restored.army(id).fieldOrder.observation());
        assertEquals(world.sim().army(id).fieldOrder, restored.army(id).fieldOrder);
        restored.updateArmies();
        assertEquals(69, restored.army(id).x);
        assertEquals(2, restored.cities().size());
    }

    @Test
    void rejectsUnreachableGroundAndRespectsGuardFloor() {
        World disconnected = world((x, z) -> x != 66);
        var sim = disconnected.sim();
        assertThrows(IllegalArgumentException.class,
                () -> sim.dispatchField(disconnected.self(), disconnected.home(), Mode.SCOUT, 70, 64, 2));
        assertEquals(12, sim.city(disconnected.home()).troops);
        assertTrue(sim.armies().isEmpty());

        World guarded = world(SimTerrain.allLand());
        var withFloor = guarded.sim();
        withFloor.createMission(guarded.self(), Mission.Type.GARRISON_FLOOR, guarded.home(), 0, 0, 11);
        assertThrows(IllegalArgumentException.class,
                () -> withFloor.dispatchField(guarded.self(), guarded.home(), Mode.SCOUT, 68, 64, 2));
        int id = withFloor.dispatchField(guarded.self(), guarded.home(), Mode.SCOUT, 68, 64, 1).armyId();
        for (int step = 0; step < 4; step++) {
            withFloor.updateArmies();
        }
        assertEquals(State.SCOUTED, withFloor.army(id).fieldOrder.state());
        assertNotNull(withFloor.army(id).fieldOrder.observation());
        assertEquals(11, withFloor.city(guarded.home()).troops);
    }

    private static World world(SimTerrain terrain) {
        SandboxSim sim = new SandboxSim(42, 512, terrain);
        int self = sim.foundPolity("本国", 0xFF11CC11);
        int other = sim.foundPolity("远方", 0xFFAA1122);
        int home = sim.foundCityForce(self, 64, 64, 240, "母城");
        sim.foundCityForce(other, 384, 384, 240, "远城");
        sim.city(home).troops = 12;
        sim.setMarchSpeed(1);
        return new World(sim, self, other, home);
    }

    private record World(SandboxSim sim, int self, int other, int home) {}
}
