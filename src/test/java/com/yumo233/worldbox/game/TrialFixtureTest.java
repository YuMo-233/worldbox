package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.HashSet;
import java.util.Set;
import java.util.function.BiPredicate;

import org.junit.jupiter.api.Test;

class TrialFixtureTest {
    private record Point(int x, int z) {}

    @Test
    void returnsDeterministicGroupsOfBuildablePointsAtTheRequiredDistance() {
        BiPredicate<Integer, Integer> valid = (x, z) -> x <= 45 && z <= 30 && x % 15 == 0 && z % 15 == 0;
        TrialStarts fixture = TrialFixture.create(56, 15, valid);
        TrialStarts repeated = TrialFixture.create(56, 15, valid);
        int max = TrialStarts.MAX_PARTICIPANTS;
        var all = fixture.startsFor(max, start -> valid.test(start.x(), start.z()));

        assertEquals(max, Set.copyOf(all).size());
        for (int i = 0; i < all.size(); i++) {
            var point = all.get(i);
            assertTrue(point.x() >= 0 && point.x() < 56);
            assertTrue(point.z() >= 0 && point.z() < 56);
            for (int j = 0; j < i; j++) {
                var other = all.get(j);
                int dx = point.x() - other.x();
                int dz = point.z() - other.z();
                assertTrue(dx * dx + dz * dz >= 15 * 15);
            }
        }
        for (int count = TrialStarts.MIN_PARTICIPANTS; count <= max; count++) {
            var group = fixture.startsFor(count, start -> true);
            assertEquals(all.subList(0, count), group);
            assertEquals(group, repeated.startsFor(count, start -> true));
        }
    }

    @Test
    void boundsTerrainQueriesAndIncludesTheBoardEdges() {
        int size = Integer.MAX_VALUE;
        Set<Point> checked = new HashSet<>();
        assertThrows(IllegalArgumentException.class, () -> TrialFixture.create(size, 17, (x, z) -> {
            assertTrue(x >= 0 && x < size);
            assertTrue(z >= 0 && z < size);
            assertTrue(checked.add(new Point(x, z)));
            return false;
        }));

        assertEquals(4_096, checked.size());
        assertTrue(checked.contains(new Point(0, 0)));
        assertTrue(checked.contains(new Point(0, size - 1)));
        assertTrue(checked.contains(new Point(size - 1, 0)));
        assertTrue(checked.contains(new Point(size - 1, size - 1)));
    }

    @Test
    void rejectsWhenTheBuildablePointsCannotFitTheRequiredSpacing() {
        var failure = assertThrows(IllegalArgumentException.class,
                () -> TrialFixture.create(8, 11, (x, z) -> true));
        assertTrue(failure.getMessage().contains("12"));
    }

    @Test
    void zeroSpacingStillSelectsDistinctCoordinates() {
        var fixture = TrialFixture.create(4, 0, (x, z) -> true);
        Set<Point> selected = new HashSet<>();
        for (var start : fixture.startsFor(TrialStarts.MAX_PARTICIPANTS, point -> true)) {
            assertTrue(selected.add(new Point(start.x(), start.z())));
        }
        assertEquals(TrialStarts.MAX_PARTICIPANTS, selected.size());
    }

    @Test
    void rejectsInvalidDimensionsAndSpacingBeforeQueryingTerrain() {
        BiPredicate<Integer, Integer> unexpectedQuery = (x, z) -> fail("参数非法时不读取地形");
        assertThrows(IllegalArgumentException.class, () -> TrialFixture.create(0, 1, unexpectedQuery));
        assertThrows(IllegalArgumentException.class, () -> TrialFixture.create(16, -1, unexpectedQuery));
    }
}
