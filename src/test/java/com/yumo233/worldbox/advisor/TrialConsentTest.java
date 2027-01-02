package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.ArrayList;
import java.util.List;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Identity;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Turn;
import com.yumo233.worldbox.advisor.PlanConfirm.*;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.yumoai.PhotoAttachment;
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

    @Test void armyOrdersKeepTheFullPhraseRequirement() {
        var batch = new Orders(List.of(new Orders.Spec(AiActionService.KIND_SET_CITY_POLICY, List.of("defend", "1")),
                new Orders.Spec(AiActionService.KIND_POLITY_ATTACK, List.of("2", "4"))), "援军");
        for (Stashed order : List.<Stashed>of(new OrderArmy(1, 9, 0, 0), batch,
                new Orders(List.of(new Orders.Spec(AiActionService.KIND_ORDER_ARMY,
                        List.of("3", "9"))), "调兵"))) {
            assertTrue(TrialConsent.permits(order, "确认执行。", false));
            for (String text : List.of("好", "同意", "确认执行？", "确认", "执行计划", "按你说的办", "就这么办"))
                assertFalse(TrialConsent.permits(order, text, true), text);
        }
    }

    @Test void warAndHostileCountersRequireAButtonEvenInsideAnOrderList() {
        for (Stashed action : List.<Stashed>of(
                new SendMail(2, AdvisorMailKind.DECLARE_WAR, ""),
                new SendMail(2, AdvisorMailKind.BETRAY, ""),
                new ReplyMail(3, "counter", AdvisorMailKind.DECLARE_WAR, ""),
                new ReplyMail(3, "counter", AdvisorMailKind.BETRAY, ""),
                plan("宣战", AiActionService.KIND_SEND_MAIL, "2", "declare_war", ""),
                plan("反提宣战", AiActionService.KIND_RESPOND_MAIL, "3", "counter", "declare_war", ""))) {
            assertTrue(TrialConsent.needsWarButton(action), action.label());
            assertFalse(TrialConsent.permits(action, "确认执行。", false), action.label());
        }
        var peacefulCounter = new ReplyMail(3, "counter", AdvisorMailKind.PEACE, "");
        assertFalse(TrialConsent.needsWarButton(peacefulCounter));
        assertTrue(TrialConsent.permits(peacefulCounter, "确认执行。", false));
    }

    @Test void allOtherPlansKeepTheirExplicitConfirmation() {
        for (Stashed action : List.<Stashed>of(new SetCityPolicy(List.of(11, 12), CityPolicy.EXPAND, 0, 0),
                new SetCityPolicy(List.of(11), CityPolicy.EXPAND, 8, 0), new SetCityPolicy(List.of(11), CityPolicy.EXPAND, 0, 20),
                new OrderArmy(3, 0, 0, 0), new Orders(List.of(new Orders.Spec(AiActionService.KIND_SETTLE, List.of())), "建城"))) {
            assertFalse(TrialConsent.permits(action, "行", true));
            assertTrue(TrialConsent.permits(action, "同意", false));
        }
    }

    @Test void explicitOnlyCardsCannotBorrowOrArmAShortAnswer() {
        var civilWorks = List.of(
                plan("自动建城", AiActionService.KIND_SETTLE, "15", "20", "", "11", "15,20\n已经勘察"),
                plan("建矿场", AiActionService.KIND_BUILD_MINE, "5", "1", "11", "15", "20", "build_mine", "矿脉"),
                plan("开田", AiActionService.KIND_OPEN_FIELD, "5", "1", "11", "-1", "-1", "expand_field"),
                plan("优先科研", AiActionService.KIND_DEVELOP_REALM, "5", "1", "RESEARCH", "11"));
        civilWorks.forEach(action -> assertFalse(TrialConsent.dangerous(action), action.label()));
        var actions = new ArrayList<Stashed>(civilWorks);
        actions.addAll(List.of(
                plan("调兵", AiActionService.KIND_ORDER_ARMY, "3", "11", "reinforce"),
                plan("宣战", AiActionService.KIND_SEND_MAIL, "2", AdvisorMailKind.DECLARE_WAR.kind(), ""),
                plan("批量改城策", AiActionService.KIND_SET_CITY_POLICY, "defend", "11"),
                new SetCityPolicy(List.of(11), CityPolicy.DEFEND, 8, 0),
                new SetCityPolicy(List.of(11), CityPolicy.DEFEND, 0, 20),
                new SetCityPolicy(List.of(11, 12), CityPolicy.DEFEND, 0, 0)));
        for (var action : actions) {
            for (String words : List.of("好。", "可以", "行！")) {
                var reply = turn(words);
                var question = ask(turn("北关改成守城"), defend);
                var history = List.of(question, new Entry(true, words));
                assertFalse(TrialConsent.permits(action, words, true), action.toString());
                assertFalse(consent.take(reply, card, action, history), action.toString());
                assertFalse(consent.take(reply, card, defend, history), action.toString());

                var realQuestion = ask(turn("北关改成守城"), defend);
                consent.asked(turn("确认另一条安排"), card, action, realQuestion);
                var replacedHistory = List.of(realQuestion, new Entry(true, words));
                assertFalse(consent.take(reply, card, defend, replacedHistory), action.toString());
            }
            assertEquals(!TrialConsent.needsWarButton(action),
                    TrialConsent.permits(action, "确认执行", false), action.toString());
        }
    }

    private static Orders plan(String title, String kind, String... args) {
        return new Orders(List.of(new Orders.Spec(kind, List.of(args))), title);
    }

    @Test void invalidCityPoliciesAreNeverImmediate() {
        assertFalse(TrialConsent.immediate(new SetCityPolicy(List.of(11), null, 0, 0)));
        assertFalse(TrialConsent.immediate(new SetCityPolicy(List.of(0), CityPolicy.DEFEND, 0, 0)));
    }

    @Test void photosAndExplicitClearInvalidateAnOtherwiseAdjacentReply() {
        var photo = new PhotoAttachment(new byte[0], "photo.png", null);
        var request = turn("北关改成守城");
        var reply = turn("好");
        var yes = new Entry(true, reply.words());
        var question = ask(request, defend);
        assertFalse(consent.take(withPhoto(reply, photo), card, defend, List.of(question, yes)));
        assertFalse(consent.take(reply, card, defend, List.of(question, yes)));

        question = ask(withPhoto(request, photo), defend);
        assertFalse(consent.take(reply, card, defend, List.of(question, yes)));

        question = ask(request, defend);
        consent.clear();
        assertFalse(consent.take(reply, card, defend, List.of(question, yes)));
    }

    private static Turn withPhoto(Turn turn, PhotoAttachment photo) {
        return new Turn(turn.identity(), turn.snapshot(), turn.selectedKind(), turn.selectedId(), turn.markedSite(),
                turn.area(), turn.targetProblem(), turn.words(), List.of(photo), turn.binding());
    }
}
