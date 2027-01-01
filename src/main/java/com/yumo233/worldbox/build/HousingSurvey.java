package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.function.ToIntFunction;

/** 从规划中分出各栋住宅，再以实际落地的部件核对完工。 */
final class HousingSurvey {
    private HousingSurvey() {}

    static <P> List<long[]> groupHomes(Map<Long, P> placements, Predicate<P> isHouse,
                                       ToIntFunction<P> structure, LongPredicate hasBlock) {
        Map<Integer, List<Long>> parts = new LinkedHashMap<>();
        placements.forEach((position, placement) -> {
            if (isHouse.test(placement) && hasBlock.test(position)) {
                parts.computeIfAbsent(structure.applyAsInt(placement), ignored -> new ArrayList<>()).add(position);
            }
        });
        return parts.values().stream().map(home -> home.stream().mapToLong(Long::longValue).toArray()).toList();
    }

    static int countFinishedHomes(List<long[]> homes, LongPredicate landed) {
        int completed = 0;
        for (long[] home : homes) {
            if (Arrays.stream(home).allMatch(landed)) completed++;
        }
        return completed;
    }
}
