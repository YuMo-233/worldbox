package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Item 372 评论 e4958：选中信息面板拖动把手的夹边与落盘文本。 */
class SelectionDragTest {

    @Test
    @DisplayName("夹边：四角都在视口内，越界贴边")
    void clampKeepsPanelInsideViewport() {
        assertEquals(0.0, SelectionDrag.clampX(-40, 176, 427), 1e-9);
        assertEquals(427 - 176, SelectionDrag.clampX(999, 176, 427), 1e-9);
        assertEquals(12.5, SelectionDrag.clampX(12.5, 176, 427), 1e-9);
        assertEquals(0.0, SelectionDrag.clampY(-1, 106, 240), 1e-9);
        assertEquals(240 - 106, SelectionDrag.clampY(500, 106, 240), 1e-9);
    }

    @Test
    @DisplayName("视口比面板还小时贴 0，绝不出现负坐标")
    void tinyViewportPinsToZero() {
        assertEquals(0.0, SelectionDrag.clampX(30, 176, 100), 1e-9);
        assertEquals(0.0, SelectionDrag.clampY(30, 106, 40), 1e-9);
    }

    @Test
    @DisplayName("跟手：指针位置减抓点偏移，仍受视口约束")
    void followKeepsGrabOffsetAndClamps() {
        double[] p = SelectionDrag.follow(120, 90, 10, 4, 176, 106, 427, 240);
        assertEquals(110.0, p[0], 1e-9);
        assertEquals(86.0, p[1], 1e-9);
        double[] q = SelectionDrag.follow(10, 10, 100, 20, 176, 106, 427, 240);
        assertEquals(0.0, q[0], 1e-9);
        assertEquals(0.0, q[1], 1e-9);
    }

    @Test
    @DisplayName("落盘文本往返：x,y 原样读回")
    void formatParseRoundTrip() {
        double[] back = SelectionDrag.parse(SelectionDrag.format(38.0, 144.5));
        assertNotNull(back);
        assertEquals(38.0, back[0], 1e-9);
        assertEquals(144.5, back[1], 1e-9);
    }

    @Test
    @DisplayName("坏数据一律当没存过（回到默认锚点），不抛异常")
    void badTextFallsBackToNull() {
        assertNull(SelectionDrag.parse(null));
        assertNull(SelectionDrag.parse(""));
        assertNull(SelectionDrag.parse("12"));
        assertNull(SelectionDrag.parse("a,b"));
        assertNull(SelectionDrag.parse("NaN,5"));
        assertNull(SelectionDrag.parse("12,34,56"));
    }

    @Test
    @DisplayName("写回 css 长度：整数像素不带小数")
    void cssLengthText() {
        assertEquals("38px", SelectionDrag.css(38.0));
        assertEquals("38px", SelectionDrag.css(37.96));
        assertEquals("38.5px", SelectionDrag.css(38.5));
    }
}
