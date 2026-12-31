package com.yumo233.worldbox.advisor;

import com.yumo233.worldbox.sim.WoodlandSite;
import java.util.List;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class AdvisorTurnTest {
    private final PlanBinding.Scope scope = new PlanBinding.Scope(1, new Object(), 3, 1);
    private final PlanConfirm.Orders settle = new PlanConfirm.Orders(List.of(
            new PlanConfirm.Orders.Spec(AiActionService.KIND_SETTLE, List.of("164", "128"))), "开拓");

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
