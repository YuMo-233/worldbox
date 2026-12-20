package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.api.ApiPlan;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * 计划卡点「就这么干」之后的三种走法（见 {@link PlanConfirm}）。
 *
 * <p>这里钉的是「别骗玩家」：有暂存就按原参数执行、没暂存就明说去问模型、模型忙就明说没执行。</p>
 */
class PlanConfirmTest {

    @AfterEach
    void clearCredit() {
        PlanConfirm.clearCredit();
    }

    @Test
    void stashedActionIsReplayedWithTheSameArguments() {
        PlanConfirm.SendMail stashed = new PlanConfirm.SendMail(2, AdvisorMailKind.DECLARE_WAR, "别逼我动手");
        ApiPlan plan = plan("向赤岩王国（#2）宣战");

        // 参谋忙不忙都不影响：有暂存就照暂存执行，不看模型复述了什么
        PlanConfirm.Outcome busy = PlanConfirm.decide(stashed, plan, true);
        PlanConfirm.Outcome idle = PlanConfirm.decide(stashed, plan, false);

        for (PlanConfirm.Outcome outcome : new PlanConfirm.Outcome[] {busy, idle}) {
            assertEquals(PlanConfirm.Step.EXECUTE, outcome.step(), "有暂存就该执行，不是重问模型");
            assertSame(stashed, outcome.action(), "执行的必须是最初调工具时记下的那份参数");
            assertEquals(2, stashed.toPolityId());
            assertEquals(AdvisorMailKind.DECLARE_WAR, stashed.kind());
            assertEquals("别逼我动手", stashed.text());
            assertEquals("对 2 号国宣战", outcome.label(), "给玩家看的汇报要写清对谁干什么");
            assertEquals("", outcome.prompt(), "执行暂存时不该再给模型发话");
        }
    }

    @Test
    void stashedReplyIsLabelledWithWhatItDoes() {
        PlanConfirm.ReplyMail accept = new PlanConfirm.ReplyMail(7L, "accept", null, "行，就这么办");
        PlanConfirm.ReplyMail reject = new PlanConfirm.ReplyMail(7L, "reject", null, "免谈");
        PlanConfirm.ReplyMail counter = new PlanConfirm.ReplyMail(7L, "counter", AdvisorMailKind.THREAT, "再逼我就打");

        assertEquals("接受第 7 号信", accept.label());
        assertEquals("拒绝第 7 号信", reject.label());
        assertEquals("反提第 7 号信", counter.label());
        assertEquals(PlanConfirm.Step.EXECUTE, PlanConfirm.decide(accept, plan("答复"), false).step(),
                "回信的暂存也要按原参数执行");
    }

    @Test
    void emptyStashRunsOneFallbackRoundWithCredit() {
        PlanConfirm.Outcome outcome = PlanConfirm.decide(null, plan("向赤岩王国（#2）宣战"), false);

        assertEquals(PlanConfirm.Step.ASK_MODEL, outcome.step(), "没暂存就让参谋带 confirmed 重走一遍");
        assertNull(outcome.action(), "这条路上没有可执行参数");
        assertTrue(outcome.label().contains("计划已确认"), outcome.label());
        String prompt = outcome.prompt();
        assertTrue(prompt.contains("已经确认"), "兜底那句必须说清玩家已确认：" + prompt);
        assertTrue(prompt.contains("直接执行"), "还得明说直接执行，不许再交计划：" + prompt);
        assertTrue(prompt.contains("confirmed=true"), "要教模型带上确认标记：" + prompt);
        assertTrue(prompt.contains("向赤岩王国（#2）宣战"), "计划摘要要带上，免得模型自己猜：" + prompt);

        long now = 1_000_000L;
        PlanConfirm.grantCredit(now);
        assertTrue(PlanConfirm.hasCredit(now), "开额度后应可用");
        assertTrue(PlanConfirm.consumeCredit(now), "第一次用掉应成功");
        assertFalse(PlanConfirm.consumeCredit(now), "同一个额度只能用一次，第二条宣战不能白蹭");
        assertFalse(PlanConfirm.hasCredit(now), "用掉之后就没额度了");

        PlanConfirm.grantCredit(now);
        assertFalse(PlanConfirm.hasCredit(now + PlanConfirm.CREDIT_WINDOW_MILLIS + 1), "过了窗口期的额度作废");
        assertFalse(PlanConfirm.consumeCredit(now + PlanConfirm.CREDIT_WINDOW_MILLIS + 1), "过期额度不能用");
    }

    @Test
    void busyAdvisorSaysNothingWasExecuted() {
        PlanConfirm.Outcome outcome = PlanConfirm.decide(null, plan("向赤岩王国（#2）宣战"), true);

        assertEquals(PlanConfirm.Step.NOTHING, outcome.step(), "参谋忙就别假装执行了");
        assertNull(outcome.action());
        assertEquals("", outcome.prompt(), "连兜底那一轮都发不出去");
        assertNotNull(outcome.label());
        assertTrue(outcome.label().contains("什么都没执行"), "必须明说没执行，否则玩家以为宣战了：" + outcome.label());
    }

    @Test
    void policyAndArmyStashesShowWhatWillHappen() {
        PlanConfirm.SetCityPolicy policy = new PlanConfirm.SetCityPolicy(
                List.of(2, 7), CityPolicy.MUSTER, 10, 0);
        assertEquals("把城 #2、#7 的城策改成征兵（第 10 天以后）", policy.label(),
                "改城策的预览要点清哪些城、改成什么、带什么条件");
        PlanConfirm.SetCityPolicy immediate = new PlanConfirm.SetCityPolicy(
                List.of(2), CityPolicy.EXPAND, 0, 0);
        assertEquals("把城 #2 的城策改成扩张", immediate.label(), "没条件就不带括号");

        PlanConfirm.OrderArmy march = new PlanConfirm.OrderArmy(8, 22, 0, 0);
        assertEquals("派军队 #8 攻打城 #22", march.label(), "调兵预览要点清哪支军队打哪座城");
        PlanConfirm.OrderArmy hold = new PlanConfirm.OrderArmy(8, 0, 0, 0);
        assertEquals("派军队 #8 原地驻守", hold.label(), "目标为 0 是驻守，别写成打某座城");
        PlanConfirm.OrderArmy conditional = new PlanConfirm.OrderArmy(8, 22, 5, 200);
        assertEquals("派军队 #8 攻打城 #22（第 5 天以后、兵至少 200）", conditional.label(),
                "带条件的调兵预览要把条件写全");

        for (PlanConfirm.Stashed stashed : new PlanConfirm.Stashed[] {policy, march, hold, conditional}) {
            assertEquals(PlanConfirm.Step.EXECUTE, PlanConfirm.decide(stashed, plan("x"), true).step(),
                    "这些大动作都该走执行暂存，跟宣战一致");
        }
    }

    @Test
    void batchedOrdersStashAndReplayInOrder() {
        PlanConfirm.Orders orders = new PlanConfirm.Orders(List.of(
                new PlanConfirm.Orders.Spec("set_city_policy", List.of("muster", "2")),
                new PlanConfirm.Orders.Spec("order_army", List.of("8", "22", "when:0:200"))), "征兵后打东城");
        assertEquals("征兵后打东城", orders.label(), "批令的预览用编排层给的一句话");
        assertEquals(PlanConfirm.Step.EXECUTE, PlanConfirm.decide(orders, plan("x"), false).step(),
                "批令也要走执行暂存");

        // 暂存槽位：存进去、取出来，取完清空
        PlanConfirm.stash(orders);
        assertSame(orders, PlanConfirm.takeStash(), "存进去的批令该原样取出来");
        assertNull(PlanConfirm.takeStash(), "取走之后槽位该清空，别重复执行");
    }

    private static ApiPlan plan(String summary) {
        ApiPlan plan = new ApiPlan();
        plan.summary = summary;
        plan.steps = java.util.List.of(
                new ApiPlan.Step("记下目标", "赤岩王国 #2"),
                new ApiPlan.Step("递战书", "发一封宣战信"),
                new ApiPlan.Step("等备战", "备战期过后自动开打"));
        plan.risk = "声望掉一些，对方可能拉盟友";
        return plan;
    }
}