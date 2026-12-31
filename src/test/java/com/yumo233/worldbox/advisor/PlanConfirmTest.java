package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.order.ArmyOrderMode;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.Stance;

class PlanConfirmTest {
    private static SimSnapshot battlefield(int armyX, int oldTarget, int newTargetOwner, List<StanceInfo> stances) {
        var kingdoms = List.of(new PolityInfo(1, "大梁", 0, 2, 1, 100),
                new PolityInfo(3, "北国", 0, 10, 1, 100), new PolityInfo(4, "邻国", 0, 22, 1, 100));
        var cities = List.of(new CityInfo(2, 1, "母城", 0, 0, 100, 50, 20, 70, 5, 1, 1, 30),
                new CityInfo(10, 3, "北城", 50, 0, 100, 50, 20, 70, 5, 1, 1, 30),
                new CityInfo(22, newTargetOwner, "东城", 80, 0, 100, 50, 20, 70, 5, 1, 1, 30));
        return new SimSnapshot(10L, 2, 1024, 1234L, SimSnapshot.SELECT_ARMY, 8,
                true, true, true, false, true, true, true, true, 4, kingdoms, cities,
                List.of(new ArmyInfo(8, 1, 2, armyX, 0, 100, oldTarget, true)), List.of(),
                SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }

    @Test
    void confirmationStillAllowsMovementButRejectsOverwritingAManualRedirect() {
        var original = battlefield(20, 10, 4, List.of());
        var order = PlanConfirm.OrderArmy.prepare(original, 1, 8, 0, 0, 0, ArmyOrderMode.RETURN_HOME, 0);
        assertNull(PlanConfirm.confirmationProblem(order, battlefield(25, 10, 4, List.of()), 1));
        assertTrue(PlanConfirm.confirmationProblem(order, battlefield(25, 22, 4, List.of()), 1).contains("行军命令"));
    }

    @Test
    void batchPreflightCatchesChangedTargetBeforeConfirmingMusterAndAttack() {
        var original = battlefield(20, 10, 4, List.of());
        var order = PlanConfirm.OrderArmy.prepare(original, 1, 8, 22, 20, 100, ArmyOrderMode.ATTACK, 0);
        var muster = new PlanConfirm.Orders.Spec("set_city_policy", List.of("muster", "2"));
        var attack = new PlanConfirm.Orders.Spec("order_army", order.command().args());
        var batch = PlanConfirm.Orders.atSnapshot(List.of(muster, attack), "征兵后打东城", original);
        assertNull(PlanConfirm.confirmationProblem(batch, original, 1));
        assertTrue(PlanConfirm.confirmationProblem(batch, battlefield(25, 10, 3, List.of()), 1).contains("易主"));
        var truce = List.of(new StanceInfo(1, 4, Stance.TRUCE.ordinal(), 5));
        assertTrue(PlanConfirm.confirmationProblem(batch, battlefield(25, 10, 4, truce), 1).contains("停战"));
    }

    @Test
    void warAndReplyKeepTheirOriginalWireArguments() {
        var war = new PlanConfirm.SendMail(2, AdvisorMailKind.DECLARE_WAR, "别逼我动手");
        var send = PlanConfirm.commands(war).getFirst();
        assertEquals(AiActionService.KIND_SEND_MAIL, send.kind());
        assertEquals(List.of("2", "declare_war", "别逼我动手", AiActionService.CONFIRMED), send.args());

        var reply = new PlanConfirm.ReplyMail(7L, "counter", AdvisorMailKind.THREAT, "再逼我就打");
        var respond = PlanConfirm.commands(reply).getFirst();
        assertEquals(AiActionService.KIND_RESPOND_MAIL, respond.kind());
        assertEquals(List.of("7", "counter", "threat", "再逼我就打", AiActionService.CONFIRMED), respond.args());
        assertTrue(respond.label().contains("威胁"));
    }

    @Test
    void confirmsOriginalHomeOrTargetOwnerWithTheSameWireKind() {
        var recall = new PlanConfirm.OrderArmy(8, 2, 5, 200, ArmyOrderMode.RETURN_HOME, 0);
        var redirect = new PlanConfirm.OrderArmy(8, 22, 0, 0, ArmyOrderMode.ATTACK, 4);
        var recallCommand = PlanConfirm.commands(recall).getFirst();
        var redirectCommand = PlanConfirm.commands(redirect).getFirst();
        assertEquals(AiActionService.KIND_ORDER_ARMY, recallCommand.kind());
        assertEquals(AiActionService.KIND_ORDER_ARMY, redirectCommand.kind());
        assertEquals(List.of("8", "2", "return_home", "when:5:200", AiActionService.CONFIRMED), recallCommand.args());
        assertEquals(List.of("8", "22", "attack:4", AiActionService.CONFIRMED), redirectCommand.args());
        assertTrue(recallCommand.label().contains("撤回母城 #2"));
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
