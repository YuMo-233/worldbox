package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 回报句纯函数单测（Item 373 · Phase 1 · 活 B）：一句人话 + 一行「已做的动作」，不做按钮列表。
 */
class OrderReportTest {

    @Test
    void doneReportHasHeadlineAndActionLine() {
        OrderReport report = OrderReport.done("办妥了——东南的赤岸城拿下了。", List.of(
                OrderReport.action("order_army", "军队#7 → 赤岸城#2（已下达）"),
                OrderReport.action("set_city_policy", "都城#1 改征兵")));

        assertEquals("办妥了——东南的赤岸城拿下了。", report.headline());
        assertEquals("已做的动作：order_army：军队#7 → 赤岸城#2（已下达）；set_city_policy：都城#1 改征兵",
                report.actionsLine());
        String text = report.text();
        String[] lines = text.split("\\n");
        assertEquals(2, lines.length, text);
        assertEquals("办妥了——东南的赤岸城拿下了。", lines[0]);
        assertTrue(lines[1].startsWith(OrderReport.ACTIONS_PREFIX), lines[1]);
        assertFalse(text.contains("选项") || text.contains("[按钮"), text);
    }

    @Test
    void emptyActionsStillSaysNoneInsteadOfBlank() {
        OrderReport report = OrderReport.failed("打不了：这城兵 200、墙 3 级，我们才 90。", List.of());

        assertEquals("已做的动作：无", report.actionsLine());
        assertTrue(report.text().endsWith("\n已做的动作：无"), report.text());
    }

    @Test
    void pendingReportKeepsWhatAlreadyHappened() {
        OrderReport report = OrderReport.pending("兵还差 40，我先在北城征兵，约 4 天后开打。", List.of(
                OrderReport.action("set_city_policy", "北城#5 改征兵")));

        assertTrue(report.text().contains("已做的动作：set_city_policy：北城#5 改征兵"), report.text());
    }

    @Test
    void actionWithoutToolOrSummaryStillReadable() {
        assertEquals("只写摘要", new OrderReport.DoneAction("", "只写摘要").text());
        assertEquals("order_army", new OrderReport.DoneAction("order_army", "").text());
        assertEquals("已做的动作：无", new OrderReport("", null).actionsLine());
    }
}
