package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.SimControl;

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

    /** 单测执行器：只认 set_city_policy（单测源集不加载 Minecraft 侧 AiActionService）。 */
    private Plans.Outcome executePlan(SimControl ctl, UUID playerId, int polityId, Plans.Step step) {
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
    void placeholderCityIsFilledFromSettleResult() {
        List<Plans.Step> steps = List.of(
                new Plans.Step(AdvisorTools.SETTLE, List.of("100", "100"), "建城"),
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("expand", "$city"), "给新城设扩张"));
        assertTrue(Plans.start(sim, PLAYER, me, "建城再发展", steps).ok());
        tickDays(1);
        Plans.Executor fake = (ctl, playerId, polityId, step) -> {
            if (AdvisorTools.SETTLE.equals(step.kind())) {
                return Plans.Outcome.ok("城 #42「新」建好了 @100,100 人口20");
            }
            assertTrue(step.args().contains("42"), "占位符要被替换成上一步建出的城：" + step.args());
            return Plans.Outcome.ok("已设扩张");
        };
        Plans.tickDay(sim, fake);
        tickDays(1);
        List<Plans.Notice> done = Plans.tickDay(sim, fake);
        assertTrue(done.get(0).message().contains("全部办完了"), done.get(0).message());
        assertEquals(0, Plans.pendingCount());
    }
}
