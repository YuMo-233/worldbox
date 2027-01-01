package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.*;

import java.util.List;
import org.junit.jupiter.api.Test;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Identity;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Receipt;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Result;
import com.yumo233.worldbox.advisor.TrialReceipts.State;
import com.yumo233.worldbox.sim.CityPolicy;

class TrialReceiptsTest {
    private final Object connection = new Object();
    private final Object world = new Object();
    private final Object card = new Object();
    private final TrialReceipts book = new TrialReceipts();
    private static final String LABEL = "把南城的城策改成守城";

    private Identity identity(int owner, int day) {
        return new Identity(new PlanBinding.Scope(1L, connection, owner, 1), world, 5L, day);
    }

    private void offer(int day) {
        book.sync(identity(1, 2));
        book.offer(card, LABEL, new PlanConfirm.SetCityPolicy(List.of(1), CityPolicy.DEFEND, day, 0));
    }

    private boolean ok(String text) {
        return TrialReply.check("", text, book.recent(), false).issue().isEmpty();
    }

    @Test void followUpChangesAfterConfirmedPolicyButNotAfterBareApproval() {
        offer(0);
        assertTrue(ok("【进度1】南城改守城还在等你确认。"));
        assertFalse(ok("南城已改成守城。"));
        assertNull(book.update(card, State.ACCEPTED, "绕过确认"));
        book.update(card, State.WAITING, "");
        assertFalse(ok("南城已改成守城。"));
        assertTrue(ok("【进度1】还在等待回执。"));
        book.update(card, State.ACCEPTED, "回执 #5，南城已改成守城");
        assertEquals(State.APPLIED, book.recent().getFirst().state());
        assertTrue(ok("南城已改成守城。"));
        assertFalse(ok("已改为扩张。"));
        assertFalse(ok("尚未执行，我未批准任何操作。"));
        assertNull(book.update(card, State.WITHDRAWN, "重复撤回"));
        assertNull(book.update(card, State.WAITING, "重复确认"));
        assertEquals(1, book.recent().size());
    }

    private TrialReceipts.View apply(PolicyReceipt raw) {
        book.sync(identity(1, 2));
        book.offer(card, LABEL, new PlanConfirm.SetCityPolicy(List.of(1), CityPolicy.DEFEND, 0, 0), "南城");
        book.update(card, State.WAITING, "");
        return book.update(card, State.ACCEPTED, "回执 #17 · 城 #1", raw);
    }

    @Test void receiptNumbersAndOldHeadcountsCannotBecomeGarrison() {
        var view = apply(new PolicyReceipt(1, CityPolicy.DEFEND, 10));
        assertEquals("南城已改成守城，改完时有 10 名驻军。", view.detail());
        assertTrue(ok(view.detail()));
        assertFalse(ok("南城已改成守城，驻军17人。"));
        assertFalse(ok("北关已改成守城，驻军10人。"));
        assertFalse(ok("南城已改成征兵，驻军10人。"));
        assertFalse(ok("南城已改成守城，驻军1人。"));
        assertTrue(PolicyAdvice.asksCurrent("南城现在还有多少驻军？"));
        assertFalse(PolicyAdvice.asksCurrent("南城改完时有多少驻军？"));
    }

    @Test void missingNumbersAreNotInferredFromTheSummary() {
        var view = apply(null);
        assertEquals("南城已改成守城。", view.detail());
        assertTrue(ok(view.detail()));
        assertFalse(ok("南城已改成守城，驻军17人。"));
    }

    @Test void aReceiptForAnotherCityOrPolicyIsNotSuccess() {
        for (var raw : List.of(new PolicyReceipt(3, CityPolicy.DEFEND, 10), new PolicyReceipt(1, CityPolicy.MUSTER, 10))) {
            book.sync(null);
            assertEquals(State.UNKNOWN, apply(raw).state());
            assertFalse(ok("南城已改成守城，驻军10人。"));
        }
    }

    @Test void cancelledCardCannotBeRevivedOrBorrowedByNextRequest() {
        offer(0);
        book.update(card, State.WITHDRAWN, "");
        assertNull(book.update(card, State.WAITING, ""));
        assertFalse(ok("守城令已经生效。"));
        assertTrue(ok("守城已撤回，尚未执行。"));
        assertFalse(ok("【进度2】守城已撤回。"));
        assertTrue(ok("可以先让居民打猎。"));
    }

    @Test void delayedPolicyAndExpeditionNeverBecomeDoneOnAcceptance() {
        offer(8);
        book.update(card, State.WAITING, "");
        book.update(card, State.ACCEPTED, "第8天生效");
        assertEquals(State.ACCEPTED, book.recent().getFirst().state());
        assertFalse(ok("已经改成守城。"));
        Object trip = new Object();
        book.sent(trip, "派队建城");
        book.update(trip, State.ACCEPTED, "已派出");
        assertTrue(ok("已受理建城命令。"));
        assertFalse(ok("已完成建城。"));
    }

    @Test void directWorkKeepsTheGameMessageAndAcceptanceDoesNotMeanCompletion() {
        book.sync(identity(1, 2));
        book.sentWork(card, "南城的收割");
        var pending = book.recent().getFirst();
        assertTrue(pending.isWork());
        assertEquals(State.WAITING, pending.state());
        assertEquals("", pending.gameMessage());

        String message = "工单 #12 已登记。\n居民带回粮食后才算入库。" + "待核实。".repeat(60);
        var work = book.completeWork(card, new Receipt(Result.ADVANCE, message));
        assertEquals(State.ACCEPTED, work.state());
        assertNull(work.applied());
        assertEquals(message, work.gameMessage());
        assertTrue(work.detail().length() < message.length());
        assertFalse(work.detail().contains("\n"));
        assertTrue(ok("已受理南城的收割工单。"));
        assertFalse(ok("已完成收割。"));
        book.remember(work, "南城的收割工单已受理。");
        assertEquals(message, book.recent().getFirst().gameMessage());
    }

    @Test void workQueriesAndOtherOrdersCannotRewriteTheDispatchReceipt() {
        offer(0);
        var policy = book.update(card, State.WAITING, "");
        var work = new Object();
        var later = new Object();
        book.sentWork(work, "狩猎");
        book.sentWork(later, "采麦");
        assertNull(book.update(work, State.ACCEPTED, "进度已完成"));
        var query = new Receipt(Result.ADVANCE, "已回城，猎获已入库。");
        assertNull(book.completeWork(new Object(), query));
        assertNull(book.completeWork(card, query));
        var accepted = book.completeWork(work, new Receipt(Result.ADVANCE, "已派出猎人。"));
        assertNull(book.completeWork(work, query));
        assertEquals("采麦", book.recent().getFirst().label());
        assertSame(accepted, book.recent().get(1));
        assertSame(policy, book.recent().get(2));
        assertFalse(policy.isWork());
        book.sync(identity(2, 3));
        assertNull(book.completeWork(later, query));
        assertTrue(book.recent().isEmpty());
    }

    @Test void directWorkSeparatesRejectionFromMissingReceipt() {
        book.sync(identity(1, 2));
        book.sentWork(card, "采麦");
        var refused = book.completeWork(card, new Receipt(Result.BLOCKED, "没有熟麦。"));
        assertEquals(State.FAILED, refused.state());
        assertEquals("没有熟麦。", refused.gameMessage());

        var missing = new Object();
        book.sentWork(missing, "伐木");
        var unknown = book.completeWork(missing, null);
        assertEquals(State.UNKNOWN, unknown.state());
        assertEquals("", unknown.gameMessage());
    }

    @Test void lateReceiptsStayWithTheirOriginalOrder() {
        offer(0);
        book.update(card, State.WAITING, "");
        Object next = new Object();
        book.sent(next, "采麦");
        book.update(next, State.FAILED, "没有熟麦");
        book.update(card, State.ACCEPTED, "成功");
        assertEquals("采麦", book.recent().getFirst().label());
        var result = TrialReply.check("", "【进度2】南城已改成守城。", book.recent(), false);
        assertEquals("南城已改成守城。", result.text());
        assertTrue(result.issue().isEmpty());
        for (int i = 0; i < 6; i++) book.sent(new Object(), "伐木");
        assertEquals(5, book.recent().size());
        assertFalse(TrialReply.history(book.recent()).contains("南城"));
    }

    @Test void isolationIncludesOwnerWorldGenerationAndClockRollback() {
        var original = identity(1, 2);
        for (Identity id : List.of(identity(2, 3), identity(1, 1), new Identity(original.scope(), world, 7L, 3),
                new Identity(original.scope(), new Object(), 5L, 3),
                new Identity(new PlanBinding.Scope(2L, connection, 1, 1), world, 5L, 3),
                new Identity(new PlanBinding.Scope(1L, new Object(), 1, 1), world, 5L, 3))) {
            offer(0);
            book.sync(identity(1, 3));
            assertEquals(1, book.recent().size());
            book.sync(id);
            assertTrue(book.recent().isEmpty());
            assertNull(book.update(card, State.ACCEPTED, "旧局回执"));
        }
    }

    @Test void sameTextOnANewCardCannotBorrowCheckedSpeech() {
        offer(0);
        var pending = book.recent().getFirst();
        book.remember(pending, "还在等你确认。");
        assertEquals("还在等你确认。", book.explanation(pending));
        var withdrawn = book.update(card, State.WITHDRAWN, "");
        book.remember(pending, "迟到旧答");
        assertEquals("", book.explanation(pending));
        assertEquals("", book.explanation(withdrawn));
        book.remember(withdrawn, "守城已撤回。");
        var other = new Object();
        book.offer(other, LABEL, new PlanConfirm.SetCityPolicy(List.of(1), CityPolicy.DEFEND, 0, 0));
        var another = book.update(other, State.WITHDRAWN, "");
        assertEquals(another, withdrawn);
        assertEquals("", book.explanation(another));
        assertEquals("守城已撤回。", book.explanation(withdrawn));
        book.sync(null);
        assertEquals("", book.explanation(withdrawn));
    }

    @Test void partialBatchIsNotAWithdrawalAndTimeoutIsNotFailure() {
        var batch = new PlanReceipts(2);
        batch.record(PlanReceipts.Outcome.WITHDRAWN, "未发");
        assertEquals(State.WAITING, batch.result());
        batch.record(PlanReceipts.Outcome.ACCEPTED, "已发");
        assertEquals(State.PARTIAL, batch.result());
        var unknown = new PlanReceipts(1);
        unknown.record(PlanReceipts.Outcome.UNKNOWN, "超时");
        assertEquals(State.UNKNOWN, unknown.result());
    }
}
