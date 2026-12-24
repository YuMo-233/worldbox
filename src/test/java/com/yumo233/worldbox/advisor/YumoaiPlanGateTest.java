package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertDoesNotThrow;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.order.PlanGate;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiTools;

/**
 * Item 677：一句话下令的大动作必须真的交出一张会弹的计划卡。
 *
 * <p>{@link PlanGate#NONE} 只 stash 不弹卡是这次阻断的根因；这里钉住生产用的
 * {@link YumoaiPlanGate} 真的走 yumoai 的 {@code submit_plan} 通道（也就是客户端
 * {@code YumoAiUi::showPlan} 那条弹卡路），而不是静默吞掉计划。</p>
 */
class YumoaiPlanGateTest {

    private final List<ApiPlan> cards = new ArrayList<>();

    @AfterEach
    void tearDown() {
        YumoAiTools.setPlanListener(null);
        YumoAiTools.setPlanCardListener(null);
    }

    @Test
    void bigActionSubmissionReachesThePlanCardChannel() {
        YumoAiTools.setPlanListener(plan -> { });
        YumoAiTools.setPlanCardListener(cards::add);

        new YumoaiPlanGate().submit(new PlanGate.PlanRequest(
                "攻打「东南城」",
                List.of("第 1/1 步：给第 7 军下令攻打「东南城」"),
                "动用军队，开打后收不回"));

        assertEquals(1, cards.size(), "大动作必须交出一张计划卡，而不是只 stash");
        ApiPlan card = cards.get(0);
        assertEquals("攻打「东南城」", card.summary, "卡片标题要是玩家看得懂的一句话");
        assertEquals(1, card.steps.size(), "步骤要原样带到卡片上");
        assertEquals("第 1/1 步：给第 7 军下令攻打「东南城」", card.steps.get(0).title);
        assertEquals("动用军队，开打后收不回", card.risk, "风险提示要带过去");
    }

    @Test
    void missingCardChannelDoesNotThrow() {
        // 没有挂计划接收方时 submit_plan 会拒绝，门禁要吞掉失败、不许把下令线程带崩
        YumoAiTools.setPlanListener(null);
        YumoAiTools.setPlanCardListener(null);
        assertDoesNotThrow(() -> new YumoaiPlanGate().submit(new PlanGate.PlanRequest(
                "攻打「东南城」", List.of("第 1/1 步：攻打"), "风险")));
        assertEquals(0, cards.size());
    }
}
