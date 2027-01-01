package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.CivicArea;

import org.junit.jupiter.api.Test;

class OrderGuardTest {
    @Test
    void requestReplayReturnsTheReceiptEvenAfterAnInterveningRequest() {
        var guard = new OrderGuard();
        var executed = new AtomicInteger();
        var first = new AiActionPayload(1, "hunt", List.of("4"));
        var second = new AiActionPayload(2, "wood", List.of("4"));
        var result = guard.once(first, () -> done(first, executed));
        guard.once(second, () -> done(second, executed));

        assertEquals(result, guard.once(first, () -> done(first, executed)));
        var changed = new AiActionPayload(1, "hunt", List.of("8"));
        assertFalse(guard.once(changed, () -> done(changed, executed)).ok());
        assertEquals(2, executed.get());
    }

    @Test
    void agedRequestsCannotRunAgainAndRecentOutOfOrderRequestsWork() {
        var guard = new OrderGuard();
        var executed = new AtomicInteger();
        var first = new AiActionPayload(1, "hunt", List.of());
        var later = new AiActionPayload(600, "hunt", List.of());
        var reordered = new AiActionPayload(598, "hunt", List.of());
        assertTrue(guard.once(first, () -> done(first, executed)).ok());
        assertTrue(guard.once(later, () -> done(later, executed)).ok());
        assertTrue(guard.once(reordered, () -> done(reordered, executed)).ok());
        assertFalse(guard.once(first, () -> done(first, executed)).ok());
        assertEquals(3, executed.get());
    }

    @Test
    void ticketKeepsTheOriginalArgumentsAndEachChildExecutesOnlyOnce() {
        var guard = new OrderGuard();
        var executed = new AtomicInteger();
        var args = new ArrayList<>(List.of("4", "3"));
        var draft = new AiActionPayload(1, "order_army", args);
        String first = guard.prepare(draft, 100, () -> true).message();
        String second = guard.prepare(new AiActionPayload(2, "settle", List.of("15", "16")), 100, () -> true).message();
        args.set(0, "9");

        var confirmed = guard.confirm(3, first, 101, order -> {
            assertEquals(3, order.actionId());
            assertEquals("order_army", order.kind());
            assertEquals(List.of("4", "3"), order.args());
            return done(order, executed);
        });
        var replay = guard.confirm(4, first, 102, order -> done(order, executed));
        assertTrue(confirmed.ok());
        assertEquals(4, replay.actionId());
        assertEquals(confirmed.message(), replay.message());
        assertTrue(guard.confirm(5, second, 102, order -> done(order, executed)).ok());
        assertFalse(guard.cancel(6, first, 103).ok());
        assertEquals(2, executed.get());
    }

    @Test
    void cancellationScopeExpiryAndChangedTargetsPreventExecution() {
        var guard = new OrderGuard();
        var draft = new AiActionPayload(1, "order_army", List.of());
        var executed = new AtomicInteger();
        String canceled = guard.prepare(draft, 100, () -> true).message();
        assertTrue(guard.cancel(2, canceled, 101).ok());
        assertTrue(guard.cancel(3, canceled, 102).ok());
        assertFalse(guard.confirm(4, canceled, 103, order -> done(order, executed)).ok());

        String expiring = guard.prepare(draft, 100, () -> true).message();
        assertFalse(new OrderGuard().confirm(5, expiring, 105, order -> done(order, executed)).ok());
        assertFalse(guard.confirm(6, expiring, 6100, order -> done(order, executed)).ok());

        var current = new AtomicBoolean(true);
        String changed = guard.prepare(draft, 110, current::get).message();
        current.set(false);
        assertFalse(guard.confirm(7, changed, 115, order -> done(order, executed)).ok());
        current.set(true);
        assertFalse(guard.confirm(8, changed, 116, order -> done(order, executed)).ok());
        assertEquals(0, executed.get());
    }

    @Test
    void failureDuringExecutionCannotReplayTheSameTicket() {
        var guard = new OrderGuard();
        var executed = new AtomicInteger();
        var draft = new AiActionPayload(1, "settle", List.of());
        String ticket = guard.prepare(draft, 100, () -> true).message();
        assertThrows(IllegalStateException.class, () -> guard.confirm(2, ticket, 105, order -> {
            executed.incrementAndGet();
            throw new IllegalStateException("执行途中失败");
        }));
        assertFalse(guard.confirm(3, ticket, 106, order -> done(order, executed)).ok());
        assertEquals(1, executed.get());
    }

    @Test
    void structuredWriteRequiresOriginalWordsThatAuthorizeItsAction() {
        assertEquals("帮我挖矿", CivicOrders.authorize(CivicIntent.Action.ORE, "帮我挖矿"));
        assertThrows(IllegalArgumentException.class,
                () -> CivicOrders.authorize(CivicIntent.Action.ORE, "帮我砍树"));
        assertThrows(IllegalArgumentException.class,
                () -> CivicOrders.authorize(CivicIntent.Action.ORE, "等到粮够了，帮我挖矿"));
        assertThrows(IllegalArgumentException.class,
                () -> CivicOrders.authorize(CivicIntent.Action.ORE, "挖矿能补粮吗？"));
    }

    @Test
    void typedPointMustAgreeWithExplicitCoordinates() {
        var point = new CivicArea("POINT", 14, 8, 14, 8);
        CivicOrders.checkExplicitPoint("去（14，8）砍树", point);
        CivicOrders.checkExplicitPoint("去坐标 14,8 砍树", point);
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.checkExplicitPoint("去（8，14）砍树", point));
        assertThrows(IllegalArgumentException.class, () -> CivicOrders.checkExplicitPoint("去（14，8）砍树", null));
    }

    private static AiActionResultPayload done(AiActionPayload order, AtomicInteger executed) {
        executed.incrementAndGet();
        return new AiActionResultPayload(order.actionId(), true, order.kind());
    }
}
