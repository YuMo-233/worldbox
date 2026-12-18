package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/** Item 413：事件日志默认 4 行、点击展开最多 12 行，以及展开高度按实测行高求和。 */
class EventLogFoldTest {

    @Test
    @DisplayName("默认收起最多 4 行；高度只够 3 行时仍只画 3 行")
    void defaultCapsAtFour() {
        assertEquals(4, EventLogFold.visible(8, false));
        assertEquals(3, EventLogFold.visible(3, false));
        assertEquals(4, EventLogFold.visible(4, false));
        assertEquals(0, EventLogFold.visible(0, false));
        assertEquals(0, EventLogFold.visible(-2, false));
    }

    @Test
    @DisplayName("展开最多 12 行；候选不足 12 或高度不足时不虚报")
    void expandedCapsAtTwelve() {
        assertEquals(12, EventLogFold.visible(20, true));
        assertEquals(12, EventLogFold.visible(12, true));
        assertEquals(7, EventLogFold.visible(7, true));
        assertEquals(4, EventLogFold.visible(4, true));
    }

    @Test
    @DisplayName("展开高度按实测行高求和，缺测的行用兜底高度")
    void heightSumsMeasuredRows() {
        double[] heights = {17.0, 33.0, 17.0, 17.0};
        assertEquals(96.0, EventLogFold.heightForRows(heights, 4, 11.0, 12.0), 1e-6);
        // 请求 6 行，只量到 4 行：后 2 行各按 11px 兜底。
        assertEquals(118.0, EventLogFold.heightForRows(heights, 6, 11.0, 12.0), 1e-6);
        // 0 / 负数高度同样走兜底。
        assertEquals(52.0, EventLogFold.heightForRows(new double[] {0.0, -3.0}, 2, 20.0, 12.0), 1e-6);
    }
}
