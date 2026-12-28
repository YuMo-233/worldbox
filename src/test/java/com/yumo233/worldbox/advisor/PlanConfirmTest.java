package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CityPolicy;

class PlanConfirmTest {
    @Test
    void warAndReplyKeepTheirOriginalWireArguments() {
        var war = new PlanConfirm.SendMail(2, AdvisorMailKind.DECLARE_WAR, "别逼我动手");
        var send = PlanConfirm.commands(war).getFirst();
        assertEquals(AiActionService.KIND_SEND_MAIL, send.kind());
        assertEquals(List.of("2", "declare_war", "别逼我动手", AiActionService.CONFIRMED), send.args());

        var reply = new PlanConfirm.ReplyMail(7L, "counter", AdvisorMailKind.THREAT, "再逼我就打");
        var respond = PlanConfirm.commands(reply).getFirst();
        assertEquals(AiActionService.KIND_RESPOND_MAIL, respond.kind());
        assertEquals(List.of("7", "counter", "threat"), respond.args());
        assertTrue(respond.label().contains("威胁"));
    }

    @Test
    void replayKeepsConditionsBeforeConfirmationAndPreservesBatchOrder() {
        var policy = new PlanConfirm.SetCityPolicy(List.of(2, 5), CityPolicy.MUSTER, 0, 200);
        var army = new PlanConfirm.OrderArmy(8, 22, 5, 200);
        var policyCommand = PlanConfirm.commands(policy).getFirst();
        var armyCommand = PlanConfirm.commands(army).getFirst();
        assertEquals(List.of("muster", "2", "5", "when:0:200", AiActionService.CONFIRMED), policyCommand.args());
        assertEquals(List.of("8", "22", "when:5:200", AiActionService.CONFIRMED), armyCommand.args());
        assertEquals("派军队 #8 攻打城 #22（第 5 天以后、兵至少 200）", army.label());
        assertEquals("派军队 #8 原地驻守", new PlanConfirm.OrderArmy(8, 0, 0, 0).label());

        var batch = new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec(policyCommand.kind(),
                List.of("muster", "2", "5")), new PlanConfirm.Orders.Spec(armyCommand.kind(),
                List.of("8", "22", "when:5:200"))), "征兵后打东城");
        assertEquals(List.of(policyCommand.kind(), armyCommand.kind()),
                PlanConfirm.commands(batch).stream().map(PlanConfirm.Command::kind).toList());
        assertEquals(armyCommand.args(), PlanConfirm.commands(batch).get(1).args());
    }
}
