package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * item 257 的事件日志整行 / 藏行计数：G265（不画半行）、G266（藏行报 +N）。
 *
 * <p>纯算术，直接打 {@link EventLogRows}，不碰 AUI DOM。</p>
 */
class EventLogRowsTest {

    /** 12 行高全按 hud.css 的 11px 行高算。 */
    private static double[] heights(int count) {
        double[] heights = new double[count];
        for (int i = 0; i < count; i++) {
            heights[i] = 11.0d;
        }
        return heights;
    }

    // ===== G265：只画整行 =====

    @Test
    @DisplayName("G265：高度只够 2.4 行时画 2 行，绝不把第 3 行挤出半截")
    void g265NoHalfRow() {
        // 2.4 行 = 26.4px：两行 22 装得下，第三行会越界。
        assertEquals(2, EventLogRows.visible(heights(12), 12, 26.4d), "2.4 行必须只画 2 行");
        // 正好两行
        assertEquals(2, EventLogRows.visible(heights(12), 12, 22.0d), "正好两行就是两行");
        // 两行多 0.4px，仍算两行（浮点容差）
        assertEquals(2, EventLogRows.visible(heights(12), 12, 22.4d), "22.4 还是只够两行");
        // 三行临界
        assertEquals(3, EventLogRows.visible(heights(12), 12, 33.0d), "33 装得下三行");
        // 一行都装不下
        assertEquals(0, EventLogRows.visible(heights(12), 12, 10.9d), "不足一行不画");
        // 行高比可用高度大时就停
        assertEquals(1, EventLogRows.visible(new double[] {12.0d, 5.0d}, 2, 12.0d),
                "首行装得下就画一行，后面的装不下就停");
    }

    // ===== G266：藏行报 +N =====

    @Test
    @DisplayName("G266：12 条事件画 3 行时，藏起来的是 9 条（含水位线以下的旧事件）")
    void g266HiddenCount() {
        assertEquals(9, EventLogRows.hidden(12, 3), "12 条画 3 行，+N 必须是 9");
        assertEquals(0, EventLogRows.hidden(3, 3), "画全了就没有 +N");
        assertEquals(12, EventLogRows.hidden(12, 0), "一行都画不出来时，+N 是 12");
        assertEquals(0, EventLogRows.hidden(12, 20), "行数比总条数多也不能报负数");
    }

    @Test
    @DisplayName("G265/G266 连起来：装不下就停，藏的条数正好是余数")
    void rowsAndHiddenMatch() {
        int total = 12;
        double[] heights = heights(total);
        for (double available = 11.0d; available <= 132.0d; available += 11.0d) {
            int visible = EventLogRows.visible(heights, total, available);
            assertTrue(visible >= 0 && visible <= total, "行数必须在 0..总数 之间");
            assertEquals(total - visible, EventLogRows.hidden(total, visible),
                    "可用 " + available + "px 时藏的条数与行数必须对上");
        }
    }
}
