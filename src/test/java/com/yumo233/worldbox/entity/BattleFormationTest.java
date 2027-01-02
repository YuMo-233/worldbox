package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;

import org.junit.jupiter.api.Test;

class BattleFormationTest {
    @Test void everySoldierHasABodyUpToThirtyTwo() {
        for (int troops = 0; troops <= 32; troops++) {
            assertEquals(troops, BattleFormation.bodies(troops));
            for (int slot = 0; slot < 32; slot++) {
                assertEquals(slot < troops ? 1 : 0, BattleFormation.weight(troops, slot));
            }
        }
    }

    @Test void overflowStaysInTheLastRankAndConservesEverySoldier() {
        for (int troops : new int[] {33, 39, 40, 99, Integer.MAX_VALUE}) {
            long total = 0;
            for (int slot = 0; slot < 32; slot++) {
                int weight = BattleFormation.weight(troops, slot);
                if (slot < 24) assertEquals(1, weight);
                assertTrue(weight >= 1);
                total += weight;
            }
            assertEquals(troops, total);
            assertEquals(32, BattleFormation.bodies(troops));
        }
    }

    @Test void formationFillsFromTheMiddleAndHasFourDistinctRanks() {
        var positions = new HashSet<BattleFormation.Slot>();
        for (int slot = 0; slot < 32; slot++) {
            var position = BattleFormation.slot(slot);
            assertTrue(positions.add(position));
            assertEquals(4 + 3 * (slot / 8), position.depth());
        }
        assertEquals(0, BattleFormation.slot(0).lateral());
        assertEquals(-2, BattleFormation.slot(1).lateral());
        assertEquals(2, BattleFormation.slot(2).lateral());
    }

    @Test void frontReceivesTheSingleSoldierInItsLaneFirst() {
        int[] weights = new int[32];
        weights[10] = 1;
        weights[16] = 1;
        weights[18] = 1;
        weights[26] = 10;
        assertEquals(10, BattleFormation.reinforcement(2, slot -> weights[slot]));
        weights[10] = 0;
        assertEquals(18, BattleFormation.reinforcement(2, slot -> weights[slot]));
        weights[18] = 0;
        assertEquals(16, BattleFormation.reinforcement(2, slot -> weights[slot]));
        weights[16] = 0;
        assertEquals(26, BattleFormation.reinforcement(2, slot -> weights[slot]));
        weights[26] = 0;
        weights[1] = 1;
        assertEquals(-1, BattleFormation.reinforcement(2, slot -> weights[slot]));
    }
}
