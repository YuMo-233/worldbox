package com.yumo233.worldbox.order;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.advisor.AdvisorContext;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.net.SimSnapshot.ArmyInfo;
import com.yumo233.worldbox.net.SimSnapshot.CityInfo;
import com.yumo233.worldbox.net.SimSnapshot.PolityInfo;
import com.yumo233.worldbox.net.SimSnapshot.StanceInfo;
import com.yumo233.worldbox.order.OrderInterpreterTest.FakeBackend;
import com.yumo233.worldbox.order.OrderInterpreterTest.FakeLlm;
import com.yumo233.worldbox.sim.Stance;

class BattleCommandTest {
    private final FakeBackend backend = new FakeBackend();
    private final ArmyInfo first = new ArmyInfo(7, 1, 1, 8, 8, 45, 0, false);
    private final ArmyInfo second = new ArmyInfo(8, 1, 1, 20, 20, 60, 0, false);

    private static SimSnapshot battle(int selected, List<ArmyInfo> armies, List<StanceInfo> stances) {
        return new SimSnapshot(42L, 2, 1024, 1234L, selected == 0 ? SimSnapshot.SELECT_NONE
                : SimSnapshot.SELECT_ARMY, selected, true, true, true, false, true, true, true, true, 4,
                List.of(new PolityInfo(1, "东国", 0xFFFFAA00, 1, 1, 100),
                        new PolityInfo(2, "西国", 0xFFAAFF00, 2, 1, 100)),
                List.of(new CityInfo(1, 1, "石门", 0, 0, 100, 50, 37, 70, 5, 1, 2, 20),
                        new CityInfo(2, 2, "柳城", 80, 80, 100, 50, 70, 70, 5, 1, 0, 20)),
                armies, List.of(), SimSnapshot.PHASE_RUNNING, stances, List.of(), List.of());
    }

    private OrderOutcome issue(SimSnapshot snapshot, Intent intent, Aim aim) {
        return new OrderInterpreter(new FakeLlm(intent), backend).handle(snapshot, 1, "调兵", aim);
    }

    private static ArmyInfo incoming(int id, int x, int strength) {
        return new ArmyInfo(id, 2, 2, x, 0, strength, 1, true);
    }

    @Test
    void threatSummaryPrioritizesEtaThenStrengthAndCountsTruncatedUnits() {
        SimSnapshot snapshot = battle(0, List.of(incoming(1, 80, 15), incoming(2, 40, 10),
                incoming(3, 30, 10), incoming(4, 3, 12), incoming(5, 4, 20), incoming(6, 0, 0)), List.of());
        String text = AdvisorContext.build(snapshot, 1);
        var threats = text.lines().filter(s -> s.startsWith("敌方动向")).toList();
        assertEquals(4, threats.size(), text);
        assertTrue(threats.getFirst().contains("#5 兵力 20"), text);
        assertTrue(threats.getFirst().contains("来军共 67 兵，守军 37"), text);
        assertFalse(threats.getFirst().contains("城墙"), text);
        assertTrue(threats.get(1).contains("#4 兵力 12"), text);
        assertEquals(1, threats.stream().filter(s -> s.contains("来军共")).count());
    }

    @Test
    void attackEstimateUsesGarrisonEvenWithLegacyWallCount() {
        SimSnapshot snapshot = battle(0, List.of(), List.of());
        assertEquals(37, OrderInterpreter.requiredTroops(snapshot.city(1)));
    }

    @Test
    void enemyOrStaleSelectionNeverBecomesHoldAll() {
        for (int id : List.of(9, 999)) {
            SimSnapshot snapshot = battle(id, List.of(first, second, incoming(9, 30, 10)), List.of());
            var outcome = issue(snapshot, Intent.hold("", ""), Aim.none());
            assertEquals(OrderOutcome.Status.REFUSED, outcome.status(), outcome.message());
            assertTrue(backend.calls.isEmpty());
        }
    }

    @Test
    void pointFiltersArmiesAndExplicitIdOverridesSelection() {
        var enemy = new ArmyInfo(9, 2, 2, 20, 20, 30, 0, false);
        var snapshot = battle(7, List.of(first, second, enemy), List.of());
        var hold = issue(snapshot, Intent.hold("", ""), Aim.point(20, 20));
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, hold.status(), hold.message());
        issue(snapshot, Intent.hold("#8", ""), Aim.none());
        assertEquals(List.of("orderArmy(8,0,0,0,false)", "orderArmy(8,0,0,0,false)"), backend.calls);
    }

    @Test
    void emptyAimNeverFallsBackToNamedCityOrWholeArmy() {
        var snapshot = battle(0, List.of(first, second), List.of());
        assertEquals(OrderOutcome.Status.REFUSED,
                issue(snapshot, Intent.attack("柳城", ""), Aim.point(400, 400)).status());
        assertEquals(OrderOutcome.Status.REFUSED,
                issue(snapshot, Intent.hold("", ""), Aim.point(400, 400)).status());
        assertTrue(backend.calls.isEmpty());
    }

    @Test
    void alliesAndVassalsCannotBeAttackTargets() {
        for (Stance stance : List.of(Stance.ALLIANCE, Stance.VASSAL)) {
            var snapshot = battle(0, List.of(first, second), List.of(new StanceInfo(2, 1, stance.ordinal(), 0)));
            var outcome = issue(snapshot, Intent.attack("柳城", ""), Aim.none());
            assertEquals(OrderOutcome.Status.REFUSED, outcome.status(), outcome.message());
            assertTrue(backend.calls.isEmpty());
        }
    }

    @Test
    void attackListsCombinedStrengthAndSlowestEtaBeforeConfirmation() {
        var snapshot = battle(0, List.of(first, second), List.of());
        var outcome = issue(snapshot, Intent.attack("柳城", ""), Aim.none());
        assertEquals(OrderOutcome.Status.NEED_CONFIRM, outcome.status(), outcome.message());
        assertTrue(outcome.message().contains("105 兵"), outcome.message());
        assertTrue(outcome.message().contains("18 天"), outcome.message());
        assertFalse(outcome.message().contains("已出兵"));
        assertEquals(2, backend.calls.size());
    }

    @Test
    void failedFirstCommandStopsTheRestAndPreservesReason() {
        var snapshot = battle(0, List.of(first, second), List.of());
        backend.refuse = "目标已易主";
        var llm = new FakeLlm(Intent.attack("柳城", ""));
        llm.polishPrefix = "已经出发了";
        var outcome = new OrderInterpreter(llm, backend).handle(snapshot, 1, "调兵", Aim.none());
        assertEquals(OrderOutcome.Status.FAILED, outcome.status());
        assertTrue(outcome.message().contains("目标已易主"));
        assertFalse(outcome.message().contains("已经出发了"));
        assertEquals(1, outcome.commands().size());
        assertEquals(1, backend.calls.size());
    }
}
