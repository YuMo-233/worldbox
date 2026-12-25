package com.yumo233.worldbox.sim.hydrology;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.element.Element;
import com.yumo233.worldbox.sim.element.ElementField;

/** {@link WaterHydrology} 的流动 / 汇聚 / 结冰（Item 694 · 648）。 */
class WaterHydrologyTest {

    @Test
    void waterFlowsDownhill() {
        ElementField f = new ElementField(3, 1);
        f.set(0, 0, Element.WATER);
        // 高度：x=0 高，x=2 低。
        int[][] heights = {{5}, {3}, {1}};
        int moved = WaterHydrology.flowUntilStable(f, (x, z) -> heights[x][z], 1L, false, 8);
        assertTrue(moved > 0);
        // 水应流向更低的 x=2。
        assertEquals(Element.WATER, f.get(2, 0));
    }

    @Test
    void waterPoolsAtLowestPoint() {
        ElementField f = new ElementField(3, 1);
        f.set(0, 0, Element.WATER);
        int[][] heights = {{3}, {2}, {1}};
        WaterHydrology.flowUntilStable(f, (x, z) -> heights[x][z], 2L, false, 8);
        assertEquals(Element.WATER, f.get(2, 0), "water should pool at lowest column");
        assertEquals(Element.NONE, f.get(0, 0), "source should be drained");
    }

    @Test
    void coldFreezesWaterIntoIce() {
        ElementField f = new ElementField(2, 1);
        f.set(0, 0, Element.WATER);
        int moved = WaterHydrology.step(f, (x, z) -> 0, 3L, true, 0);
        assertTrue(moved > 0);
        assertEquals(Element.ICE, f.get(0, 0));
    }
}
