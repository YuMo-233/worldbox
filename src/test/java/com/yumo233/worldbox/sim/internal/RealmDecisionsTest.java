package com.yumo233.worldbox.sim.internal;

import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.RealmQuestion.Kind;
import com.yumo233.worldbox.sim.RealmQuestion.Outcome;
import com.yumo233.worldbox.sim.RealmQuestion.Status;
import org.junit.jupiter.api.Test;

import java.io.ByteArrayInputStream;
import java.io.ByteArrayOutputStream;
import java.io.DataInputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

class RealmDecisionsTest {
    private final Set<Integer> players = new HashSet<>(Set.of(1, 2));
    private final Set<Integer> living = new HashSet<>(Set.of(1, 2, 3, 4, 5));
    private final RealmDecisions decisions = new RealmDecisions(players::contains, living::contains);

    @Test
    void isolatesConcurrentQuestionsByGameAndOwningRealm() {
        RealmQuestion first = propose(3, 1, 3, Kind.DECLARE_WAR);
        RealmQuestion second = propose(3, 1, 4, Kind.BETRAYAL);
        RealmQuestion other = propose(3, 2, 3, Kind.DECLARE_WAR);
        assertEquals(List.of(first, second), decisions.questions(1));
        assertEquals(List.of(other), decisions.questions(2));
        assertSame(first, propose(4, 1, 3, Kind.DECLARE_WAR));
        assertNull(propose(4, 1, 3, Kind.BETRAYAL));
        assertNull(propose(4, 3, 1, Kind.DECLARE_WAR));
        assertNull(decisions.propose(4, 1, 2, 3, Kind.BETRAYAL, 0, "乙", "理由"));
        assertEquals(Status.STALE, decisions.reply(UUID.randomUUID(), 1, 1, first.id(), true, 4,
                question -> fail("不同对局不能执行")).status());
        assertEquals(Status.STALE, decisions.reply(first.gameId(), 1, 2, first.id(), true, 4,
                question -> fail("别国不能执行")).status());
        assertEquals(Status.STALE, decisions.reply(first.gameId(), 2, 2, first.id(), true, 4,
                question -> fail("别国不能冒用编号")).status());
        assertEquals(List.of(first, second), decisions.questions(1));
    }

    @Test
    void confirmsOnceAndReturnsTheSameReceiptAfterReload() throws IOException {
        RealmQuestion first = propose(3, 1, 3, Kind.DECLARE_WAR);
        RealmQuestion second = propose(3, 1, 4, Kind.BETRAYAL);
        RealmQuestion rejected = propose(3, 1, 5, Kind.BETRAYAL);
        AtomicInteger executions = new AtomicInteger();
        var receipt = decisions.reply(first.gameId(), 1, 1, first.id(), true, 4, question -> {
            executions.incrementAndGet();
            return Outcome.approved("已宣战");
        });
        var rejection = decisions.reply(rejected.gameId(), 1, 1, rejected.id(), false, 4,
                question -> fail("拒绝不能触发外交动作"));
        assertEquals(Status.APPROVED, receipt.status());
        assertEquals(Status.REJECTED, rejection.status());
        assertEquals(1, executions.get());

        RealmDecisions reloaded = new RealmDecisions(players::contains, living::contains);
        reloaded.restore(roundTrip(decisions.snapshot()));
        assertEquals(List.of(second), reloaded.questions(1));
        assertEquals(rejection, reloaded.latestReceipt(1));
        assertEquals(receipt, reloaded.reply(first.gameId(), 1, 1, first.id(), false, 5,
                question -> fail("已答复的请示不能再次执行")));
        assertFalse(reloaded.canPropose(5, 1, 5));
        assertEquals(decisions.snapshot(), reloaded.snapshot());
        assertTrue(reloaded.canPropose(14, 1, 5));
        RealmQuestion newQuestion = reloaded.propose(14, 1, 1, 5, Kind.DECLARE_WAR, 0, "乙", "理由");
        assertNotNull(newQuestion);
        assertTrue(newQuestion.id() > rejected.id());
    }

    @Test
    void expiresAtTheDeadlineAndSharesCooldownAcrossWarKinds() {
        RealmQuestion first = propose(7, 1, 3, Kind.BETRAYAL);
        long deadline = 7 + RealmDecisions.QUESTION_DAYS;
        assertEquals(deadline, first.expiresDay());
        var receipt = decisions.reply(first.gameId(), 1, 1, first.id(), true, deadline,
                question -> fail("过期请示不能执行"));
        assertEquals(Status.EXPIRED, receipt.status());
        assertEquals(List.of(), decisions.questions(1));
        assertNull(propose(deadline + 9, 1, 3, Kind.DECLARE_WAR));
        assertTrue(decisions.canPropose(deadline + RealmDecisions.COOLDOWN_DAYS, 1, 3));
    }

    @Test
    void closesChangedQuestionsAndRotatesIdentityAfterReset() {
        RealmQuestion first = propose(3, 1, 3, Kind.DECLARE_WAR);
        var changed = decisions.reply(first.gameId(), 1, 1, first.id(), true, 4,
                question -> Outcome.changed("已有停战协定"));
        assertEquals(Status.CHANGED, changed.status());
        assertEquals("已有停战协定", changed.message());
        assertEquals(List.of(), decisions.questions(1));
        RealmQuestion second = propose(4, 1, 4, Kind.BETRAYAL);
        living.remove(4);
        decisions.advance(4);
        assertEquals(second.id(), decisions.latestReceipt(1).questionId());
        assertEquals(Status.CHANGED, decisions.latestReceipt(1).status());

        long previousGeneration = decisions.generation();
        decisions.reset();
        assertNotEquals(previousGeneration, decisions.generation());
        assertSame(RealmDecisions.Snapshot.EMPTY, decisions.snapshot());
        RealmQuestion afterReset = propose(3, 1, 3, Kind.DECLARE_WAR);
        assertEquals(first.id(), afterReset.id());
        assertNotEquals(first.gameId(), afterReset.gameId());
        assertEquals(Status.STALE, decisions.reply(first.gameId(), 1, 1, first.id(), true, 4,
                question -> fail("重开对局不能执行旧按钮")).status());
        assertEquals(List.of(afterReset), decisions.questions(1));
    }

    private RealmQuestion propose(long day, int from, int to, Kind kind) {
        return decisions.propose(day, from, from, to, kind, 0, "乙", "理由");
    }

    private static RealmDecisions.Snapshot roundTrip(RealmDecisions.Snapshot snapshot) throws IOException {
        var data = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(data)) {
            RealmDecisionStore.write(out, snapshot);
        }
        try (var in = new DataInputStream(new ByteArrayInputStream(data.toByteArray()))) {
            RealmDecisions.Snapshot restored = RealmDecisionStore.read(in);
            assertEquals(-1, in.read());
            return restored;
        }
    }
}
