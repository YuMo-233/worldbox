package com.yumo233.worldbox.sim.internal;

import java.util.AbstractList;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.stream.IntStream;

import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimStateRecord;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ResidentSocietyTest {
    @Test
    void householdHandsDownCultureAndTradeThroughBirthMigrationAndReload() {
        var sim = new SandboxSim(20261206L, 256);
        int polity = sim.foundPolity("河谷", 0xff997744);
        int cityId = sim.foundCityForce(polity, 128, 128, 2, "河谷镇");
        var city = sim.city(cityId);
        assertEquals(1, sim.roster.births(city, 1));

        var child = sim.resident(3);
        var firstParent = sim.resident(child.parentA);
        var secondParent = sim.resident(child.parentB);
        var firstCulture = ResidentSociety.culture(firstParent);
        var secondCulture = ResidentSociety.culture(secondParent);
        assertEquals(new ResidentSociety.Culture(secondCulture.language(), firstCulture.custom(), secondCulture.belief()),
                ResidentSociety.culture(child));
        assertEquals(ResidentJob.CHILD, child.job);

        var loaded = new SandboxSim(20261206L, 256);
        loaded.restoreState(SimStateRecord.decode(sim.currentState().encode()));
        var migrant = loaded.resident(child.id).moveTo(17);
        assertEquals(child.socialCode, migrant.socialCode);
        migrant.assignJob(migrant.bornDay + Resident.CHILD_DAYS, city.tier);
        assertEquals(ResidentSociety.vocation(secondParent, city.tier), migrant.job);
        assertNotEquals(ResidentJob.vocation(child.id, city.tier), migrant.job);
        assertEquals(14, ResidentSociety.workTicks(migrant, migrant.job, 16));
        migrant.duty = ResidentDuty.SOLDIER;
        migrant.assignJob(migrant.bornDay + Resident.CHILD_DAYS, city.tier);
        assertEquals(ResidentJob.WARRIOR, migrant.job);
        assertEquals(16, ResidentSociety.workTicks(migrant, ResidentJob.FARMER, 16));
    }

    @Test
    void peerCultureSpreadsInStagesAndCanLeadToAWorkshopApprenticeship() {
        var learner = new Resident(4, 1, "学徒", ResidentDuty.CITIZEN, 0);
        learner.parentA = 40;
        learner.parentB = 41;
        var cook = new Resident(6, 1, "厨师", ResidentDuty.CITIZEN, 0);
        var roster = List.of(learner, cook);
        var origin = ResidentSociety.culture(learner);
        var teacher = ResidentSociety.culture(cook);
        assertNotEquals(origin.language(), teacher.language());
        assertNotEquals(origin.custom(), teacher.custom());
        assertNotEquals(origin.belief(), teacher.belief());

        ResidentSociety.exchange(roster, 2, 8);
        assertEquals(teacher.language(), ResidentSociety.culture(learner).language());
        assertEquals(origin.custom(), ResidentSociety.culture(learner).custom());
        assertEquals(origin.belief(), ResidentSociety.culture(learner).belief());
        long learned = learner.socialCode;
        ResidentSociety.exchange(roster, 2, 8);
        assertEquals(learned, learner.socialCode);

        for (int day = 11; day <= 20; day += 3) ResidentSociety.exchange(roster, 2, day);
        assertEquals(ResidentSociety.culture(cook), ResidentSociety.culture(learner));
        learner.assignJob(20, 2);
        assertEquals(ResidentJob.COOK, learner.job);
        assertEquals(10, ResidentSociety.workTicks(learner, ResidentJob.COOK, 16));
        assertEquals(16, ResidentSociety.workTicks(learner, ResidentJob.WOODCUTTER, 16));
        learner.assignJob(20, 1);
        assertEquals(ResidentJob.WOODCUTTER, learner.job);
    }

    @Test
    void dailyContactsKeepAConstantBudgetForLargeCities() {
        var residents = IntStream.rangeClosed(1, 128)
                .mapToObj(id -> new Resident(id, 1, "", ResidentDuty.CITIZEN, 0)).toList();
        var reads = new AtomicInteger();
        List<Resident> roster = new AbstractList<>() {
            @Override public int size() { return residents.size(); }
            @Override public Resident get(int index) {
                assertTrue(reads.incrementAndGet() <= 16);
                return residents.get(index);
            }
        };

        ResidentSociety.exchange(roster, 1, 4);
        assertEquals(16, reads.get());
        assertEquals(8, residents.stream().filter(r -> r.socialCode != 0).count());
        reads.set(0);
        ResidentSociety.exchange(roster, 1, 4);
        assertEquals(8, reads.get());
        reads.set(0);
        ResidentSociety.exchange(roster, 1, 5);
        assertEquals(16, residents.stream().filter(r -> r.socialCode != 0).count());
    }
}
