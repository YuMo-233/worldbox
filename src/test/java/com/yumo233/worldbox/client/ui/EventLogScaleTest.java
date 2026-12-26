package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Item 552：事件日志排版档位判定与阈值边界。 */
class EventLogScaleTest {

    @Test
    @DisplayName("宽或高任一低于阈值即进紧凑档")
    void smallWhenWidthOrHeightBelowThreshold() {
        assertTrue(EventLogScale.isCompact(159.0, 106.0));
        assertTrue(EventLogScale.isCompact(176.0, 79.0));
        assertTrue(EventLogScale.isCompact(100.0, 100.0));
    }

    @Test
    @DisplayName("恰好等于阈值算常规档（小于才进紧凑）")
    void boundaryEqualsStaysRegular() {
        assertFalse(EventLogScale.isCompact(160.0, 80.0));
        assertFalse(EventLogScale.isCompact(200.0, 100.0));
    }

    @Test
    @DisplayName("档位 class 与档位名一致")
    void classAndNameMatchTier() {
        assertEquals(EventLogScale.COMPACT_CLASS, EventLogScale.classOf(159.0, 100.0));
        assertEquals(EventLogScale.COMPACT_CLASS, EventLogScale.classOf(200.0, 79.0));
        assertEquals(EventLogScale.REGULAR_CLASS, EventLogScale.classOf(160.0, 80.0));
        assertEquals(EventLogScale.COMPACT_CLASS, EventLogScale.classOf(0.0, 0.0));
    }

    @Test
    @DisplayName("档位名：紧凑 / 常规")
    void names() {
        assertEquals("compact", EventLogScale.name(159.0, 106.0));
        assertEquals("compact", EventLogScale.name(176.0, 79.0));
        assertEquals("regular", EventLogScale.name(160.0, 80.0));
        assertEquals("regular", EventLogScale.name(176.0, 106.0));
    }
}
