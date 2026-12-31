package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;

/** 从已有棋盘取联调用起点。正式试炼使用预先配置的起点表。 */
public final class TrialFixture {
    private static final int MAX_SAMPLES_PER_AXIS = 64;
    private static final int MAX_SEED_ATTEMPTS = 12;

    private record Point(int x, int z) {
        long distanceSquared(Point other) {
            long dx = (long) x - other.x;
            long dz = (long) z - other.z;
            return dx * dx + dz * dz;
        }
    }

    private TrialFixture() {
    }

    /**
     * 在含棋盘边界的等距采样格上，每个坐标最多检查一次，总数不超过 4096。
     * 小棋盘覆盖每一格。组内采用平面直线间距，每组按同一选点顺序取前 N 个。
     *
     * @throws IllegalArgumentException 参数无效或抽样候选未能组成 12 个满足间距的起点
     */
    public static TrialStarts create(int size, int distance, BiPredicate<Integer, Integer> valid) {
        if (size <= 0 || distance < 0) {
            throw new IllegalArgumentException("棋盘边长必须为正，起点间距不能为负数");
        }
        Objects.requireNonNull(valid, "valid");

        int samples = Math.min(size, MAX_SAMPLES_PER_AXIS);
        List<Point> candidates = new ArrayList<>();
        for (int row = 0; row < samples; row++) {
            int z = sampleCoordinate(row, samples, size);
            for (int column = 0; column < samples; column++) {
                int x = sampleCoordinate(column, samples, size);
                if (valid.test(x, z)) {
                    candidates.add(new Point(x, z));
                }
            }
        }

        int required = TrialStarts.MAX_PARTICIPANTS;
        if (candidates.size() >= required) {
            long distanceSquared = (long) distance * distance;
            int attempts = Math.min(candidates.size(), MAX_SEED_ATTEMPTS);
            for (int attempt = 0; attempt < attempts; attempt++) {
                int seed = sampleCoordinate(attempt, attempts, candidates.size());
                List<Point> chosen = choose(candidates, seed, distanceSquared, required);
                if (chosen.size() == required) {
                    return starts(size, distance, chosen);
                }
            }
        }
        throw new IllegalArgumentException("联调夹具未能从抽样候选中选出 " + required + " 个满足间距的可建起点");
    }

    private static int sampleCoordinate(int index, int samples, int size) {
        return samples == 1 ? 0 : (int) ((long) index * (size - 1) / (samples - 1));
    }

    private static List<Point> choose(List<Point> candidates, int seed, long minDistanceSquared, int required) {
        List<Point> selected = new ArrayList<>(required);
        long[] nearest = new long[candidates.size()];
        Arrays.fill(nearest, Long.MAX_VALUE);
        int next = seed;
        while (selected.size() < required) {
            Point point = candidates.get(next);
            selected.add(point);
            nearest[next] = -1;

            long farthestDistance = -1;
            for (int i = 0; i < candidates.size(); i++) {
                nearest[i] = Math.min(nearest[i], point.distanceSquared(candidates.get(i)));
                if (nearest[i] > farthestDistance) {
                    next = i;
                    farthestDistance = nearest[i];
                }
            }
            if (farthestDistance < minDistanceSquared) {
                break;
            }
        }
        return selected;
    }

    private static TrialStarts starts(int size, int distance, List<Point> chosen) {
        List<TrialStarts.Start> starts = new ArrayList<>(chosen.size());
        List<String> ids = new ArrayList<>(chosen.size());
        Map<Integer, List<String>> combinations = new HashMap<>();
        for (Point point : chosen) {
            int count = starts.size() + 1;
            String id = "fixture-" + count;
            starts.add(new TrialStarts.Start(id, point.x(), point.z()));
            ids.add(id);
            combinations.put(count, List.copyOf(ids));
        }
        var bounds = new TrialStarts.Bounds(0, 0, size - 1, size - 1);
        return new TrialStarts(bounds, distance, starts, combinations);
    }
}
