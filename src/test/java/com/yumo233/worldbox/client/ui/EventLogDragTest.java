package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Item 372：事件日志拖动把手的夹边与落盘文本。 */
class EventLogDragTest {

    @Test
    @DisplayName("夹边：四角都在视口内，越界贴边")
    void clampKeepsLogInsideViewport() {
        assertEquals(0.0, EventLogDrag.clampX(-40, 176, 427), 1e-9);
        assertEquals(427 - 176, EventLogDrag.clampX(999, 176, 427), 1e-9);
        assertEquals(12.5, EventLogDrag.clampX(12.5, 176, 427), 1e-9);
        assertEquals(0.0, EventLogDrag.clampY(-1, 106, 240), 1e-9);
        assertEquals(240 - 106, EventLogDrag.clampY(500, 106, 240), 1e-9);
    }

    @Test
    @DisplayName("视口比日志还小时贴 0，绝不出现负坐标")
    void tinyViewportPinsToZero() {
        assertEquals(0.0, EventLogDrag.clampX(30, 176, 100), 1e-9);
        assertEquals(0.0, EventLogDrag.clampY(30, 106, 40), 1e-9);
    }

    @Test
    @DisplayName("跟手：指针位置减抓点偏移，仍受视口约束")
    void followKeepsGrabOffsetAndClamps() {
        double[] p = EventLogDrag.follow(120, 90, 10, 4, 176, 106, 427, 240);
        assertEquals(110.0, p[0], 1e-9);
        assertEquals(86.0, p[1], 1e-9);
        double[] q = EventLogDrag.follow(10, 10, 100, 20, 176, 106, 427, 240);
        assertEquals(0.0, q[0], 1e-9);
        assertEquals(0.0, q[1], 1e-9);
    }

    @Test
    @DisplayName("落盘文本往返：x,y 原样读回")
    void formatParseRoundTrip() {
        double[] back = EventLogDrag.parse(EventLogDrag.format(38.0, 144.5));
        assertNotNull(back);
        assertEquals(38.0, back[0], 1e-9);
        assertEquals(144.5, back[1], 1e-9);
    }

    @Test
    @DisplayName("坏数据一律当没存过（回到默认锚点），不抛异常")
    void badTextFallsBackToNull() {
        assertNull(EventLogDrag.parse(null));
        assertNull(EventLogDrag.parse(""));
        assertNull(EventLogDrag.parse("12"));
        assertNull(EventLogDrag.parse("a,b"));
        assertNull(EventLogDrag.parse("NaN,5"));
        assertNull(EventLogDrag.parse("12,34,56"));
    }

    @Test
    @DisplayName("写回 css 长度：整数像素不带小数")
    void cssLengthText() {
        assertEquals("38px", EventLogDrag.css(38.0));
        assertEquals("38px", EventLogDrag.css(37.96));
        assertEquals("38.5px", EventLogDrag.css(38.5));
    }
}
