package com.yumo233.worldbox.sim.plant;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.element.Element;
import com.yumo233.worldbox.sim.element.ElementField;

/** {@link PlantGrowth} 的生长与焦土复原（Item 694 · 557/685）。 */
class PlantGrowthTest {

    @Test
    void grassGrowsSaplingWhenWet() {
        ElementField f = new ElementField(2, 1);
        f.set(0, 0, Element.GRASS);
        f.set(1, 0, Element.WATER);
        // 多跑几天，总有一次长树苗。
        boolean grew = false;
        for (int day = 0; day < 50 && !grew; day++) {
            PlantGrowth.grow(f, 7L, day, 0.5f);
            if (f.get(0, 0) == Element.PLANT) {
                grew = true;
            }
        }
        assertTrue(grew);
    }

    @Test
    void burntCoalRegrowsToFertileDirt() {
        ElementField f = new ElementField(2, 1);
        f.set(0, 0, Element.COAL);
        f.set(1, 0, Element.WATER);
        boolean becameDirt = false;
        for (int day = 0; day < 50 && !becameDirt; day++) {
            PlantGrowth.grow(f, 9L, day, 0.5f);
            if (f.get(0, 0) == Element.DIRT) {
                becameDirt = true;
            }
        }
        assertTrue(becameDirt, "burnt coal should regain fertility with water");
    }

    @Test
    void dryGrassDoesNotGrow() {
        ElementField f = new ElementField(2, 1);
        f.set(0, 0, Element.GRASS);
        f.set(1, 0, Element.DIRT); // 无水
        for (int day = 0; day < 30; day++) {
            PlantGrowth.grow(f, 11L, day, 0.0f);
        }
        assertEquals(Element.GRASS, f.get(0, 0));
    }
}
