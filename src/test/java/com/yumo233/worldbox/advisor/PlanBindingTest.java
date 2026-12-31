package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.junit.jupiter.api.Test;

import com.yumo233.yumoai.api.ApiPlan;
import com.yumo233.yumoai.core.YumoAiTools;

class PlanBindingTest {
    private final PlanBinding plans = new PlanBinding();
    private final Object connection = new Object();
    private final PlanBinding.Scope scope = new PlanBinding.Scope(1L, connection, 7, 1);
    private final PlanConfirm.OrderArmy order = new PlanConfirm.OrderArmy(8, 22, 5, 200);

    @Test
    void oldOrIdenticalCardsCannotConsumeTheReplacement() {
        ApiPlan cancelled = new ApiPlan();
        ApiPlan replacement = new ApiPlan();
        plans.beginTurn(scope, true);
        assertEquals(PlanBinding.Preparation.READY, plans.prepare(scope, order));
        plans.notePrepared(scope);
        plans.bindDraft(cancelled, scope, () -> true);

        var retreat = new PlanConfirm.OrderArmy(8, 0, 0, 0);
        plans.beginTurn(scope, true);
        plans.prepare(scope, retreat);
        plans.notePrepared(scope);
        plans.bindDraft(replacement, scope, () -> true);

        assertNull(plans.take(cancelled, scope));
        assertNull(plans.take(new ApiPlan(), scope));
        assertSame(retreat, plans.take(replacement, scope));
        assertNull(plans.take(replacement, scope));
    }

    @Test
    void aNewTurnCannotAttachAnUnsubmittedDraft() {
        plans.beginTurn(scope, true);
        plans.prepare(scope, order);
        plans.beginTurn(scope, true);

        ApiPlan advisory = new ApiPlan();
        assertEquals(PlanBinding.Preparation.UNAVAILABLE, plans.bindDraft(advisory, scope, () -> true).state());
        assertTrue(advisory.confirmationProblem().contains("没有准备可提交的动作"));
        assertNull(plans.take(advisory, scope));
    }

    @Test
    void multipleDraftsAndOverlappingTurnsProduceNoExecutableCard() {
        plans.beginTurn(scope, true);
        plans.prepare(scope, order);
        assertEquals(PlanBinding.Preparation.AMBIGUOUS, plans.prepare(scope,
                new PlanConfirm.SendMail(9, AdvisorMailKind.DECLARE_WAR, "")));
        ApiPlan ambiguous = new ApiPlan();
        assertEquals(PlanBinding.Preparation.AMBIGUOUS, plans.bindDraft(ambiguous, scope, () -> true).state());
        assertTrue(ambiguous.confirmationProblem().contains("多条动作"));
        assertNull(plans.take(ambiguous, scope));

        plans.beginTurn(scope, false);
        assertEquals(PlanBinding.Preparation.UNAVAILABLE, plans.prepare(scope, order));
        ApiPlan overlapping = new ApiPlan();
        plans.bindDraft(overlapping, scope, () -> true);
        assertNull(plans.take(overlapping, scope));
    }

    @Test
    void boundCardIsInvalidAcrossChatSessionWorldOrPolity() {
        for (PlanBinding.Scope changed : List.of(new PlanBinding.Scope(2L, connection, 7, 1),
                new PlanBinding.Scope(1L, new Object(), 7, 1), new PlanBinding.Scope(1L, connection, 9, 1),
                new PlanBinding.Scope(1L, connection, 7, 2))) {
            ApiPlan card = new ApiPlan();
            plans.beginTurn(scope, true);
            plans.prepare(scope, order);
            plans.notePrepared(scope);
            plans.bindDraft(card, scope, () -> true);
            assertNull(plans.take(card, changed));
            assertNull(plans.take(card, scope));
        }
    }

    @Test
    void anActionWithoutASuccessfulToolResultCannotBeBound() {
        ApiPlan card = new ApiPlan();
        plans.beginTurn(scope, true);
        plans.prepare(scope, order);
        assertEquals(PlanBinding.Preparation.UNAVAILABLE, plans.bindDraft(card, scope, () -> true).state());
        assertNull(plans.take(card, scope));
    }

    @Test
    void anUnrecordedTurnCannotBeConfirmedByALaterTurn() {
        ApiPlan card = new ApiPlan();
        var recorded = new AtomicBoolean();
        plans.beginTurn(scope, true);
        plans.prepare(scope, order);
        plans.notePrepared(scope);
        plans.bindDraft(card, scope, recorded::get);

        plans.beginTurn(scope, true);
        recorded.set(true);
        assertNull(plans.take(card, scope));
    }

    @Test
    void aPlayerWithoutAPolityCannotBindEvenAnExplicitBatch() {
        var spectator = new PlanBinding.Scope(1L, connection, 0, 1);
        ApiPlan card = new ApiPlan();
        plans.beginTurn(spectator, true);
        assertEquals(PlanBinding.Preparation.UNAVAILABLE, plans.prepare(spectator, order));
        assertFalse(plans.bind(card, spectator, order));
        assertNull(plans.take(card, spectator));
    }

    @Test
    void explicitlyBoundBatchSurvivesOnlyItsOwnCardConfirmation() {
        var batch = new PlanConfirm.Orders(List.of(new PlanConfirm.Orders.Spec("order_army",
                List.of("8", "22", "when:5:200"))), "等兵够了再打");
        ApiPlan card = new ApiPlan();
        plans.bind(card, scope, batch);
        assertSame(batch, plans.take(card, scope));
        assertNull(plans.take(card, scope));
    }

    @Test
    void submitPlanAloneCannotSendCommandsButAPreparedCardCanSendOnce() {
        var visiblePlan = new AtomicReference<ApiPlan>();
        var planText = new ApiPlan();
        planText.summary = "派兵出征";
        planText.steps.add(new ApiPlan.Step("派兵", "向目标城进发"));
        List<PlanConfirm.Command> sent = new ArrayList<>();
        YumoAiTools.setPlanListener(plan -> plans.bindDraft(plan, scope, () -> true));
        YumoAiTools.setPlanCardListener(visiblePlan::set);
        YumoAiTools.setPlanConfirmHandler(plan -> sent.addAll(plans.confirm(plan, scope, action -> null)));
        try {
            plans.beginTurn(scope, true);
            assertTrue(YumoAiTools.submitPlan(planText.toJson()).ok);
            ApiPlan advisory = visiblePlan.get();
            assertFalse(advisory.confirmationProblem().isEmpty());
            assertFalse(YumoAiTools.confirmPlan(advisory));
            assertTrue(sent.isEmpty());

            plans.beginTurn(scope, true);
            assertEquals(PlanBinding.Preparation.READY, plans.prepare(scope, order));
            plans.notePrepared(scope);
            assertTrue(YumoAiTools.submitPlan(planText.toJson()).ok);
            ApiPlan executable = visiblePlan.get();
            assertEquals("", executable.confirmationProblem());
            assertTrue(sent.isEmpty());

            assertTrue(YumoAiTools.confirmPlan(executable));
            assertEquals(PlanConfirm.commands(order), sent);
            assertFalse(YumoAiTools.confirmPlan(executable));
            assertEquals(1, sent.size());
        } finally {
            YumoAiTools.setPlanListener(null);
            YumoAiTools.setPlanCardListener(null);
            YumoAiTools.setPlanConfirmHandler(null);
        }
    }

    @Test
    void worldRevalidationRefusesTheBoundActionAndReturnsTheReason() {
        ApiPlan card = new ApiPlan();
        assertTrue(plans.bind(card, scope, order));
        String reason = "未下令，原防务情报已失效。";
        YumoAiTools.setPlanConfirmHandler(plan -> assertTrue(plans.confirm(plan, scope, action -> reason).isEmpty()));
        try {
            assertFalse(YumoAiTools.confirmPlan(card));
            assertEquals(reason, card.confirmationProblem());
            assertNull(plans.take(card, scope));
        } finally {
            YumoAiTools.setPlanConfirmHandler(null);
        }
    }
}
