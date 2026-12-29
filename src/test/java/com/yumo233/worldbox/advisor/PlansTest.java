package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimStateRecord;

/** 长线多步计划：跨天一步、续跑做到底、叫停、撤销回滚城策。纯 sim 单测。 */
class PlansTest {
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");
    private SandboxSim sim;
    private int me;
    private int home;

    @BeforeEach
    void setUp() {
        Plans.clear();
        sim = new SandboxSim(7L, 256);
        me = sim.foundPolity("我方", 0xFF33AA33);
        sim.setPlayerPolity(me);
        sim.bindPlayerPolity(PLAYER.toString(), me);
        home = sim.foundCityForce(me, 40, 40, 300, "老家");
        PendingOrders.clear();
    }

    private void tickDays(int n) {
        for (int i = 0; i < n; i++) {
            sim.tick();
        }
    }

    /** 单测执行器走真实模拟核心，避免加载 Minecraft 侧 AiActionService。 */
    private Plans.Outcome executePlan(SimControl ctl, UUID playerId, int polityId, Plans.Step step) {
        if (AdvisorTools.SETTLE.equals(step.kind())) {
            var expedition = ctl.orderColony(polityId, Integer.parseInt(step.args().get(0)),
                    Integer.parseInt(step.args().get(1)));
            return expedition.success() ? Plans.Outcome.dispatched("从城 #" + expedition.sourceCityId() + "出发", expedition)
                    : Plans.Outcome.fail(expedition.reason());
        }
        if (AdvisorTools.SET_CITY_POLICY.equals(step.kind())) {
            CityPolicy policy = CityPolicy.fromId(step.args().get(0));
            if (policy == null) {
                return Plans.Outcome.fail("不认识的城策：" + step.args().get(0));
            }
            int cityId = Integer.parseInt(step.args().get(1));
            ctl.setCityPolicy(cityId, policy);
            return Plans.Outcome.ok("城 #" + cityId + " 改成" + policy.displayName());
        }
        return Plans.Outcome.fail("单测执行器不认这个动作：" + step.kind());
    }

    @Test
    void planRunsOneStepPerDayAndFinishes() {
        List<Plans.Step> steps = List.of(
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("muster", Integer.toString(home)), "征兵"),
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("expand", Integer.toString(home)), "扩张"));
        Plans.Outcome started = Plans.start(sim, PLAYER, me, "两段发展", steps);
        assertTrue(started.ok(), started.message());
        assertEquals(1, Plans.pendingCount(PLAYER));

        tickDays(1);
        List<Plans.Notice> day1 = Plans.tickDay(sim, this::executePlan);
        assertEquals(1, day1.size(), "第二天要先办第 1 步");
        assertTrue(day1.get(0).message().contains("第 1/2 步"), day1.get(0).message());
        assertEquals(CityPolicy.MUSTER, sim.city(home).policy);
        assertEquals(1, Plans.pendingCount(PLAYER));

        tickDays(1);
        List<Plans.Notice> day2 = Plans.tickDay(sim, this::executePlan);
        assertEquals(1, day2.size());
        assertTrue(day2.get(0).message().contains("全部办完了"), day2.get(0).message());
        assertEquals(CityPolicy.EXPAND, sim.city(home).policy);
        assertEquals(0, Plans.pendingCount());
    }

    @Test
    void planRejectsWrongStepCount() {
        assertFalse(Plans.start(sim, PLAYER, me, "一步", List.of(
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("muster", Integer.toString(home)), "征兵"))).ok());
        assertFalse(Plans.start(sim, PLAYER, me, "五步", List.of(
                new Plans.Step("a", List.of(), "1"), new Plans.Step("b", List.of(), "2"),
                new Plans.Step("c", List.of(), "3"), new Plans.Step("d", List.of(), "4"),
                new Plans.Step("e", List.of(), "5"))).ok());
    }

    @Test
    void interruptStopsRemainingSteps() {
        List<Plans.Step> steps = List.of(
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("muster", Integer.toString(home)), "征兵"),
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("defend", Integer.toString(home)), "守城"));
        assertTrue(Plans.start(sim, PLAYER, me, "两段", steps).ok());
        tickDays(1);
        Plans.tickDay(sim, this::executePlan);
        assertEquals(CityPolicy.MUSTER, sim.city(home).policy);

        String msg = Plans.interrupt(PLAYER);
        assertTrue(msg.contains("已叫停"), msg);
        assertEquals(0, Plans.pendingCount(PLAYER));

        tickDays(3);
        assertTrue(Plans.tickDay(sim, this::executePlan).isEmpty());
        assertEquals(CityPolicy.MUSTER, sim.city(home).policy, "叫停后第 2 步不许再执行");
    }

    @Test
    void undoRestoresCityPolicyOfDoneSteps() {
        List<Plans.Step> steps = List.of(
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("muster", Integer.toString(home)), "征兵"),
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("defend", Integer.toString(home)), "守城"));
        assertTrue(Plans.start(sim, PLAYER, me, "两段", steps).ok());
        tickDays(1);
        Plans.tickDay(sim, this::executePlan);
        assertEquals(CityPolicy.MUSTER, sim.city(home).policy);

        String msg = Plans.undo(sim, PLAYER);
        assertTrue(msg.contains("改回原样"), msg);
        assertEquals(CityPolicy.DEFAULT, sim.city(home).policy, "撤销要把城策改回原样");
        tickDays(3);
        Plans.tickDay(sim, this::executePlan);
        assertEquals(CityPolicy.DEFAULT, sim.city(home).policy, "撤销后剩下的步不许再执行");
    }

    @Test
    void delayedSettlementResolvesCityOnlyOnArrival() {
        long dispatchDay = sim.day() + 2;
        beginSettlement(List.of("120", "40", "when:" + dispatchDay + ":0", AiActionService.CONFIRMED));
        tickDays(1);
        assertNull(sim.ending(), "自由沙盘开局只有一个王国，还应能派队开拓");
        assertTrue(Plans.tickDay(sim, this::executePlan).isEmpty());
        assertTrue(sim.armies().isEmpty());

        tickDays(1);
        var dispatched = Plans.tickDay(sim, this::executePlan);
        assertTrue(dispatched.getFirst().message().contains("已派遣"), dispatched.getFirst().message());
        assertEquals(1, sim.cities().size());
        assertTrue(sim.armies().iterator().next().settling);
        tickDays(1);
        assertTrue(Plans.tickDay(sim, this::executePlan).isEmpty());
        assertEquals(CityPolicy.DEFAULT, sim.city(home).policy);

        String finished = finishPlan();
        assertTrue(finished.contains("全部办完了"), finished);
        var founded = sim.cities().stream().filter(city -> city.x == 120 && city.z == 40).findFirst().orElseThrow();
        assertEquals(CityPolicy.DEFEND, founded.policy);
        assertEquals(CityPolicy.DEFAULT, sim.city(home).policy);
    }

    @Test
    void savedExpeditionResumesOnceAndBindsOnlyItsOwnNewCity() {
        beginSettlement(List.of("120", "40"));
        resumeGame();
        assertTrue(sim.armies().isEmpty());
        tickDays(1);
        assertTrue(Plans.tickDay(sim, this::executePlan).getFirst().message().contains("已派遣"));
        int id = sim.armies().iterator().next().id;
        int food = sim.city(home).food;
        resumeGame();
        assertEquals(1, Plans.pendingCount(PLAYER));
        assertEquals(1, sim.armies().size());
        assertTrue(sim.army(id).settling);
        assertEquals(food, sim.city(home).food);
        assertTrue(Plans.tickDay(sim, this::executePlan).isEmpty());
        for (int i = 0; i < 32 && sim.army(id) != null; i++) {
            tickDays(1);
            Plans.tickDay(sim, this::executePlan);
        }
        assertEquals(2, sim.cities().size());
        assertEquals(1, Plans.pendingCount(PLAYER));
        resumeGame();
        assertTrue(finishPlan().contains("全部办完了"));
        assertEquals(CityPolicy.DEFEND, sim.cities().stream().filter(c -> c.id != home).findFirst().orElseThrow().policy);
        assertEquals(CityPolicy.DEFAULT, sim.city(home).policy);
        resumeGame();
        assertEquals(0, Plans.pendingCount());
    }

    private void resumeGame() {
        var state = sim.currentState();
        state.advisorOrders = AdvisorSave.encode(sim);
        var saved = SimStateRecord.decode(state.encode());
        sim = new SandboxSim(7L, 256);
        sim.restoreState(saved);
        AdvisorSave.restore(sim, saved.advisorOrders);
    }

    @Test
    void staleOrBrokenOrdersCannotDispatchAfterLoad() {
        beginSettlement(List.of("120", "40"));
        PendingOrders.schedule(sim, PLAYER, me, AiActionService.KIND_SETTLE, List.of("160", "40"),
                new PendingOrders.Condition(12, 0), "第十二天开拓", false);
        byte[] data = AdvisorSave.encode(sim);
        byte[] broken = java.util.Arrays.copyOf(data, data.length - 1);
        assertThrows(IllegalArgumentException.class, () -> AdvisorSave.restore(sim, broken));
        assertEquals(0, Plans.pendingCount());
        assertEquals(0, PendingOrders.pendingCount());
        sim.bindPlayerPolity(PLAYER.toString(), sim.foundPolity("别国", 0xFF112233));
        AdvisorSave.restore(sim, data);
        assertEquals(0, Plans.pendingCount());
        assertEquals(0, PendingOrders.pendingCount());
        tickDays(1);
        assertThrows(IllegalArgumentException.class, () -> AdvisorSave.restore(sim, data));
        assertTrue(sim.armies().isEmpty());
    }

    @Test
    void unrelatedCityAtLandingSiteDoesNotCompleteSettlement() {
        beginSettlement(List.of("120", "40"));
        tickDays(1);
        var dispatched = Plans.tickDay(sim, this::executePlan);
        assertTrue(dispatched.getFirst().message().contains("已派遣"), dispatched.getFirst().message());
        int unrelated = sim.foundCityForce(me, 120, 40, 20, "管理员造景城");

        String failed = finishPlan();
        assertTrue(failed.contains("未能在指定落点留下本国新城"), failed);
        assertEquals(CityPolicy.DEFAULT, sim.city(unrelated).policy);
    }

    @Test
    void undoStopsDependentStepsButLeavesDispatchedArmyInTheField() {
        beginSettlement(List.of("120", "40"));
        tickDays(1);
        var dispatched = Plans.tickDay(sim, this::executePlan);
        assertTrue(dispatched.getFirst().message().contains("已派遣"), dispatched.getFirst().message());
        int armyId = sim.armies().iterator().next().id;

        String undone = Plans.undo(sim, PLAYER);
        assertTrue(undone.contains("继续执行开拓令"), undone);
        assertTrue(sim.army(armyId).settling);
        for (int i = 0; i < 24 && sim.army(armyId) != null; i++) {
            tickDays(1);
            assertTrue(Plans.tickDay(sim, this::executePlan).isEmpty());
        }
        var founded = sim.cities().stream().filter(city -> city.x == 120 && city.z == 40).findFirst().orElseThrow();
        assertEquals(CityPolicy.DEFAULT, founded.policy);
        assertEquals(0, Plans.pendingCount());
    }

    private void beginSettlement(List<String> settleArgs) {
        sim.setSettleMinDistance(60);
        sim.setMarchSpeed(8);
        List<Plans.Step> steps = List.of(
                new Plans.Step(AdvisorTools.SETTLE, settleArgs, "建城"),
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("defend", "$city"), "给新城设守城"));
        Plans.Outcome started = Plans.start(sim, PLAYER, me, "建城再发展", steps);
        assertTrue(started.ok(), started.message());
    }

    private String finishPlan() {
        String last = "";
        for (int day = 0; day < 32 && Plans.pendingCount() > 0; day++) {
            tickDays(1);
            for (Plans.Notice notice : Plans.tickDay(sim, this::executePlan)) {
                last = notice.message();
            }
        }
        assertEquals(0, Plans.pendingCount());
        return last;
    }
}
