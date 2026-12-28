package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.internal.SandboxSim;

class ArmyDirectiveTest {
    private final UUID player = new UUID(0, 27);
    private final SandboxSim sim = new SandboxSim(7L, 256);
    private int me, opponent, home, target, army;

    @BeforeEach
    void setup() {
        me = sim.foundPolity("我方", 0xFF33AA33);
        opponent = sim.foundPolity("邻国", 0xFFAA3333);
        sim.setPlayerPolity(me);
        sim.bindPlayerPolity(player.toString(), me);
        home = sim.foundCityForce(me, 20, 20, 590, "老家");
        target = sim.foundCityForce(opponent, 80, 80, 100, "河港");
        army = sim.spawnArmy(home, 10);
    }

    @AfterEach
    void cleanup() {
        PendingOrders.clear();
        Plans.clear();
    }

    private List<String> attack() {
        return List.of(String.valueOf(army), String.valueOf(target));
    }

    private void schedule(int day, int troops) {
        PendingOrders.schedule(sim, player, me, "order_army", attack(),
                new PendingOrders.Condition(day, troops), null, false);
    }

    private void expectCancelled(String reason) {
        var notices = PendingOrders.tickDay(sim, (world, order) -> fail("作废的命令不应交给执行器"));
        assertEquals(1, notices.size());
        assertEquals(player, notices.getFirst().playerId());
        String text = notices.getFirst().message();
        assertTrue(text.contains(reason), text);
        assertEquals(0, PendingOrders.pendingCount(player));
        assertFalse(sim.army(army).marching);
    }

    @Test
    void attackAndHoldReadBackActualState() {
        var result = ArmyDirective.parse(sim, me, attack()).execute(sim, me);
        assertTrue(result.ok(), result.message());
        assertTrue(result.message().contains("河港"));
        assertTrue(result.message().contains("守军 " + sim.city(target).troops));
        assertTrue(result.message().contains("尚未结算战果"));
        assertEquals(target, sim.army(army).targetCityId);
        assertTrue(sim.army(army).marching);
        var hold = ArmyDirective.parse(sim, me, List.of(String.valueOf(army)));
        assertEquals(hold, ArmyDirective.parse(sim, me, List.of(String.valueOf(army), "0")));
        assertEquals(hold, ArmyDirective.parse(sim, me, List.of(String.valueOf(army), "  ")));
        assertTrue(hold.execute(sim, me).message().contains("原地驻守"));
        assertEquals(0, sim.army(army).targetCityId);
        assertFalse(sim.army(army).marching);
    }

    @Test
    void illegalTargetsNeverReplaceCurrentMarch() {
        sim.orderArmy(army, target);
        String id = String.valueOf(army);
        for (var args : List.of(List.of(id, "-1"), List.of(id, "abc"), List.of(id, "99999"),
                List.of(id, String.valueOf(home)), List.of(id, "0", "1"), List.of("0"))) {
            assertThrows(IllegalArgumentException.class, () -> ArmyDirective.parse(sim, me, args));
        }
        assertThrows(IllegalArgumentException.class, () -> ArmyDirective.parse(sim, opponent, attack()));
        sim.army(army).strength = 0;
        assertThrows(IllegalArgumentException.class, () -> ArmyDirective.parse(sim, me, attack()));
        assertEquals(target, sim.army(army).targetCityId);
    }

    @Test
    void thirdPartyCaptureCancelsBeforeDeadline() {
        schedule(30, 0);
        sim.city(target).polityId = sim.foundPolity("第三国", 0xFFAAAA33);
        expectCancelled("易主");
    }

    @Test
    void diplomaticChangeBlocksAnAlreadyApprovedAttack() {
        schedule(30, 0);
        sim.setStance(me, opponent, Stance.ALLIANCE);
        expectCancelled("盟友");
    }

    @Test
    void lossOfCommandAndCapturedGarrisonInvalidateOrders() {
        schedule(30, 0);
        sim.bindPlayerPolity(player.toString(), opponent);
        expectCancelled("不再指挥");
        sim.bindPlayerPolity(player.toString(), me);
        schedule(0, 30);
        sim.city(home).polityId = opponent;
        expectCancelled("失守");
    }

    @Test
    void lossOfHomeAlsoCancelsAnOrderWithOnlyADate() {
        schedule(30, 0);
        sim.city(home).polityId = opponent;
        expectCancelled("失守");
    }

    @Test
    void aFailedExecutorDoesNotSilenceOtherOrders() {
        schedule(1, 0);
        schedule(1, 0);
        sim.tick();
        var notices = PendingOrders.tickDay(sim, (world, order) -> {
            throw new IllegalStateException("无法调兵");
        });
        assertEquals(2, notices.size());
        assertTrue(notices.stream().allMatch(n -> n.message().contains("无法调兵")));
        assertEquals(0, PendingOrders.pendingCount(player));
    }

    @Test
    void missingReceiptNeverReportsSuccessOrRetries() {
        schedule(1, 0);
        sim.tick();
        var notice = PendingOrders.tickDay(sim, (world, order) -> null).getFirst();
        assertTrue(notice.message().contains("没有收到执行回执"), notice.message());
        assertFalse(notice.message().contains("已执行"));
        assertEquals(0, PendingOrders.pendingCount(player));
    }

    @Test
    void planRejectsBadSecondStepAndRechecksOwnerBeforeExecuting() {
        var first = new Plans.Step("order_army", List.of(String.valueOf(army)), "驻守");
        var invalid = new Plans.Step("order_army", List.of(String.valueOf(army), String.valueOf(home)), "误击");
        var invalidPlan = Plans.start(sim, player, me, "守城", List.of(first, invalid));
        assertFalse(invalidPlan.ok());
        assertTrue(invalidPlan.message().contains("第 2 步"));
        assertEquals(0, Plans.pendingCount(player));
        var second = new Plans.Step("order_army", attack(), "出兵");
        assertTrue(Plans.start(sim, player, me, "驻守后出兵", List.of(first, second)).ok());
        sim.tick();
        Plans.tickDay(sim, (world, who, polity, step) -> Plans.Outcome.ok("已驻守"));
        sim.tick();
        sim.city(target).polityId = sim.foundPolity("第三国", 0xFFAAAA33);
        var notice = Plans.tickDay(sim, (world, who, polity, step) -> fail("目标已变更")).getFirst();
        assertTrue(notice.message().contains("易主"), notice.message());
        assertEquals(0, Plans.pendingCount(player));
    }
}
