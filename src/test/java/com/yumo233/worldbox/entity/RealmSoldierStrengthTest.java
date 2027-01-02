package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class RealmSoldierStrengthTest {
    @Test
    void casualtiesOnlyCrossCompleteHealthThresholds() {
        assertEquals(3, RealmSoldierStrength.survivors(24.01, 3));
        assertEquals(2, RealmSoldierStrength.survivors(24.0, 3));
        assertEquals(1, RealmSoldierStrength.survivors(0.01, 3));
        assertEquals(0, RealmSoldierStrength.survivors(0.0, 3));
    }

    @Test
    void splittingAndMergingPreserveWounds() {
        double splitHealth = RealmSoldierStrength.resizeHealth(32.0, 3, 1);
        assertEquals(8.0, splitHealth);
        assertEquals(56.0, RealmSoldierStrength.resizeHealth(splitHealth, 1, 5));
    }

    @Test
    void largeGroupsRetainEffectiveHealthBeyondMinecraftAttributeCap() {
        int units = 150;
        double capacity = RealmSoldierStrength.capacity(units);
        double scale = RealmSoldierStrength.healthScale(units);
        assertEquals(1024.0, capacity * scale, 0.001);
        double healthAfterHit = (capacity * scale - 23.0 * scale) / scale;
        assertEquals(149, RealmSoldierStrength.survivors(healthAfterHit, units));
        assertTrue(RealmSoldierStrength.attackDamage(units) > RealmSoldierStrength.attackDamage(1));
    }
}
