package com.yumo233.worldbox.entity;

import java.util.function.IntUnaryOperator;

/** 近景的兵力权重和出入口都是整数，便于在没有世界的情况下核对。 */
final class BattleFormation {
    static final int LANES = 8;
    static final int POSITIONS = 32;
    private static final int REAR = POSITIONS - LANES;
    private static final int[] LANE_ORDER = {0, -1, 1, -2, 2, -3, 3, -4};

    record Slot(int lateral, int depth) {}

    private BattleFormation() {}

    static int bodies(int troops) {
        return Math.min(POSITIONS, Math.max(0, troops));
    }

    /** 超出的兵员均分给最后一排，前面三排始终一人一个真身。 */
    static int weight(int troops, int slot) {
        int count = bodies(troops);
        if (slot < 0 || slot >= count) return 0;
        if (slot < REAR || troops <= POSITIONS) return 1;
        int reserve = troops - POSITIONS;
        return 1 + reserve / LANES + (slot - REAR < reserve % LANES ? 1 : 0);
    }

    static Slot slot(int index) {
        return new Slot(2 * LANE_ORDER[index % LANES], 4 + 3 * (index / LANES));
    }

    /** 同层的前锋各守自己的位置，优先让同列的后备单兵前进。 */
    static int reinforcement(int front, IntUnaryOperator weightAt) {
        int bestSlot = -1;
        int bestScore = Integer.MAX_VALUE;
        int frontLane = slot(front).lateral();
        for (int slot = LANES; slot < POSITIONS; slot++) {
            int weight = weightAt.applyAsInt(slot);
            if (weight <= 0) continue;
            Slot candidate = slot(slot);
            int score = Math.abs(candidate.lateral() - frontLane) * 4 + candidate.depth();
            if (weight > 1) score += 100;
            if (score < bestScore) {
                bestSlot = slot;
                bestScore = score;
            }
        }
        return bestSlot;
    }
}
