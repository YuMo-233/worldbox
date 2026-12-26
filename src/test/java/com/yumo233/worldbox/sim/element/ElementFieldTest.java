package com.yumo233.worldbox.sim.element;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** {@link ElementField} 的存取、计数与确定性反应扫描（Item 694 · 649/650）。 */
class ElementFieldTest {

    @Test
    void rejectsNonPositiveSize() {
        assertThrows(IllegalArgumentException.class, () -> new ElementField(0, 4));
        assertThrows(IllegalArgumentException.class, () -> new ElementField(4, 0));
    }

    @Test
    void setGetCountRoundTrip() {
        ElementField f = new ElementField(4, 3);
        assertEquals(Element.NONE, f.get(0, 0));
        f.set(1, 2, Element.FIRE);
        assertEquals(Element.FIRE, f.get(1, 2));
        assertEquals(1, f.count(Element.FIRE));
        f.set(99, 99, Element.WATER); // 越界不抛
        assertEquals(Element.NONE, f.get(99, 99));
    }

    @Test
    void fireBesideWaterIsExtinguishedDeterministically() {
        ElementField f = new ElementField(2, 1);
        f.set(0, 0, Element.FIRE);
        f.set(1, 0, Element.WATER);
        int applied = f.reactPass(12345L, 0);
        assertEquals(1, applied);
        // 火这一格必须不再是 FIRE。
        assertTrue(f.get(0, 0) != Element.FIRE);
    }

    @Test
    void reactIsDeterministicForSameSeed() {
        ElementField a = new ElementField(3, 3);
        ElementField b = new ElementField(3, 3);
        for (ElementField f : new ElementField[]{a, b}) {
            f.set(0, 0, Element.FIRE);
            f.set(1, 0, Element.WATER);
            f.set(2, 0, Element.PLANT);
        }
        a.reactChained(7L, 2);
        b.reactChained(7L, 2);
        for (int z = 0; z < 3; z++) {
            for (int x = 0; x < 3; x++) {
                assertEquals(a.get(x, z), b.get(x, z));
            }
        }
    }
}
