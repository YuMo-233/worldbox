package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicLong;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.AdvisorDispatch.Identity;
import com.yumo233.worldbox.advisor.AdvisorDispatch.Turn;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.SiteResources;

class TrialProposalTest {
    private final AtomicLong now = new AtomicLong();
    private Object ticket = new Object();
    private final TrialProposal proposals = new TrialProposal(now::get, () -> ticket);

    private void propose(Turn turn, int city, String action) {
        proposals.propose(turn, city, action, ticket, "凭据");
    }

    @Test void changedModelCannotPublishOrConsumeAnOlderOffer() {
        Object old = ticket;
        var origin = turn("可以派猎人吗？");
        var next = turn("那你快去组织");
        ticket = new Object();
        proposals.propose(origin, 1, "hunt", old, "旧凭据");
        assertEquals(0, proposals.cityId());
        propose(origin, 1, "hunt");
        ticket = new Object();
        assertEquals("无", proposals.suggestion(next));
        propose(origin, 1, "hunt");
        assertEquals("hunt", proposals.suggestion(next));
        ticket = null;
        assertThrows(IllegalArgumentException.class, () -> proposals.take(next));
        assertEquals(0, proposals.cityId());
        ticket = old;
        propose(origin, 1, "hunt");
        assertEquals("hunt", proposals.suggestion(next));
        assertEquals("凭据", proposals.take(next).token());
        assertEquals(0, proposals.cityId());
    }
    private final PlanBinding.Scope scope = new PlanBinding.Scope(1, new Object(), 1, 5);
    private final Identity identity = new Identity(scope, new Object(), 2, 7);
    private final CouncilSite mark = new CouncilSite(12, 35, false, SiteResources.NONE);

    @Test void shortFollowupsConsumeExactlyTheRecordedAction() {
        for (String words : List.of("那你快去组织", "快点行动行动啊！", "继续", "继续办", "那就快去安排吧。")) {
            Turn origin = turn("下一步怎么补粮？");
            propose(origin, 1, "harvest");
            assertEquals("无", proposals.suggestion(origin));
            Turn next = turn(words);
            assertEquals("harvest", proposals.suggestion(next));
            assertEquals("harvest", proposals.suggestion(next));
            assertEquals(1, proposals.cityId());
            assertEquals("harvest", proposals.take(next).action());
            assertEquals(0, proposals.cityId());
            assertThrows(IllegalArgumentException.class, () -> proposals.take(next));
        }
    }

    @Test void modelProceedCannotMakeQuestionsDenialsOrNewInstructionsIntoAuthorization() {
        for (String words : List.of("继续？", "能继续吗", "先不要继续", "快点行动，再派兵",
                "继续打猎", "快去组织更多人", "快点行动，等兵力够了再做", "继续等")) {
            propose(turn("应该做什么"), 1, "hunt");
            Turn next = turn(words);
            assertEquals("hunt", proposals.suggestion(next));
            assertThrows(IllegalArgumentException.class, () -> proposals.take(next), words);
            assertEquals("无", proposals.suggestion(turn("继续")));
        }
    }

    @Test void onlyImmediatelyFollowingTurnMayUseTheProposal() {
        propose(turn("应该做什么"), 1, "farm");
        Turn next = turn("先查查库存");
        assertEquals("farm", proposals.suggestion(next));
        Turn skipped = turn("继续");
        assertEquals("无", proposals.suggestion(skipped));
        assertThrows(IllegalArgumentException.class, () -> proposals.take(skipped));
        propose(turn("应该做什么"), 1, "farm");
        proposals.clear();
        assertEquals("无", proposals.suggestion(turn("继续")));
    }

    @Test void expiryIsRecheckedAfterInference() {
        propose(turn("应该做什么"), 1, "relief");
        now.set(TimeUnit.MINUTES.toNanos(2) - 1);
        Turn next = turn("继续");
        assertEquals("relief", proposals.suggestion(next));
        now.incrementAndGet();
        assertThrows(IllegalArgumentException.class, () -> proposals.take(next));
    }

    @Test void anotherSessionBoardSelectionMarkOrCityCannotInheritAProposal() {
        var changedSession = new PlanBinding.Scope(2, scope.connection(), 1, 5);
        var changedConnection = new PlanBinding.Scope(1, new Object(), 1, 5);
        var changedPolity = new PlanBinding.Scope(1, scope.connection(), 2, 5);
        var changedRound = new PlanBinding.Scope(1, scope.connection(), 1, 6);
        for (Turn next : List.of(
                turn(new Identity(changedSession, identity.level(), 2, 7), 1, 1, mark, null, 1, 42, "继续"),
                turn(new Identity(changedConnection, identity.level(), 2, 7), 1, 1, mark, null, 1, 42, "继续"),
                turn(new Identity(changedPolity, identity.level(), 2, 7), 1, 1, mark, null, 1, 42, "继续"),
                turn(new Identity(changedRound, identity.level(), 2, 7), 1, 1, mark, null, 1, 42, "继续"),
                turn(new Identity(scope, identity.level(), 3, 7), 1, 1, mark, null, 1, 42, "继续"),
                turn(new Identity(scope, new Object(), 2, 7), 1, 1, mark, null, 1, 42, "继续"),
                turn(new Identity(scope, identity.level(), 2, 6), 1, 1, mark, null, 1, 42, "继续"),
                turn(identity, 2, 1, mark, null, 1, 42, "继续"),
                turn(identity, 1, 2, mark, null, 1, 42, "继续"),
                turn(identity, 1, 1, null, null, 1, 42, "继续"),
                turn(identity, 1, 1, mark, null, 2, 42, "继续"),
                turn(identity, 1, 1, mark, null, 1, 66, "继续"))) {
            propose(turn("应该做什么"), 1, "hunt");
            assertEquals("无", proposals.suggestion(next));
            assertThrows(IllegalArgumentException.class, () -> proposals.take(next));
        }
    }

    @Test void newDaySameCityAndSameMarkCanCarryForwardVerifiedSettlement() {
        var point = new CivicArea("POINT", 12, 35, 12, 35);
        propose(turn(identity, 1, 1, mark, point, 1, 42, "这个标点适合建城吗？"), 1, "settle");
        var tomorrow = new Identity(scope, identity.level(), 2, 8);
        var samePoint = new CouncilSite(12, 35, false, SiteResources.NONE);
        Turn next = turn(tomorrow, 1, 1, samePoint, null, 1, 42, "继续");
        assertEquals("settle", proposals.suggestion(next));
        assertEquals("settle", proposals.take(next).action());
    }

    @Test void unrecognizedActionAndUnboundPointCannotBeCarriedForward() {
        propose(turn("应该做什么"), 1, "ore");
        assertEquals("无", proposals.suggestion(turn("继续")));
        var mismatchedPoint = new CivicArea("POINT", 30, 35, 30, 35);
        propose(turn(identity, 1, 1, mark, mismatchedPoint, 1, 42, "建城"), 1, "settle");
        assertEquals("无", proposals.suggestion(turn("继续")));
        propose(turn(identity, 1, 1, mark, mismatchedPoint, 1, 42, "砍树"), 1, "wood");
        assertEquals("无", proposals.suggestion(turn("继续")));
    }

    private Turn turn(String words) {
        return turn(identity, 1, 1, mark, null, 1, 42, words);
    }

    private Turn turn(Identity who, int selection, int focus, CouncilSite site, CivicArea area,
                      int cityOwner, int cityX, String words) {
        var city = new CityInfo(1, cityOwner, "王城", cityX, 50, 80, 192, 8, 50, 0, 2, 2, 6);
        var board = new SimSnapshot(who.day(), 1, 128, 0, SimSnapshot.SELECT_NONE, 0, true, true, true, true,
                List.of(new SimSnapshot.PolityInfo(1, "我国", 0, 1, 1, 8)), List.of(city), List.of());
        var point = area == null ? null : new FunctionIntentBinding.Point(area.x0(), area.z0());
        var context = new FunctionIntentBinding.Context(focus, 0, 0, 0L, point,
                List.of(new FunctionIntentBinding.Named(1, "王城")), List.of(), who.day(), 1);
        return new Turn(who, board, SimSnapshot.SELECT_CITY, selection, site, area, "", words, List.of(), context);
    }
}
