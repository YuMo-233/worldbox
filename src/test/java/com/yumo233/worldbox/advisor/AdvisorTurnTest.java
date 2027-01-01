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
        var enough = new PlanConfirm.SetCityPolicy(List.of(1), policy, 0, 12);
        var both = new PlanConfirm.SetCityPolicy(List.of(1), policy, 25, 12);
        assertNull(AdvisorTurn.timingProblem("现在改成扩张", now, 20));
        assertNotNull(AdvisorTurn.timingProblem("马上改成扩张", later, 20));
        assertNotNull(AdvisorTurn.timingProblem("马上改成扩张", enough, 20));
        assertNull(AdvisorTurn.timingProblem("第二十五日改成扩张", later, 20));
        assertNotNull(AdvisorTurn.timingProblem("第27天改成扩张", later, 20));
        assertNotNull(AdvisorTurn.timingProblem("第２５天改成扩张", both, 20));
        assertNull(AdvisorTurn.timingProblem("等兵够十二名士兵再改成扩张", enough, 20));
        assertNotNull(AdvisorTurn.timingProblem("等驻军至少有十三人再改成扩张", enough, 20));
        assertNotNull(AdvisorTurn.timingProblem("等兵够12人再改成扩张", both, 20));
        assertNotNull(AdvisorTurn.timingProblem("第25天兵够12人再改成扩张", later, 20));
        assertNotNull(AdvisorTurn.timingProblem("第25天兵够12人再改成扩张", enough, 20));
        assertNull(AdvisorTurn.timingProblem("等到第二十五天且城里兵力达到十二人再改成扩张", both, 20));
        assertNull(AdvisorTurn.timingProblem("第25天且守军超过十一名时改成扩张", both, 20));
        var larger = new PlanConfirm.SetCityPolicy(List.of(1), policy, 126, 120);
        assertNull(AdvisorTurn.timingProblem("第一百二十五日之后且兵够一百二再改成扩张", larger, 20));
        assertNotNull(AdvisorTurn.timingProblem("第 2147483648 天改成扩张", later, 20));
        assertNotNull(AdvisorTurn.timingProblem("第25天且兵够零人再改成扩张", later, 20));
    }

    @Test void relativeDatesUseTheDayThePlayerSpoke() {
        var order = new PlanConfirm.OrderArmy(8, 22, 25, 0);
        for (String words : List.of("再过五天让第8军进攻 #22", "五天后让第8军进攻 #22",
                "过 ０５ 日再让第8军进攻 #22", "等五天才让第8军进攻 #22", "五天再让第8军进攻 #22")) {
            assertNull(AdvisorTurn.timingProblem(words, order, 20), words);
            assertNotNull(AdvisorTurn.timingProblem(words, order, 19), words);
            assertNotNull(AdvisorTurn.timingProblem(words, order, -1), words);
            assertNotNull(AdvisorTurn.timingProblem(words, new PlanConfirm.OrderArmy(8, 22, 0, 0), 20), words);
        }
        assertNull(AdvisorTurn.timingProblem("明天让第8军进攻 #22", order, 24));
        assertNull(AdvisorTurn.timingProblem("后天让第8军进攻 #22", order, 23));
        assertNull(AdvisorTurn.timingProblem("大后天让第8军进攻 #22", order, 22));
        assertNotNull(AdvisorTurn.timingProblem("明天让第8军进攻 #22", order, Integer.MAX_VALUE));
        assertEquals("让第8军进攻 #22", AdvisorTurn.withoutTiming("等到第二十五天且驻军达到十二人，再让第8军进攻 #22", 20));
        assertEquals("第8军进攻 #22", AdvisorTurn.withoutTiming("第8军明天再进攻 #22", 24));
    }

    @Test void ambiguousTimingIsRejectedEvenWithAnOtherwiseMatchingField() {
        var both = new PlanConfirm.OrderArmy(8, 22, 25, 12);
        for (String words : List.of("第25天或兵够12人就进攻", "第25天或第26天进攻", "第25天之前进攻",
                "第25天先征兵，再进攻", "第25天兵够了再进攻", "第25天兵够12到15人再进攻",
                "第25天兵力达到12，等援军来了再进攻", "第25天兵够12人且驻军达到13人再进攻",
                "最晚第25天且驻军达到12人再进攻", "第25天派至少12名士兵")) {
            assertNotNull(AdvisorTurn.timingProblem(words, both, 20), words);
        }
        assertNotNull(AdvisorTurn.timingProblem("这城城策改成守城", new PlanConfirm.OrderArmy(8, 22, -1, 0), 20));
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
