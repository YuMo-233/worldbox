package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.*;
import com.yumo233.worldbox.sandbox.SandboxParams;
import org.junit.jupiter.api.Test;

class FieldLayoutTest {
    @Test void everyScaleLeavesMapSpace() {
        for (int w : new int[] {320, 360, 409, 410, 427, 480, 589, 590, 640, 787, 788, 854, 1280, 1920, 2560}) {
            for (int scale = 1; scale <= Math.min(8, w / 320); scale++) {
                int width = (w + scale - 1) / scale;
                int height = Math.max(240, width * 9 / 16);
                FieldLayout f = FieldLayout.measure(width, height);
                int row = f.ledgerWidth() + 12 + (f.stacked() ? 0 : 6 + f.controlsWidth())
                        + (f.inlineClock() ? 206 : 0);
                assertTrue(row <= width, () -> "时钟覆盖状态栏 " + f);
                assertTrue(f.ledgerWidth() >= 292);
                assertTrue(f.railTop() + f.railLimit() <= height - 82);
                assertTrue(f.railLimit() >= 72);
            }
        }
    }

    @Test void entryDoesNotDependOnAnEmptyChunk() {
        SandboxParams params = new SandboxParams(512);
        assertTrue(params.overviewY(320) > params.seaLevel() + 120);
        assertEquals(188.0, params.overviewY(192));
        assertFalse(params.nearEntities(params.overviewY(320)));
        assertFalse(params.nearEntities(Double.NaN));
        assertTrue(params.nearEntities(params.seaLevel() + 80));
        assertTrue(params.nearEntities(params.seaLevel() + 120));
    }
}
