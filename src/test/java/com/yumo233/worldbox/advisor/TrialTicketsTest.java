package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.yumoai.api.ApiPlan;

class TrialTicketsTest {
    private static final PlanConfirm.Command SETTLE = new PlanConfirm.Command(AiActionService.KIND_SETTLE,
            List.of("12", "35", AiActionService.CONFIRMED), "建立第二城");
    private static final PlanConfirm.Command POLICY = new PlanConfirm.Command(AiActionService.KIND_SET_CITY_POLICY,
            List.of("defend", "7", AiActionService.CONFIRMED), "调整城策");

    @Test void cancellationCompletesPreparationAndDiscardsBothKnownAndLateTickets() {
        var game = new Game();
        var card = new ApiPlan();
        var ready = new ArrayList<String>();
        game.tickets.prepare(card, game.scope, List.of(SETTLE, POLICY), null, ready::add);
        String known = game.reply();
        assertTrue(ready.isEmpty());

        game.tickets.cancel();
        assertEquals(1, ready.size());
        assertFalse(ready.getFirst().isBlank());
        assertFalse(game.tickets.holds(card));
        assertEquals(List.of(known), game.cancelled);

        String late = game.reply();
        assertEquals(1, ready.size());
        assertEquals(List.of(known, late), game.cancelled);
        assertFalse(game.confirm(known).ok());
        assertFalse(game.confirm(late).ok());
        assertTrue(game.executed.isEmpty());
    }

    @Test void supersededAndLateRepliesKeepTheReplacementCardAvailable() {
        var game = new Game();
        var old = new ApiPlan();
        var replacement = new ApiPlan();
        var previousStatus = new ArrayList<String>();
        var replacementStatus = new ArrayList<String>();
        game.tickets.prepare(old, game.scope, List.of(SETTLE), null, previousStatus::add);
        game.tickets.prepare(replacement, game.scope, List.of(POLICY), null, replacementStatus::add);
        assertEquals(1, previousStatus.size());
        assertFalse(previousStatus.getFirst().isBlank());

        String stale = game.reply();
        assertEquals(List.of(stale), game.cancelled);
        String ticket = game.reply();
        assertEquals(List.of(""), replacementStatus);
        assertTrue(game.tickets.consume(old, game.scope, List.of(SETTLE)).isEmpty());
        assertEquals(List.of(ticket), game.tickets.consume(replacement, game.scope, List.of(POLICY)).getFirst().args());
    }

    @Test void explicitConfirmationExecutesFrozenOrderExactlyOnce() {
        var game = new Game();
        var card = new ApiPlan();
        var ready = new ArrayList<String>();
        var report = new PlanConfirm.Command(AiActionService.KIND_FIELD_REPORT, List.of(), "查看军情");
        var commands = List.of(report, SETTLE);
        game.tickets.prepare(card, game.scope, commands, null, ready::add);
        String ticket = game.reply();
        assertEquals(List.of(""), ready);
        assertTrue(game.executed.isEmpty());

        var confirmed = game.tickets.consume(card, game.scope, commands);
        assertEquals(List.of(report, new PlanConfirm.Command(AiActionService.CONFIRM_ORDER, List.of(ticket), SETTLE.label())),
                confirmed);
        assertTrue(game.executed.isEmpty());
        assertTrue(game.exchange(game.scope, confirmed.getLast().kind(), confirmed.getLast().args()).join().ok());
        assertTrue(game.tickets.consume(card, game.scope, commands).isEmpty());
        assertTrue(game.confirm(ticket).ok());
        assertEquals(1, game.executed.size());
        assertEquals(SETTLE.kind(), game.executed.getFirst().kind());
        assertEquals(List.of("12", "35"), game.executed.getFirst().args());
    }

    @Test void mutatedArgumentsAndChangedScopeInvalidateTheTicket() {
        var game = new Game();
        var card = new ApiPlan();
        var args = new ArrayList<>(SETTLE.args());
        var commands = List.of(new PlanConfirm.Command(SETTLE.kind(), args, SETTLE.label()));
        game.tickets.prepare(card, game.scope, commands, null, ignored -> {});
        String first = game.reply();
        args.set(0, "99");
        assertTrue(game.tickets.consume(card, game.scope, commands).isEmpty());
        assertFalse(game.confirm(first).ok());

        game.tickets.prepare(card, game.scope, List.of(SETTLE), null, ignored -> {});
        String second = game.reply();
        var nextRound = new PlanBinding.Scope(1, game.scope.connection(), 2, 9);
        assertTrue(game.tickets.consume(card, nextRound, List.of(SETTLE)).isEmpty());
        assertFalse(game.confirm(second).ok());
    }

    @Test void malformedAndDuplicateTicketsCannotPrepareAConfirmablePlan() {
        var game = new Game();
        var card = new ApiPlan();
        var ready = new ArrayList<String>();
        game.tickets.prepare(card, game.scope, List.of(SETTLE), null, ready::add);
        game.replaceReply(" ");
        assertEquals(1, ready.size());
        assertFalse(ready.getFirst().isBlank());
        assertFalse(game.tickets.holds(card));

        ready.clear();
        game.tickets.prepare(card, game.scope, List.of(SETTLE, POLICY), null, ready::add);
        String first = game.reply();
        game.replaceReply(first);
        assertEquals(1, ready.size());
        assertFalse(ready.getFirst().isBlank());
        assertFalse(game.tickets.holds(card));
        assertEquals(List.of(first), game.cancelled);
        assertFalse(game.confirm(first).ok());
    }

    @Test void protocolCommandsAndRepeatedOrdersAreRejectedBeforeSending() {
        var game = new Game();
        var ready = new ArrayList<String>();
        var forged = new PlanConfirm.Command(AiActionService.CONFIRM_ORDER, List.of("old-ticket"), "确认");
        game.tickets.prepare(new ApiPlan(), game.scope, List.of(SETTLE, forged), null, ready::add);
        game.tickets.prepare(new ApiPlan(), game.scope, List.of(SETTLE, new PlanConfirm.Command(
                SETTLE.kind(), List.of("12", "35"), "用另一标题重复建城")), null, ready::add);
        assertEquals(2, ready.size());
        assertTrue(ready.stream().noneMatch(String::isBlank));
        assertTrue(game.preparing.isEmpty());
        assertTrue(game.executed.isEmpty());
    }

    @Test void switchingModelRetiresReadyCardAndDiscardsItsServerTicket() {
        var game = new Game();
        var card = new ApiPlan();
        var ready = new ArrayList<String>();
        Object source = new Model("同名模型");
        game.model = source;
        game.tickets.prepare(card, game.scope, List.of(SETTLE), source, ready::add);
        String token = game.reply();
        assertEquals(List.of(""), ready);
        assertSame(source, game.tickets.modelTicket(card));

        game.model = new Model("同名模型");
        var invalidated = game.tickets.invalidateObsolete(game.scope);
        assertSame(card, invalidated.card());
        assertEquals(TrialTickets.MODEL_CHANGED, invalidated.problem());
        assertTrue(game.tickets.consume(card, game.scope, List.of(SETTLE)).isEmpty());
        assertEquals(List.of(token), game.cancelled);
        assertFalse(game.confirm(token).ok());
    }

    @Test void modelSwitchDuringPreparationReturnsKnownAndLateServerTickets() {
        var game = new Game();
        var card = new ApiPlan();
        var ready = new ArrayList<String>();
        game.tickets.prepare(card, game.scope, List.of(SETTLE, POLICY), game.model, ready::add);
        String known = game.reply();
        game.model = null;
        String late = game.reply();
        assertEquals(List.of(TrialTickets.MODEL_CHANGED), ready);
        assertFalse(game.tickets.holds(card));
        assertEquals(List.of(known, late), game.cancelled);
        assertFalse(game.confirm(known).ok());
        assertFalse(game.confirm(late).ok());
    }

    @Test void consumeChecksModelWithoutWaitingForATickAndAllowsManualCards() {
        var game = new Game();
        var card = new ApiPlan();
        var ready = new ArrayList<String>();
        Object stale = game.model;
        game.tickets.prepare(card, game.scope, List.of(SETTLE), stale, ready::add);
        String token = game.reply();
        game.model = null;
        assertTrue(game.tickets.consume(card, game.scope, List.of(SETTLE)).isEmpty());
        assertFalse(game.confirm(token).ok());

        var manual = new ApiPlan();
        game.tickets.prepare(manual, game.scope, List.of(SETTLE), null, ready::add);
        game.tickets.prepare(card, game.scope, List.of(SETTLE), stale, ready::add);
        String manualToken = game.reply();
        assertEquals(List.of("", TrialTickets.MODEL_CHANGED, ""), ready);
        game.model = new Object();
        assertEquals(List.of(new PlanConfirm.Command(AiActionService.CONFIRM_ORDER, List.of(manualToken), SETTLE.label())),
                game.tickets.consume(manual, game.scope, List.of(SETTLE)));
    }

    private record Model(String name) {}

    private static final class Game {
        final PlanBinding.Scope scope = new PlanBinding.Scope(1, new Object(), 2, 8);
        Object model = new Object();
        final TrialTickets tickets = new TrialTickets(this::exchange, () -> model);
        final OrderGuard guard = new OrderGuard();
        final ArrayDeque<CompletableFuture<AiActionResultPayload>> preparing = new ArrayDeque<>();
        final ArrayDeque<AiActionResultPayload> prepared = new ArrayDeque<>();
        final List<String> cancelled = new ArrayList<>();
        final List<AiActionPayload> executed = new ArrayList<>();
        int nextId = 1;

        CompletableFuture<AiActionResultPayload> exchange(PlanBinding.Scope scope, String kind, List<String> args) {
            assertEquals(this.scope, scope);
            int id = nextId++;
            return switch (kind) {
                case AiActionService.PREPARE_ORDER -> {
                    assertEquals(List.of("8", "2"), args.subList(0, 2));
                    prepared.addLast(guard.prepare(new AiActionPayload(id, args.get(2), args.subList(3, args.size())),
                            10, () -> true));
                    var future = new CompletableFuture<AiActionResultPayload>();
                    preparing.addLast(future);
                    yield future;
                }
                case AiActionService.CANCEL_ORDER -> {
                    cancelled.add(args.getFirst());
                    yield CompletableFuture.completedFuture(guard.cancel(id, args.getFirst(), 10));
                }
                case AiActionService.CONFIRM_ORDER -> CompletableFuture.completedFuture(confirm(args.getFirst()));
                default -> throw new AssertionError(kind);
            };
        }

        String reply() {
            var result = prepared.removeFirst();
            assertTrue(result.ok());
            preparing.removeFirst().complete(result);
            return result.message();
        }

        void replaceReply(String token) {
            prepared.removeFirst();
            preparing.removeFirst().complete(new AiActionResultPayload(0, true, token));
        }

        AiActionResultPayload confirm(String token) {
            return guard.confirm(nextId++, token, 10, order -> {
                executed.add(order);
                return new AiActionResultPayload(order.actionId(), true, "已接收");
            });
        }
    }
}
