package com.yumo233.worldbox.sim.internal;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sim.SimRules;

/** 单次野兽结算用的空间分桶，桶外的对象不进入局部查询。 */
final class EcologyGrid<T> {
    private static final double CELL_SIZE = SimRules.CREATURE_SIGHT_RADIUS;

    private final Map<Long, List<T>> cells = new HashMap<>();

    void add(T entry, double x, double z) {
        cells.computeIfAbsent(key(cell(x), cell(z)), ignored -> new ArrayList<>()).add(entry);
    }

    void move(T entry, double oldX, double oldZ, double x, double z) {
        long oldKey = key(cell(oldX), cell(oldZ));
        if (oldKey != key(cell(x), cell(z))) {
            List<T> oldBucket = cells.get(oldKey);
            oldBucket.remove(entry);
            if (oldBucket.isEmpty()) {
                cells.remove(oldKey);
            }
            add(entry, x, z);
        }
    }

    /** 返回与查询范围相交的桶，精确距离由调用者按各自规则检查。 */
    List<T> candidates(double x, double z, double radius) {
        List<T> result = new ArrayList<>();
        int maxX = cell(x + radius);
        int maxZ = cell(z + radius);
        for (long cx = cell(x - radius); cx <= maxX; cx++) {
            for (long cz = cell(z - radius); cz <= maxZ; cz++) {
                List<T> bucket = cells.get(key((int) cx, (int) cz));
                if (bucket != null) {
                    result.addAll(bucket);
                }
            }
        }
        return result;
    }

    private static int cell(double value) {
        return (int) Math.floor(value / CELL_SIZE);
    }

    private static long key(int x, int z) {
        return ((long) x << 32) | (z & 0xFFFF_FFFFL);
    }
}
