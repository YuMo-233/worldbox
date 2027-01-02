package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.Random;

import com.yumo233.worldbox.sim.SimControl;
import org.junit.jupiter.api.Test;

final class CivicCandidatesTest {
    private record Worker(int id, double cost) {}

    @Test void repeatedAttemptsKeepTheCheapestDistinctWorkersAndBreakTiesById() {
        var roster = new ArrayList<Worker>();
        for (int i = 1; i <= 625; i++) roster.add(new Worker(i, i % 17 + (i % 4) * 0.125));
        roster.add(new Worker(626, Double.POSITIVE_INFINITY));
        roster.add(new Worker(627, Double.NaN));
        var ordered = roster.stream().filter(worker -> Double.isFinite(worker.cost()))
                .sorted(Comparator.comparingDouble(Worker::cost).thenComparingInt(Worker::id)).toList();
        var random = new Random(37);
        for (int i = 0; i < 16; i++) {
            Collections.shuffle(roster, random);
            var entities = new CivicLabour.Candidates<Worker>(CivicLabour.ENTITY_PROBES);
            var residents = new CivicLabour.Candidates<Worker>(CivicLabour.ROSTER_PROBES);
            for (var worker : roster) {
                entities.offer(worker, worker.id(), worker.cost());
                residents.offer(worker, worker.id(), worker.cost());
            }
            assertEquals(ordered.subList(0, 3), entities.workers());
            assertEquals(ordered.subList(0, 4), residents.workers());
        }
    }

    @Test void fewerEligibleWorkersDoNotFillRetrySlots() {
        var workers = new CivicLabour.Candidates<Integer>(4);
        workers.offer(12, 12, Double.POSITIVE_INFINITY);
        assertTrue(workers.workers().isEmpty());
        workers.offer(9, 9, 3);
        workers.offer(3, 3, 3);
        assertEquals(List.of(3, 9), workers.workers());
    }

    @Test void observationIncludesTheRadiusOfAnyPlayerAndRejectsMissingOrInvalidPositions() {
        var visible = new CivicPresence.Observers(List.of(new SimControl.Point(0, 0), new SimControl.Point(20, 30)), 5);
        assertTrue(visible.near(23, 34));
        assertFalse(visible.near(23, 34.01));
        assertFalse(visible.near(Double.NaN, 30));
        assertFalse(new CivicPresence.Observers(List.of(), 5).near(0, 0));
    }

    @Test void residentTimingsExpireAtTheEndOfTheSampledTick() {
        try (var tick = ResidentTickMetrics.begin()) {
            ResidentTickMetrics.current().roster(13, 1);
            ResidentTickMetrics.current().roster(80, 14);
            tick.civic(130);
            assertEquals(93, tick.rosterNanos());
            assertEquals(15, tick.rosterVisits());
            assertEquals(130, tick.civicNanos());
        }
        assertNull(ResidentTickMetrics.current());
    }
}
