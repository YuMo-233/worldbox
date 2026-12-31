package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.game.TrialStarts.Bounds;
import com.yumo233.worldbox.game.TrialStarts.Start;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

class TrialStartsTest {
    private static final Bounds BOUNDS = new Bounds(0, 0, 110, 20);

    @Test
    void looks_up_each_configured_combination_in_order() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        TrialStarts starts = new TrialStarts(BOUNDS, 5, candidates, combinations);

        for (int count = 1; count <= 12; count++) {
            assertEquals(combinations.get(count), starts.startsFor(count, point -> true)
                    .stream().map(Start::id).toList());
        }
        assertEquals(List.of(candidates.get(2)), starts.startsFor(1, point -> true));
        assertEquals(List.of(candidates.get(1), candidates.getFirst()), starts.startsFor(2, point -> true));
    }

    @Test
    void keeps_the_validated_definition_and_returned_combinations_immutable() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        List<String> pair = new ArrayList<>(combinations.get(2));
        combinations.put(2, pair);
        TrialStarts starts = new TrialStarts(BOUNDS, 5, candidates, combinations);

        pair.clear();
        combinations.clear();
        candidates.clear();
        List<Start> selected = starts.startsFor(2, point -> true);
        assertEquals(List.of("s1", "s0"), selected.stream().map(Start::id).toList());
        assertThrows(UnsupportedOperationException.class, selected::clear);
    }

    @Test
    void rejects_lookup_when_a_selected_capital_is_unbuildable() {
        List<Start> candidates = candidates();
        TrialStarts starts = new TrialStarts(BOUNDS, 5, candidates, combinations(candidates));
        List<String> checked = new ArrayList<>();
        IllegalArgumentException failure = assertThrows(IllegalArgumentException.class,
                () -> starts.startsFor(2, point -> {
                    checked.add(point.id());
                    return !point.id().equals("s0");
                }));
        assertTrue(failure.getMessage().contains("s0"));
        assertEquals(List.of("s1", "s0"), checked);
        assertEquals(List.of(candidates.get(2)), starts.startsFor(1, point -> !point.id().equals("s0")));
    }

    @Test
    void rejects_unsupported_counts_on_lookup_and_in_the_definition() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        TrialStarts starts = new TrialStarts(BOUNDS, 5, candidates, combinations);
        assertThrows(IllegalArgumentException.class, () -> starts.startsFor(0, point -> true));
        assertThrows(IllegalArgumentException.class, () -> starts.startsFor(13, point -> true));
        combinations.put(13, List.of());
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 5, candidates, combinations));
    }

    @Test
    void rejects_missing_groups_and_groups_with_wrong_number_of_points() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        combinations.remove(12);
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 5, candidates, combinations));
        combinations.put(12, List.of("s1"));
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 5, candidates, combinations));
    }

    @Test
    void rejects_unknown_and_repeated_ids_in_combinations() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        combinations.put(2, List.of("s1", "unknown"));
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 5, candidates, combinations));
        combinations.put(2, List.of("s1", "s1"));
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 0, candidates, combinations));
    }

    @Test
    void rejects_blank_ids_and_duplicate_ids_or_positions_in_the_catalog() {
        assertThrows(IllegalArgumentException.class, () -> new Start(" ", 0, 0));
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        candidates.add(new Start("s1", 4, 3));
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 5, candidates, combinations));
        candidates.set(12, new Start("same-position", 3, 4));
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 5, candidates, combinations));
    }

    @Test
    void includes_bounds_endpoints_and_rejects_points_beyond_them() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        candidates.set(11, new Start("s11", 110, 20));
        TrialStarts starts = new TrialStarts(BOUNDS, 5, candidates, combinations);
        assertEquals(new Start("s0", 0, 0), starts.startsFor(12, point -> true).getFirst());
        assertEquals(new Start("s11", 110, 20), starts.startsFor(12, point -> true).getLast());

        for (Start beyond : List.of(new Start("s11", -1, 0), new Start("s11", 0, -1),
                new Start("s11", 111, 20), new Start("s11", 110, 21))) {
            candidates.set(11, beyond);
            assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 5, candidates, combinations));
        }
        assertThrows(IllegalArgumentException.class, () -> new Bounds(10, 0, 0, 20));
    }

    @Test
    void checks_exact_horizontal_distance_only_between_points_in_the_same_group() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        candidates.add(new Start("solo", 1, 0));
        combinations.put(1, List.of("solo"));
        TrialStarts starts = new TrialStarts(BOUNDS, 5, candidates, combinations);
        assertEquals("solo", starts.startsFor(1, point -> true).getFirst().id());
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, 6, candidates, combinations));
        assertThrows(IllegalArgumentException.class, () -> new TrialStarts(BOUNDS, -1, candidates, combinations));
    }

    @Test
    void compares_coordinates_across_the_full_integer_range() {
        List<Start> candidates = candidates();
        Map<Integer, List<String>> combinations = combinations(candidates);
        Bounds wide = new Bounds(Integer.MIN_VALUE, 0, Integer.MAX_VALUE, 20);
        candidates.set(1, new Start("s1", Integer.MIN_VALUE, 0));
        candidates.set(11, new Start("s11", Integer.MAX_VALUE, 0));
        TrialStarts starts = new TrialStarts(wide, 5, candidates, combinations);
        assertEquals(candidates, starts.startsFor(12, point -> true));
    }

    private static List<Start> candidates() {
        List<Start> candidates = new ArrayList<>(List.of(new Start("s0", 0, 0), new Start("s1", 3, 4)));
        for (int i = 2; i < 12; i++) {
            candidates.add(new Start("s" + i, i * 10, 0));
        }
        return candidates;
    }

    private static Map<Integer, List<String>> combinations(List<Start> candidates) {
        Map<Integer, List<String>> combinations = new HashMap<>();
        combinations.put(1, List.of("s2"));
        combinations.put(2, List.of("s1", "s0"));
        for (int count = 3; count <= 12; count++) {
            combinations.put(count, candidates.subList(0, count).stream().map(Start::id).toList());
        }
        return combinations;
    }
}
