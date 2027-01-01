package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.Map;
import java.util.Set;

import org.junit.jupiter.api.Test;

class TrialHousingTest {
    private record Placement(int structure, boolean house) {}

    @Test
    void onlyCountsCompleteStructuresAndIgnoresClearedSpace() {
        var plan = Map.of(1L, new Placement(3, true),
                2L, new Placement(3, true),
                3L, new Placement(3, true),
                4L, new Placement(8, true),
                5L, new Placement(9, false));
        var homes = HousingSurvey.groupHomes(plan, Placement::house, Placement::structure,
                Set.of(1L, 2L, 4L, 5L)::contains);
        assertEquals(2, homes.size());
        assertEquals(0, HousingSurvey.countFinishedHomes(homes, Set.of(1L, 3L, 5L)::contains));
        assertEquals(1, HousingSurvey.countFinishedHomes(homes, Set.of(1L, 2L)::contains));
        assertEquals(2, HousingSurvey.countFinishedHomes(homes, Set.of(1L, 2L, 4L)::contains));
    }
}
