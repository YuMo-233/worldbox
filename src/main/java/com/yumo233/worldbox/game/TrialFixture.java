package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.BiPredicate;
import java.util.function.ToIntBiFunction;

/** 从已有棋盘取试玩起点，也保留联调夹具的确定性采样。 */
public final class TrialFixture {
    private static final int MAX_SAMPLES_PER_AXIS = 64;
    private static final int MAX_SEED_ATTEMPTS = 12;
    private static final int MAX_PLAYABLE_CHECKS = 256;
    public static final int RISKY = 0;
    public static final int FARMABLE = 1;
    public static final int RECOMMENDED = 2;
    public static final int MAX_AI_NATIONS = 8;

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
        List<Point> candidates = sample(size, 0, MAX_SAMPLES_PER_AXIS, valid);
        int required = TrialStarts.MAX_PARTICIPANTS;
        if (candidates.size() >= required) {
            int attempts = Math.min(candidates.size(), MAX_SEED_ATTEMPTS);
            for (int i = 0; i < attempts; i++) {
                int seed = sampleCoordinate(i, attempts, candidates.size());
                List<Point> chosen = choose(candidates, seed, (long) distance * distance, required);
                if (chosen.size() == required) return fixtureStarts(size, distance, chosen);
            }
        }
        throw new IllegalArgumentException("联调夹具未能从抽样候选中选出 " + required + " 个满足间距的可建起点");
    }

    /** 取可耕首选和符合间距的安全陆地。空间不足时保留能容纳的人数。 */
    public static List<TrialStarts.Start> createPlayable(int size, int distance, int margin,
                                                      BiPredicate<Integer, Integer> land,
                                                      ToIntBiFunction<Integer, Integer> quality) {
        if (size <= 0 || distance < 0 || margin < 1 || margin > (size - 1) / 2) {
            throw new IllegalArgumentException("棋盘尺寸、起点间距或首都边距无效");
        }
        Objects.requireNonNull(quality, "quality");
        List<Point> candidates = sample(size, margin, 128, Objects.requireNonNull(land));
        Point center = new Point(size / 2, size / 2);
        candidates.sort(Comparator.comparingLong(center::distanceSquared));

        if (candidates.isEmpty()) throw new IllegalArgumentException("试玩棋盘没有安全的首都落脚点");
        Anchor anchor = findPlayableAnchor(candidates, quality);
        long spacing = Math.max(1L, (long) distance * distance);
        List<Point> chosen = choose(candidates, anchor.index(), spacing, TrialStarts.MAX_PARTICIPANTS);
        Map<Point, Integer> scores = new HashMap<>();
        scores.put(candidates.get(anchor.index()), anchor.quality());
        // 先留出全部席位，再逐席找能活下来的替代点。不能为了优待邻国挤掉后续玩家。
        for (int slot = 1; slot < chosen.size(); slot++) {
            Point original = chosen.get(slot);
            int best = scores.computeIfAbsent(original, p -> quality.applyAsInt(p.x(), p.z()));
            if (best == RECOMMENDED) continue;
            int start = slot * 17 % candidates.size();
            int step = Math.max(1, candidates.size() / MAX_PLAYABLE_CHECKS);
            for (int k = start; k < candidates.size() && scores.size() < MAX_PLAYABLE_CHECKS; k += step) {
                Point candidate = candidates.get(k);
                if (!fits(chosen, slot, candidate, spacing)) continue;
                int score = scores.computeIfAbsent(candidate, p -> quality.applyAsInt(p.x(), p.z()));
                if (score <= best) continue;
                chosen.set(slot, candidate);
                best = score;
                if (score == RECOMMENDED) break;
            }
        }
        List<TrialStarts.Start> safe = new ArrayList<>();
        List<TrialStarts.Start> farmable = new ArrayList<>();
        List<TrialStarts.Start> risky = new ArrayList<>();
        for (int i = 0; i < chosen.size(); i++) {
            Point point = chosen.get(i);
            int score = scores.get(point);
            if (score == RECOMMENDED) {
                safe.add(new TrialStarts.Start("capital-" + (i + 1), point.x(), point.z()));
            } else {
                var start = new TrialStarts.Start("frontier-risk-" + (i + 1), point.x(), point.z());
                (score == FARMABLE ? farmable : risky).add(start);
            }
        }
        safe.addAll(farmable);
        safe.addAll(risky);
        return List.copyOf(safe);
    }

    /** 在真人落点之后按地图推荐顺序安置 AI。候选不足时由调用方取消整批落城。 */
    public static List<TrialStarts.Start> chooseAiStarts(int count, int distance, List<TrialLobby.Start> humanStarts,
                                                       List<TrialStarts.Start> candidates,
                                                       BiPredicate<Integer, Integer> valid) {
        if (count == 0 || candidates == null) return List.of();
        List<Point> used = new ArrayList<>(humanStarts.size() + count);
        var ids = new HashSet<String>();
        for (var start : humanStarts) {
            used.add(new Point(start.x(), start.z()));
            ids.add(start.id());
        }
        long minDistanceSquared = Math.max(1, (long) distance * distance);
        List<TrialStarts.Start> selected = new ArrayList<>(count);
        for (var start : candidates) {
            if (start == null || ids.contains(start.id()) || !valid.test(start.x(), start.z())) continue;
            var point = new Point(start.x(), start.z());
            if (used.stream().anyMatch(other -> point.distanceSquared(other) < minDistanceSquared)) continue;
            selected.add(start);
            used.add(point);
            ids.add(start.id());
            if (selected.size() == count) break;
        }
        return List.copyOf(selected);
    }

    private static boolean fits(List<Point> starts, int slot, Point candidate, long spacing) {
        for (int i = 0; i < starts.size(); i++) {
            if (i != slot && starts.get(i).distanceSquared(candidate) < spacing) return false;
        }
        return true;
    }

    private record Anchor(int index, int quality) {}

    private static Anchor findPlayableAnchor(List<Point> candidates, ToIntBiFunction<Integer, Integer> quality) {
        int near = Math.min(candidates.size(), MAX_PLAYABLE_CHECKS / 2);
        // 中央可能整片是山地或沙漠，剩余预算分布到更远的候选。
        int remaining = candidates.size() - near;
        int spread = Math.min(remaining, MAX_PLAYABLE_CHECKS - near);
        Anchor best = new Anchor(0, RISKY);
        for (int i = 0; i < near + spread; i++) {
            int index = i < near ? i : near + sampleCoordinate(i - near, spread, remaining);
            Point point = candidates.get(index);
            int score = quality.applyAsInt(point.x(), point.z());
            if (score == RECOMMENDED) return new Anchor(index, score);
            if (score > best.quality()) best = new Anchor(index, score);
        }
        return best;
    }

    private static List<Point> sample(int size, int margin, int samplesPerAxis,
                                      BiPredicate<Integer, Integer> land) {
        int span = size - 2 * margin;
        int samples = Math.min(span, samplesPerAxis);
        List<Point> candidates = new ArrayList<>();
        for (int row = 0; row < samples; row++) {
            int z = margin + sampleCoordinate(row, samples, span);
            for (int column = 0; column < samples; column++) {
                int x = margin + sampleCoordinate(column, samples, span);
                if (land.test(x, z)) candidates.add(new Point(x, z));
            }
        }
        return candidates;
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
            if (selected.size() == required) break;
            nearest[next] = -1;

            long farthestDistance = -1;
            for (int i = 0; i < candidates.size(); i++) {
                Point candidate = candidates.get(i);
                nearest[i] = Math.min(nearest[i], point.distanceSquared(candidate));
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

    private static TrialStarts fixtureStarts(int size, int distance, List<Point> chosen) {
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
