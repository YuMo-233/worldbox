package com.yumo233.worldbox.advisor;

import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;
import static com.yumo233.worldbox.advisor.PlanReceipts.Outcome.*;

class PlanReceiptsTest {
    @Test void partialFailureSurvivesLaterSuccess() {
        var batch = new PlanReceipts(2);
        batch.record(FAILED, "人口不足");
        assertFalse(batch.done());
        assertEquals("等待回执 1/2", batch.status());
        batch.record(ACCEPTED, "已派兵");
        assertTrue(batch.done());
        assertEquals("「东部」部分未执行\n人口不足\n已派兵", batch.summary("东部"));
        assertEquals("「东城」建矿场 · 部分未执行。\n人口不足\n已派兵", batch.summary("「东城」建矿场"));
        assertEquals("让「东城」优先科研 · 部分未执行。\n人口不足\n已派兵", batch.summary("让「东城」优先科研"));
    }

    @Test void distinguishesAcceptanceFromFailureAndTimeout() {
        for (var outcome : PlanReceipts.Outcome.values()) {
            var batch = new PlanReceipts(1);
            assertEquals("等待回执", batch.status());
            batch.record(outcome, "回执");
            assertEquals(switch (outcome) {
                case UNKNOWN -> "结果未知";
                case ACCEPTED -> "命令已受理";
                case FAILED -> "未执行";
                case WITHDRAWN -> "已撤回";
            }, batch.status());
        }
    }
}
