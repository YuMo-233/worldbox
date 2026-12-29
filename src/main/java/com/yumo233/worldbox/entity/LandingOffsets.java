package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/** 把邻居的碰撞箱扩成脚底中心不能进入的矩形。最近的空位可能是两条不同边的交点。 */
final class LandingOffsets {
    static final double RADIUS = 1.25;
    private static final double GAP = 0.001;
    private static final int AXIS_LIMIT = 12;

    record Step(double x, double z) {
        double squared() { return x * x + z * z; }
    }

    private record Blocker(double left, double right, double north, double south) {
        boolean covers(Step step) {
            return step.x > left && step.x < right && step.z > north && step.z < south;
        }
    }

    private final List<Blocker> blocked = new ArrayList<>();

    void block(double left, double right, double north, double south) {
        blocked.add(new Blocker(left, right, north, south));
    }

    List<Step> candidates() {
        Set<Double> xs = new HashSet<>(Set.of(0d));
        Set<Double> zs = new HashSet<>(Set.of(0d));
        for (Blocker b : blocked) {
            xs.add(b.left - GAP);
            xs.add(b.right + GAP);
            zs.add(b.north - GAP);
            zs.add(b.south + GAP);
        }
        // 即使脚下的旧格已经被方块占据，也留几圈同一层的备选。
        Set<Step> points = new HashSet<>();
        for (int ring = 1; ring <= 3; ring++) {
            for (int i = 0; i < 8; i++) {
                double angle = i * Math.PI / 4;
                points.add(new Step(Math.cos(angle) * 0.32 * ring, Math.sin(angle) * 0.32 * ring));
            }
        }
        List<Double> nearZ = closest(zs);
        for (double x : closest(xs)) {
            for (double z : nearZ) {
                if (x != 0 || z != 0) points.add(new Step(x, z));
            }
        }
        return points.stream().filter(s -> s.squared() <= RADIUS * RADIUS)
                .filter(s -> blocked.stream().noneMatch(b -> b.covers(s)))
                .sorted(Comparator.comparingDouble(Step::squared).thenComparingDouble(Step::x)
                        .thenComparingDouble(Step::z)).toList();
    }

    private static List<Double> closest(Set<Double> values) {
        return values.stream().filter(x -> Math.abs(x) <= RADIUS)
                .sorted(Comparator.comparingDouble((Double v) -> Math.abs(v)).thenComparingDouble(v -> v))
                .limit(AXIS_LIMIT).toList();
    }
}
