package com.yumo233.worldbox.gametest;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.EnumMap;

import com.yumo233.worldbox.gametest.ServerTickSamples.Cadence;
import com.yumo233.worldbox.gametest.ServerTickSamples.Tick;
import org.junit.jupiter.api.Test;

final class ServerTickSamplesTest {
    @Test void cadenceUsesTheServerClockAndNeverDoubleCountsTwentiethTicks() {
        var counts = new EnumMap<Cadence, Integer>(Cadence.class);
        for (int number = 17; number < 617; number++) {
            var tick = new Tick(number, 0, 0, 0, 0, 0, 0);
            counts.merge(tick.cadence(), 1, Integer::sum);
        }
        assertEquals(480, counts.get(Cadence.ORDINARY));
        assertEquals(90, counts.get(Cadence.EVERY_5_ONLY));
        assertEquals(30, counts.get(Cadence.EVERY_20));
        var peak = new Tick(20, 100, 60, 25, 15, 10, 32);
        assertEquals(Cadence.EVERY_20, peak.cadence());
        assertEquals(40, peak.beforePost());
        assertEquals(20, peak.otherPost());
    }

    @Test void nearestRankIncludesAllWorkAndDistinguishesExactlyFivePercentFromMore() {
        var ticks = new ArrayList<Tick>();
        for (int i = 0; i < 600; i++) {
            long total = i % 20 == 0 ? 51_000_000 : 50_000_000;
            ticks.add(new Tick(i, total, total - 5_000_000, 0, 0, 0, 0));
        }
        var borderline = ServerTickSamples.summarize(ticks, ticks.size());
        assertEquals(50.0, borderline.p95Millis());
        assertEquals(50.05, borderline.meanMillis(), 1e-9);
        assertTrue(PopulationLoadGameTest.meetsTarget(borderline, 31_000_000_000L));
        ticks.set(1, new Tick(1, 50_000_001, 45_000_001, 0, 0, 0, 0));
        var slow = ServerTickSamples.summarize(ticks, ticks.size());
        assertTrue(slow.p95Millis() > 50.0);
        assertFalse(PopulationLoadGameTest.meetsTarget(slow, 31_000_000_000L));
    }

    @Test void sustainedThroughputRequiresBothTickCapacityAndElapsedTime() {
        var limit = new ServerTickSamples.Stats(19, 50, 50, 20);
        assertTrue(PopulationLoadGameTest.meetsTarget(limit, 1_000_000_000));
        assertFalse(PopulationLoadGameTest.meetsTarget(limit, 1_000_000_001));
        assertFalse(PopulationLoadGameTest.meetsTarget(limit, 0));
        var stalled = new ServerTickSamples.Stats(19, 45, 60, 1000.0 / 60);
        assertFalse(PopulationLoadGameTest.meetsTarget(stalled, 1_000_000_000));
    }
}
