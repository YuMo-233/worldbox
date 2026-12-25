package com.yumo233.worldbox.sim.physics;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.element.Element;
import com.yumo233.worldbox.sim.element.ElementField;

/** {@link CollapseSim} 的地形塌落与沙塌（Item 694 · 683）。 */
class CollapseSimTest {

    @Test
    void steepCliffCollapses() {
        int[][] heights = {{10}, {1}, {1}};
        int changed = CollapseSim.collapseHeights(heights, CollapseSim.DEFAULT_DROP, 16);
        assertTrue(changed > 0);
        // 塌落后不应再存在超过阈值的落差。
        assertTrue(heights[0][0] - heights[1][0] < CollapseSim.DEFAULT_DROP);
    }

    @Test
    void gentleSlopeIsUntouched() {
        int[][] heights = {{5}, {4}, {3}};
        int changed = CollapseSim.collapseHeights(heights, CollapseSim.DEFAULT_DROP, 16);
        assertEquals(0, changed);
    }

    @Test
    void sandFallsIntoHole() {
        ElementField f = new ElementField(1, 2);
        f.set(0, 0, Element.SAND);
        int moved = CollapseSim.fallDown(f, 8);
        assertTrue(moved > 0);
        assertEquals(Element.SAND, f.get(0, 1));
    }
}
