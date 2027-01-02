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
    void distantBarrenSeatsAreReplacedWhenFertileAlternativesFit() {
        var starts = TrialFixture.createPlayable(256, 24, 8, (x, z) -> true,
                (x, z) -> x >= 48 && x <= 208 && z >= 48 && z <= 208
                        ? TrialFixture.RECOMMENDED : TrialFixture.RISKY);
        assertEquals(TrialStarts.MAX_PARTICIPANTS, starts.size());
        assertTrue(starts.stream().allMatch(s -> s.id().startsWith("capital-")));
        assertEquals(2, TrialFixture.chooseAiStarts(2, 24, java.util.List.of(), starts, (x, z) -> true).size());
    }

    @Test
    void playableStartsKeepSafeMarginsAndPreferFarmableLandOnSmallBoards() {
        var starts = TrialFixture.createPlayable(32, 24, 6, (x, z) -> true,
                (x, z) -> x == 16 && z == 16 ? TrialFixture.FARMABLE : TrialFixture.RISKY);

        assertEquals(1, starts.size());
        assertEquals(new TrialStarts.Start("frontier-risk-1", 16, 16), starts.getFirst());
    }

    @Test
    void recommendedStartComesFirstAndAllPlayableSpotsKeepTheirSpacing() {
        var starts = TrialFixture.createPlayable(64, 10, 6, (x, z) -> z != 32,
                (x, z) -> z == 33 ? TrialFixture.RECOMMENDED : TrialFixture.RISKY);

        assertEquals(TrialStarts.MAX_PARTICIPANTS, starts.size());
        assertEquals(new TrialStarts.Start("capital-1", 32, 33), starts.getFirst());
        for (int i = 0; i < starts.size(); i++) {
            var start = starts.get(i);
            assertTrue(start.x() >= 6 && start.x() < 58 && start.z() >= 6 && start.z() < 58);
            assertTrue(start.z() != 32);
            for (var other : starts.subList(0, i)) {
                int dx = start.x() - other.x();
                int dz = start.z() - other.z();
                assertTrue(dx * dx + dz * dz >= 100);
            }
        }
    }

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
