package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

class HuntReachTest {
    @Test
    void requiresBodyContactInsteadOfFormerShotRange() {
        assertTrue(HuntReach.inContact(1.0, 0.0, 0.0, 0.7));
        assertFalse(HuntReach.inContact(2.0, 0.0, 0.0, 0.7));
        assertFalse(HuntReach.inContact(5.0, 0.0, 0.0, 0.7));
        assertFalse(HuntReach.inContact(1.0, 1.0, 0.0, 0.7));
    }

    @Test
    void animalsOnAnotherLevelRequireVerticalBodyContact() {
        assertTrue(HuntReach.inContact(0.1, 0.1, -0.5, 0.7));
        assertTrue(HuntReach.inContact(0.1, 0.1, 0.2, 0.7));
        assertFalse(HuntReach.inContact(0.1, 0.1, 0.5, 0.7));
    }
}
