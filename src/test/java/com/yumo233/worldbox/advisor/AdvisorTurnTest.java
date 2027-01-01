package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.sim.WoodlandSite;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdvisorTurnTest {
    private final PlanBinding.Scope scope = new PlanBinding.Scope(1, new Object(), 3, 1);
    private final PlanConfirm.Orders settle = new PlanConfirm.Orders(List.of(
            new PlanConfirm.Orders.Spec(AiActionService.KIND_SETTLE, List.of("164", "128"))), "开拓");

    @Test void timingCannotBeInventedOrDropped() {
        var policy = com.yumo233.worldbox.sim.CityPolicy.fromIdOrDefault("expand");
        var now = new PlanConfirm.SetCityPolicy(List.of(1), policy, 0, 0);
        var later = new PlanConfirm.SetCityPolicy(List.of(1), policy, 25, 0);
        assertNotNull(AdvisorTurn.timingProblem("马上改成扩张", later));
        assertNotNull(AdvisorTurn.timingProblem("再过五天改成扩张", now));
        assertNull(AdvisorTurn.timingProblem("再过五天改成扩张", later));
        assertNotNull(AdvisorTurn.timingProblem("第27天改成扩张", later));
        assertNotNull(AdvisorTurn.timingProblem("第25天兵够12人再改成扩张", later));
        assertNull(AdvisorTurn.timingProblem("现在改成扩张", now));
    }

    @Test void enforceUpperBoundOnlyForExplicitScenarios() {
        String question = "假设11名守军，开拓队出发后还剩多少？";
        String range = "最多剩约6-7名守军";
        assertTrue(TurnBrief.verifyReply(question, range).contains("最多剩 6 名守军"));
        assertEquals(range, TurnBrief.verifyReply("当前城防？", range));
        assertEquals("最多剩6名守军", TurnBrief.verifyReply(question, "最多剩6名守军"));
    }

    @Test void reportingTheReceiptDoesNotTurnAnOrderIntoAdvice() {
        assertEquals(AdvisorTurn.Mode.ACT, AdvisorTurn.mode("把我首都Dev城现在的城策改成守城，立刻办，按实际回执告诉我。"));
        assertEquals(AdvisorTurn.Mode.ASK, AdvisorTurn.mode("只查城策，按实际回执告诉我。"));
        assertEquals(AdvisorTurn.Mode.ASK, AdvisorTurn.mode("告诉我该不该改成扩张？"));
        assertTrue(AdvisorTurn.verifyUnconfirmed("已下达命令：改为扩张").contains("不能确认"));
        assertEquals("建议改为扩张", AdvisorTurn.verifyUnconfirmed("建议改为扩张"));
        assertTrue(TurnBrief.escortBrief(8).contains("最多剩 3 名守军"));
        assertTrue(TurnBrief.escortBrief(8).contains("总人口门槛 50 人，驻军门槛至少 8 名"));
        assertTrue(TurnBrief.escortBrief(2).contains("护卫不足"));
        assertTrue(TurnBrief.escortBrief(6).contains("还差 2 人，禁止派队"));
        assertTrue(TurnBrief.scenario("假设有8名守军，能派开拓队吗？").contains("最多剩 3"));
        assertTrue(TurnBrief.scenario("假设驻军11人，分城后呢？").contains("最多剩 6"));
        assertTrue(TurnBrief.scenario("现在有几名守军，能派开拓队吗？").isEmpty());
    }

    @Test void forestRequestIsAnOrderNotASequence() {
        String request = "帮我扩张找最近的森林建一个城市然后方便砍树";
        var turn = new AdvisorTurn(scope, request);
        assertTrue(RealmDirective.woodlandOrder(request));
        assertTrue(turn.direct(settle));
        assertTrue(turn.claim(scope));
        assertFalse(turn.claim(scope));
        assertFalse(turn.direct(new PlanConfirm.OrderArmy(8, 22, 0, 0)));
    }

    @Test void planOrAdviceNeverAutoExecutes() {
        for (String text : List.of("/plan 在这里建城", "先做计划，在最近森林建城",
                "不要在森林建城", "这里适合建城吗？", "只查森林")) {
            assertFalse(new AdvisorTurn(scope, text).direct(settle), text);
        }
    }

    @Test void followUpConsumesSurveyOnceAndOnlyInThisSession() {
        for (String reply : List.of("确定", "确认", "开干", "就这么干！")) assertTrue(AdvisorTurn.accept(reply));
        assertFalse(AdvisorTurn.accept("不确定"));
        assertFalse(AdvisorTurn.accept("确认吗？"));
        var turn = new AdvisorTurn(scope, "查查附近森林");
        assertFalse(turn.claimSurvey(scope));
        turn.remember(new WoodlandSite(164, 128, 55, 100), true);
        assertFalse(turn.claimSurvey(scope));
        turn.remember(new WoodlandSite(164, 128, 55, 100), false);
        assertFalse(turn.claimSurvey(new PlanBinding.Scope(1, scope.connection(), 3, 2)));
        assertTrue(turn.claimSurvey(scope));
        assertFalse(turn.claimSurvey(scope));
    }
}
