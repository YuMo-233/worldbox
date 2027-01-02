package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.SandboxSim;

final class ResidentFamilyPresenceTest {
    private static final double RADIUS = 32;
    private static final SimControl.Point OBSERVER = new SimControl.Point(128, 128);

    private final SandboxSim sim = new SandboxSim(20261206L, 256);
    private final int polityId = sim.foundPolity("河谷", 0xff997744);
    private final int capitalId = sim.foundCityForce(polityId, 64, 64, 2, "河谷都");
    private final int cityId = sim.foundCityForce(polityId, 128, 128, 2, "河谷镇");

    @Test void newbornGetsFamilyPriorityOnlyAfterReachingAdulthood() {
        Resident child = newborn();
        Resident parent = sim.resident(ResidentRoutine.household(sim, sim.city(cityId), child.id));
        var members = List.of(member(parent, 128, true), member(child, 140, false));
        advanceTo(child.bornDay + Resident.CHILD_DAYS - 1);
        var before = ResidentFamilyPresence.assess(sim, List.of(OBSERVER), RADIUS, members);
        assertFalse(before.joinsPresent(child.id));
        assertEquals(0, before.priority(child.id));

        advanceTo(child.bornDay + Resident.CHILD_DAYS);
        var after = ResidentFamilyPresence.assess(sim, List.of(OBSERVER), RADIUS, members);
        assertTrue(after.joinsPresent(child.id));
        assertEquals(parent.id, after.partner(child.id));
    }

    @Test void bothResidentsMustShareOneObserverAndAnExistingPairIsKept() {
        Resident child = newborn();
        Resident parent = sim.resident(ResidentRoutine.household(sim, sim.city(cityId), child.id));
        advanceTo(child.bornDay + Resident.CHILD_DAYS);
        var separated = ResidentFamilyPresence.assess(sim, List.of(OBSERVER, new SimControl.Point(208, 128)),
                RADIUS, List.of(member(parent, 128, true), member(child, 208, false)));
        assertEquals(0, separated.priority(child.id));

        var together = ResidentFamilyPresence.assess(sim, List.of(OBSERVER), RADIUS,
                List.of(member(parent, 128, true), member(child, 140, true)));
        assertEquals(Set.of(parent.id, child.id), together.paired());
    }

    @Test void twoAbsentRelativesCanFillOpenSlotsWithoutDisplacingPresentResidents() {
        Resident child = newborn();
        Resident parent = sim.resident(ResidentRoutine.household(sim, sim.city(cityId), child.id));
        advanceTo(child.bornDay + Resident.CHILD_DAYS);
        var missing = ResidentFamilyPresence.assess(sim, List.of(OBSERVER), RADIUS,
                List.of(member(parent, 128, false), member(child, 140, false)));
        assertTrue(missing.priority(parent.id) > 0);
        assertTrue(missing.priority(child.id) > 0);
        assertFalse(missing.joinsPresent(parent.id));
        assertFalse(missing.joinsPresent(child.id));
    }

    private Resident newborn() {
        advanceTo(1);
        Resident child = sim.residentsOf(cityId).stream().filter(person -> person.parentA != 0).findFirst().orElseThrow();
        int household = ResidentRoutine.household(sim, sim.city(cityId), child.id);
        assertEquals(ResidentDuty.CITIZEN, sim.resident(household).duty);
        return child;
    }

    private void advanceTo(long day) {
        while (sim.day() < day) {
            sim.city(capitalId).food = 20_000;
            sim.city(cityId).food = 20_000;
            sim.tick();
        }
    }

    private static ResidentFamilyPresence.Member member(Resident person, double x, boolean present) {
        return new ResidentFamilyPresence.Member(person, x, 128, present);
    }
}
