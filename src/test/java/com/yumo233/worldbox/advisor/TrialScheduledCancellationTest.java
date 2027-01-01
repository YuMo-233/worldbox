package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.net.AiActionResultPayload;

class TrialScheduledCancellationTest {
    @Test void duplicateRequestWaitsForTheFirstReceipt() {
        var game = new Game();
        game.cancellation.request(game.scope);
        assertTrue(game.cancellation.request(game.scope).contains("请等回执"));
        assertEquals(1, game.requests.size());
        game.requests.getFirst().complete(new AiActionResultPayload(1, true, "已撤回第一条安排。"));
        assertEquals(List.of("【实况】已撤回第一条安排。"), game.receipts);

        game.cancellation.request(game.scope);
        assertEquals(2, game.requests.size());
    }

    @Test void lateReceiptFromEarlierScopeDoesNotAffectTheCurrentRequest() {
        var game = new Game();
        game.cancellation.request(game.scope);
        game.scope = new PlanBinding.Scope(1, game.scope.connection(), 2, 9);
        game.cancellation.request(game.scope);
        assertEquals(2, game.requests.size());
        game.requests.getFirst().complete(new AiActionResultPayload(1, true, "旧局已撤回。"));
        assertTrue(game.receipts.isEmpty());
        assertTrue(game.cancellation.request(game.scope).contains("请等回执"));
        assertEquals(2, game.requests.size());

        game.requests.getLast().completeExceptionally(new IllegalStateException("timeout"));
        assertEquals(List.of("【实况】撤回结果未知，请先核对待办。"), game.receipts);
        game.cancellation.request(game.scope);
        assertEquals(3, game.requests.size());
    }

    private static final class Game {
        PlanBinding.Scope scope = new PlanBinding.Scope(1, new Object(), 2, 8);
        final List<CompletableFuture<AiActionResultPayload>> requests = new ArrayList<>();
        final List<String> receipts = new ArrayList<>();
        final TrialScheduledCancellation cancellation = new TrialScheduledCancellation((owner, kind, args) -> {
            assertEquals(scope, owner);
            assertEquals(AiActionService.CANCEL_SCHEDULED, kind);
            assertEquals(List.of(Integer.toString(owner.round()), Integer.toString(owner.polityId())), args);
            var response = new CompletableFuture<AiActionResultPayload>();
            requests.add(response);
            return response;
        }, () -> scope, receipts::add);
    }
}
