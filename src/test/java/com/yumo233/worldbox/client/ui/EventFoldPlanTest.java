package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/** 摘要行排版测试：验证「同天合并 + 连续跨天折叠 + 单天单摘要」。 */
class EventFoldPlanTest {

    private static EventFoldPlan.Item item(long day, boolean shown) {
        return new EventFoldPlan.Item(day, shown);
    }

    /** 同一天 + 同档 → 合成一条摘要，天数写成区间（这里两端相等）。 */
    @Test
    void sameDaySameTierMerges() {
        List<EventFoldPlan.Item> items = new ArrayList<>(List.of(
                item(120, true),
                item(120, false),
                item(120, false)));
        List<EventFoldPlan.Row> rows = EventFoldPlan.plan(items);
        // 行序和 items 一致：显示的那条事件先出，它后面的同天杂事折成一条摘要
        assertEquals(2, rows.size());
        assertFalse(rows.get(0).isFold());
        EventFoldPlan.Row fold = rows.get(1);
        assertTrue(fold.isFold());
        assertEquals(2, fold.count());
        assertEquals(120, fold.dayFrom());
        assertEquals(120, fold.dayTo());
    }

    /** 连续被折的事件跨了几天 → 一条摘要，天数取 min–max。 */
    @Test
    void consecutiveFoldSpansDays() {
        List<EventFoldPlan.Item> items = new ArrayList<>(List.of(
                item(130, true),
                item(125, false),
                item(124, false),
                item(120, false)));
        List<EventFoldPlan.Row> rows = EventFoldPlan.plan(items);
        // 第 0 行是显示的那条事件，摘要行在它后面
        assertEquals(2, rows.size());
        assertFalse(rows.get(0).isFold());
        EventFoldPlan.Row fold = rows.get(1);
        assertTrue(fold.isFold());
        assertEquals(3, fold.count());
        assertEquals(120, fold.dayFrom());
        assertEquals(125, fold.dayTo());
    }

    /** 被折段被一条显示的事件打断 → 分成两条摘要。 */
    @Test
    void brokenByShownEventSplits() {
        List<EventFoldPlan.Item> items = new ArrayList<>(List.of(
                item(10, false),
                item(9, true),
                item(8, false)));
        List<EventFoldPlan.Row> rows = EventFoldPlan.plan(items);
        assertEquals(3, rows.size());
        assertTrue(rows.get(0).isFold());
        assertTrue(rows.get(2).isFold());
        assertFalse(rows.get(1).isFold());
    }

    /** 全显示 → 没有摘要行，全是事件行（「全部」档行为）。 */
    @Test
    void allShownNoFold() {
        List<EventFoldPlan.Item> items = new ArrayList<>(List.of(item(5, true), item(4, true)));
        List<EventFoldPlan.Row> rows = EventFoldPlan.plan(items);
        assertEquals(2, rows.size());
        for (EventFoldPlan.Row row : rows) {
            assertFalse(row.isFold());
            assertEquals(1, row.count());
        }
    }
}
