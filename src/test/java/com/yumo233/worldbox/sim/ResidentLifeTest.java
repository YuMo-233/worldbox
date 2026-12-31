package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.sim.internal.SandboxSim;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class ResidentLifeTest {
    private static SandboxSim start(int people) {
        var sim = new SandboxSim(20261206L, 256);
        int country = sim.foundPolity("河谷", 0xff997744);
        int city = sim.foundCityForce(country, 128, 128, people, "河谷镇");
        sim.city(city).food = 20000;
        return sim;
    }

    @Test void singleFoundersAndHungryFamiliesCannotProduceChildren() {
        var sim = start(1);
        for (int i = 0; i < 24; i++) sim.tick();
        assertEquals(1, sim.residentCount());
        var hungry = start(4);
        hungry.city(1).food = 0;
        hungry.tick();
        assertTrue(hungry.residentsOf(1).stream().noneMatch(r -> r.parentA > 0));
    }

    @Test void childrenGrowUpAfterReloadAndCannotBeDraftedOrBecomeParentsBeforeThen() {
        var sim = start(2);
        sim.tick();
        assertEquals(3, sim.residentCount());
        Resident child = sim.resident(3);
        assertNotEquals(child.parentA, child.parentB);
        assertEquals(1, sim.resident(child.parentA).lastBirthDay);
        assertEquals(1, sim.resident(child.parentB).lastBirthDay);
        var loaded = start(1);
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        for (int i = 1; i < Resident.CHILD_DAYS; i++) {
            loaded.city(1).food = 20000;
            loaded.tick();
            if (i < Resident.BIRTH_INTERVAL) assertEquals(3, loaded.residentCount());
            assertEquals(ResidentJob.CHILD, loaded.resident(3).job);
            assertEquals(ResidentDuty.CITIZEN, loaded.resident(3).duty);
            assertEquals(-1, loaded.resident(3).lastBirthDay);
        }
        loaded.tick();
        assertNotEquals(ResidentJob.CHILD, loaded.resident(3).job);
        assertEquals(child.parentA, loaded.resident(3).moveTo(17).parentA);
    }

    @Test void siblingsAndParentsCannotPairEvenAfterAdulthood() {
        var sim = start(2);
        for (var adult : sim.residentsOf(1)) {
            adult.parentA = 91;
            adult.parentB = 92;
        }
        for (int day = 0; day < 25; day++) sim.tick();
        assertEquals(2, sim.residentCount());
        sim.resident(1).parentA = sim.resident(1).parentB = 0;
        sim.resident(2).parentA = 1;
        sim.tick();
        assertEquals(2, sim.residentCount());
    }

    @Test void boardShowsCivilianTradesAndChildrenEvenWithManySoldiers() {
        var sim = start(300);
        for (int i = 0; i < 4; i++) sim.tick();
        var jobs = sim.boardResidentSpots(16, 16).stream().map(s -> s.resident().job).toList();
        assertTrue(jobs.containsAll(java.util.List.of(ResidentJob.CHILD, ResidentJob.MAGE,
                ResidentJob.COOK, ResidentJob.BUILDER, ResidentJob.WARRIOR, ResidentJob.FARMER)), jobs.toString());
        for (int id = 1; id <= 32; id++) {
            assertNotEquals(ResidentJob.COOK, ResidentJob.vocation(id, 1));
            assertNotEquals(ResidentJob.MAGE, ResidentJob.vocation(id, 2));
        }
    }
}
