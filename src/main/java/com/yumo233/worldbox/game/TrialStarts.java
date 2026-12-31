package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.function.Predicate;

/** 预制地图的首都候选点和按参战人数预先指定的起点组合。 */
public final class TrialStarts {
    public static final int MIN_PARTICIPANTS = 1;
    public static final int MAX_PARTICIPANTS = 12;

    public record Start(String id, int x, int z) {
        public Start {
            if (id == null || id.isBlank()) {
                throw new IllegalArgumentException("起点 ID 不能为空");
            }
        }
    }

    /** 地图允许落点的范围，四边均含端点，坐标与起点使用同一口径。 */
    public record Bounds(int minX, int minZ, int maxX, int maxZ) {
        public Bounds {
            if (minX > maxX || minZ > maxZ) {
                throw new IllegalArgumentException("起点范围的下限不能大于上限");
            }
        }

        private boolean contains(Start start) {
            return start.x() >= minX && start.x() <= maxX && start.z() >= minZ && start.z() <= maxZ;
        }
    }

    private record Position(int x, int z) {}

    private final Map<Integer, List<Start>> startsByCount;

    /**
     * @param minDistance 同组任意两个起点在 XZ 平面上的最小直线距离
     * @param combinations 从 1 到 12 的每个人数对应一组有序起点 ID，起点可在不同组复用
     * @throws IllegalArgumentException 起点或组合数据无效
     */
    public TrialStarts(Bounds bounds, int minDistance, Collection<Start> starts,
                       Map<Integer, List<String>> combinations) {
        Objects.requireNonNull(bounds, "bounds");
        if (minDistance < 0) {
            throw new IllegalArgumentException("最小起点间距不能为负数");
        }

        Map<String, Start> byId = new HashMap<>();
        Set<Position> positions = new HashSet<>();
        for (Start start : starts) {
            if (byId.putIfAbsent(start.id(), start) != null) {
                throw new IllegalArgumentException("重复的起点 ID：" + start.id());
            }
            if (!positions.add(new Position(start.x(), start.z()))) {
                throw new IllegalArgumentException("重复的起点坐标：" + start.id());
            }
            if (!bounds.contains(start)) {
                throw new IllegalArgumentException("起点越界：" + start.id());
            }
        }

        for (int count : combinations.keySet()) {
            requireSupportedCount(count);
        }
        Map<Integer, List<Start>> resolved = new HashMap<>();
        for (int count = MIN_PARTICIPANTS; count <= MAX_PARTICIPANTS; count++) {
            List<String> ids = combinations.get(count);
            if (ids == null || ids.size() != count) {
                throw new IllegalArgumentException("须为 " + count + " 人指定恰好 " + count + " 个起点");
            }
            List<Start> combination = new ArrayList<>(count);
            Set<String> seen = new HashSet<>();
            for (String id : ids) {
                Start start = byId.get(id);
                if (start == null) {
                    throw new IllegalArgumentException(count + " 人组合使用了未知起点：" + id);
                }
                if (!seen.add(id)) {
                    throw new IllegalArgumentException(count + " 人组合重复使用起点：" + id);
                }
                for (Start other : combination) {
                    if (tooClose(start, other, minDistance)) {
                        throw new IllegalArgumentException(count + " 人组合的起点间距不足："
                                + other.id() + " 与 " + id);
                    }
                }
                combination.add(start);
            }
            resolved.put(count, List.copyOf(combination));
        }
        startsByCount = Map.copyOf(resolved);
    }

    /**
     * 按配置顺序返回已通过建造检查的完整组合。建造条件由调用方提供。
     *
     * @throws IllegalArgumentException 人数超出范围，或组合中有起点不可建造
     */
    public List<Start> startsFor(int participantCount, Predicate<Start> buildable) {
        requireSupportedCount(participantCount);
        Objects.requireNonNull(buildable, "buildable");
        List<Start> combination = startsByCount.get(participantCount);
        for (Start start : combination) {
            if (!buildable.test(start)) {
                throw new IllegalArgumentException("起点不可建造：" + start.id());
            }
        }
        return combination;
    }

    private static void requireSupportedCount(int count) {
        if (count < MIN_PARTICIPANTS || count > MAX_PARTICIPANTS) {
            throw new IllegalArgumentException("参战人数须在 " + MIN_PARTICIPANTS + "～" + MAX_PARTICIPANTS + " 之间：" + count);
        }
    }

    private static boolean tooClose(Start first, Start second, int minDistance) {
        long dx = (long) first.x() - second.x();
        long dz = (long) first.z() - second.z();
        // 先按轴排除远点，剩余差值平方相加也在 long 范围内。
        if (Math.abs(dx) >= minDistance || Math.abs(dz) >= minDistance) {
            return false;
        }
        return dx * dx + dz * dz < (long) minDistance * minDistance;
    }
}
