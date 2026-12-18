package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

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

    // ---------------------------------------------- Item 372 评论 e5002：高度可拖

    @Test
    @DisplayName("落盘文本三段带行数，行数缺省退回旧两段")
    void formatWithRows() {
        assertEquals("12,34,9", EventLogDrag.format(12, 34, 9));
        assertEquals("12,34", EventLogDrag.format(12, 34, 0));
        assertEquals("12,34", EventLogDrag.format(12, 34, -3));
    }

    @Test
    @DisplayName("位置解析兼容旧两段与新三段；行数解析只认三段")
    void parsePositionAndRows() {
        assertArrayEquals(new double[] {12, 34}, EventLogDrag.parsePosition("12,34"));
        assertArrayEquals(new double[] {12, 34}, EventLogDrag.parsePosition("12,34,9"));
        assertArrayEquals(new double[] {12, 34}, EventLogDrag.parsePosition("12,34,9,162"));
        assertNull(EventLogDrag.parsePosition("12"));
        assertNull(EventLogDrag.parsePosition("NaN,34,9"));
        assertEquals(Integer.valueOf(9), EventLogDrag.parseRows("12,34,9"));
        assertEquals(Integer.valueOf(9), EventLogDrag.parseRows("12,34,9,162"));
        assertNull(EventLogDrag.parseRows("12,34"));
        assertNull(EventLogDrag.parseRows("12,34,2"));
        assertNull(EventLogDrag.parseRows("12,34,x"));
        assertEquals(Double.valueOf(162), EventLogDrag.parseHeight("12,34,9,162"));
        assertNull(EventLogDrag.parseHeight("12,34,9"));
        assertNull(EventLogDrag.parseHeight("12,34,2"));
        assertNull(EventLogDrag.parseHeight("12,34,x"));
    }

    @Test
    @DisplayName("高度 = 固定占位 + 行数 × 行高，行数至少 3")
    void heightAndRowsRoundTrip() {
        assertEquals(18 + 3 * 11, EventLogDrag.heightForRows(0, 11, 18), 1e-9);
        assertEquals(18 + 5 * 11, EventLogDrag.heightForRows(5, 11, 18), 1e-9);
        assertEquals(3, EventLogDrag.rowsForHeight(10, 11, 18));
        assertEquals(8, EventLogDrag.rowsForHeight(18 + 8 * 11, 11, 18));
        assertEquals(3, EventLogDrag.rowsForHeight(18 + 8 * 11, 0, 18));
    }

    @Test
    @DisplayName("夹边：上限视口-60，下限 3 行，吸附到整数行")
    void snapHeightClamps() {
        double rowHeight = 11;
        double chrome = 18;
        double floor = 18 + 3 * 11;
        // 上限：视口 300 → cap 240 → 240 - 18 = 222 → 20.18 行 → 20 行 = 238 ≤ 240
        double cap = EventLogDrag.snapHeight(999, 300, rowHeight, chrome);
        assertTrue(cap <= 240, "cap=" + cap);
        assertTrue(cap >= floor, "cap=" + cap);
        assertEquals(20, EventLogDrag.rowsForHeight(cap, rowHeight, chrome));
        // 下限：拖到 0 也回 3 行
        assertEquals(floor, EventLogDrag.snapHeight(0, 300, rowHeight, chrome), 1e-9);
        // 中间值吸附到最近整数行
        assertEquals(18 + 7 * 11, EventLogDrag.snapHeight(18 + 7.4 * 11, 300, rowHeight, chrome), 1e-9);
        // 小视口（上限比 3 行还矮）兜底到 3 行
        assertEquals(floor, EventLogDrag.snapHeight(5, 30, rowHeight, chrome), 1e-9);
        // maxRows 与上限一致
        assertEquals(20, EventLogDrag.maxRows(300, rowHeight, chrome));
    }
}
