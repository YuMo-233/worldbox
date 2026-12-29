package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;

import org.junit.jupiter.api.Test;

import com.yumo233.yumoai.api.ApiPlan;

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
}
