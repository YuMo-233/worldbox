package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Identity;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Turn;
import com.yumo233.worldbox.advisor.PlanConfirm.*;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiHistory.Entry;

class TrialConsentTest {
    private final TrialConsent consent = new TrialConsent();
    private final Identity owner = new Identity(new PlanBinding.Scope(1, new Object(), 1, 5), new Object(), 7, 4);
    private final ApiPlan card = new ApiPlan();
    private final SetCityPolicy defend = order(CityPolicy.DEFEND);
    private static SetCityPolicy order(CityPolicy policy) {
        return new SetCityPolicy(List.of(11), policy, 0, 0);
    }

    private Turn turn(String text, CityPolicy old, int selected, Identity identity) {
        var city = new SimSnapshot.CityInfo(11, 1, "北关", 10, 20, 80, 200, 8, 70, 1, 1, 0, 5, old.id());
        var board = new SimSnapshot(4, 1, 128, 0, SimSnapshot.SELECT_CITY, selected, true, true, true, true,
                List.of(), List.of(city), List.of());
        return new Turn(identity, board, SimSnapshot.SELECT_CITY, selected, null, null, "", text, List.of(), null);
    }

    private Turn turn(String text) { return turn(text, CityPolicy.EXPAND, 11, owner); }

    private Entry ask(Turn turn, SetCityPolicy action) {
        var question = new Entry(false, PolicyAdvice.question(turn.snapshot().city(11), action.policy()));
        assertTrue(question.text.startsWith("北关"));
        assertTrue(question.text.endsWith("要现在改吗？"));
        consent.asked(turn, card, action, question);
        return question;
    }

    @Test void onlyTheNextReplyToEachSingleCityQuestionCanApproveOnce() {
        for (var policy : CityPolicy.values()) {
            var action = order(policy);
            var old = policy == CityPolicy.EXPAND ? CityPolicy.DEFEND : CityPolicy.EXPAND;
            for (String text : List.of(" 好。 ", "可以", "行！")) {
                var reply = turn(text, old, 11, owner);
                var question = ask(turn("换个安排", old, 11, owner), action);
                var history = List.of(question, new Entry(true, text));
                assertTrue(TrialConsent.permits(action, text, consent.take(reply, card, action, history)));
                assertFalse(consent.take(reply, card, action, history));
            }
        }
    }

    @Test void noAuthorityFromAnEchoAnInterruptionOrAQuestionOutsideTheCard() {
        var turn = turn("好");
        var yes = new Entry(true, "好");
        var other = new Entry(false, "要现在改吗？");
        consent.asked(turn, card, defend, other);
        assertFalse(consent.take(turn, card, defend, List.of(other, yes)));
        var question = ask(turn, defend);
        assertFalse(consent.take(turn, card, defend, List.of(question, new Entry(true, "几点了"), other, yes)));
        assertFalse(consent.take(turn, card, defend, List.of(new Entry(false, ask(turn, defend).text), yes)));
        assertFalse(consent.take(turn, new ApiPlan(), defend, List.of(ask(turn, defend), yes)));
        assertFalse(consent.take(turn, card, order(CityPolicy.DEFEND), List.of(ask(turn, defend), yes)));
        assertFalse(consent.take(turn, card, null, List.of(ask(turn, defend), yes)));
        for (String words : List.of("好？", "行吗", "可以，不过先等等", "好，但别动", "不好", "明天可以", "好吧")) {
            assertFalse(TrialConsent.permits(defend, words, true), words);
            assertFalse(consent.take(turn(words), card, defend, List.of(ask(turn, defend), new Entry(true, words))));
        }
    }

    @Test void aDifferentSelectionPolicyBoardOrEarlierDayInvalidatesEvenAnIdenticalQuestion() {
        var board = turn("好");
        for (Turn changed : List.of(turn("好", CityPolicy.MUSTER, 11, owner), turn("好", CityPolicy.EXPAND, 12, owner),
                turn("好", CityPolicy.EXPAND, 11, new Identity(owner.scope(), owner.level(), 8, 4)),
                turn("好", CityPolicy.EXPAND, 11, new Identity(owner.scope(), owner.level(), 7, 3)))) {
            var question = ask(board, defend);
            consent.check(changed.identity(), changed.snapshot(), changed.selectedKind(), changed.selectedId(), null);
            assertFalse(consent.take(board, card, defend, List.of(question, new Entry(true, "好"))));
        }
    }

    @Test void attacksWarAndBetrayalRequireTheFullPhraseEvenInsideAnOrderList() {
        var batch = new Orders(List.of(new Orders.Spec(AiActionService.KIND_SET_CITY_POLICY, List.of("defend", "1")),
                new Orders.Spec(AiActionService.KIND_POLITY_ATTACK, List.of("2", "4"))), "援军");
        for (Stashed order : List.<Stashed>of(new SendMail(2, AdvisorMailKind.DECLARE_WAR, ""),
                new SendMail(2, AdvisorMailKind.BETRAY, ""), new ReplyMail(3, "counter", AdvisorMailKind.BETRAY, ""),
                new OrderArmy(1, 9, 0, 0), batch, new Orders(List.of(new Orders.Spec(AiActionService.KIND_ORDER_ARMY,
                        List.of("3", "9"))), "调兵"))) {
            assertTrue(TrialConsent.permits(order, "确认执行。", false));
            for (String text : List.of("好", "同意", "确认执行？", "确认", "执行计划", "按你说的办", "就这么办"))
                assertFalse(TrialConsent.permits(order, text, true), text);
        }
    }

    @Test void allOtherPlansKeepTheirExplicitConfirmation() {
        for (Stashed action : List.<Stashed>of(new SetCityPolicy(List.of(11, 12), CityPolicy.EXPAND, 0, 0),
                new SetCityPolicy(List.of(11), CityPolicy.EXPAND, 8, 0), new SetCityPolicy(List.of(11), CityPolicy.EXPAND, 0, 20),
                new OrderArmy(3, 0, 0, 0), new Orders(List.of(new Orders.Spec(AiActionService.KIND_SETTLE, List.of())), "建城"))) {
            assertFalse(TrialConsent.permits(action, "行", true));
            assertTrue(TrialConsent.permits(action, "同意", false));
        }
    }
}
