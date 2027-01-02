package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assertions.fail;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.Stance;

/**
 * 带条件待办的求值规则（G428 ~ G430）。
 *
 * <p>只测 {@link PendingOrders} 本身：真正的动作执行口 {@code AiActionService::executePending}
 * 会把网络层 payload 拉进来，而单测 classpath 上没有 Minecraft，所以这里用一个等价的小执行器
 * （照 args 调 {@code sim.orderArmy} / {@code sim.setCityPolicy}）代替。动作参数与执行口的接线
 * 由 GameTest 覆盖。</p>
 */
class PendingOrdersTest {

    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-0000000000a1");

    /** 与 {@code AiActionService} 里的常量同一个字面量（那边是编译期常量，运行时不需加载）。 */
    private static final String KIND_ORDER_ARMY = "order_army";
    private static final String KIND_SET_CITY_POLICY = "set_city_policy";

    private SandboxSim sim;
    private int mine;
    private int enemy;
    private int home;
    private int target;
    private int army;

    @BeforeEach
    void setUp() {
        PendingOrders.clear();
        sim = new SandboxSim(7L, 256);
        mine = sim.foundPolity("我方", 0xFF33AA33);
        enemy = sim.foundPolity("敌方", 0xFFAA3333);
        sim.setPlayerPolity(mine);
        sim.bindPlayerPolity(PLAYER.toString(), mine);
        home = sim.foundCityForce(mine, 20, 20, 590, "老家");
        target = sim.foundCityForce(enemy, 80, 80, 100, "北岭堡");
        army = sim.spawnArmy(home, 10);
    }

    // ---------------------------------------------------------------- G428

    @Test
    void onlyLatestUnexecutedOrderOfTheSamePlayerAndGameIsWithdrawn() {
        var args = List.of("defend", Integer.toString(home));
        schedule(KIND_SET_CITY_POLICY, args, new PendingOrders.Condition(20, 0), "守城甲", true);
        schedule(KIND_SET_CITY_POLICY, args, new PendingOrders.Condition(10, 0), "守城乙", true);
        assertFalse(PendingOrders.cancelLatest(sim, PLAYER, enemy).ok());
        assertFalse(PendingOrders.cancelLatest(new SandboxSim(7L, 256), PLAYER, mine).ok());
        assertFalse(PendingOrders.cancelLatest(sim, UUID.randomUUID(), mine).ok());
        assertEquals(2, PendingOrders.pendingCount(PLAYER));
        var result = PendingOrders.cancelLatest(sim, PLAYER, mine);
        assertTrue(result.ok() && result.message().contains("守城乙"));
        for (int i = 0; i < 10; i++) sim.tick();
        assertTrue(PendingOrders.tickDay(sim, this::execute).isEmpty());
        assertEquals(1, PendingOrders.pendingCount(PLAYER));
        assertTrue(PendingOrders.cancelLatest(sim, PLAYER, mine).message().contains("守城甲"));
        assertFalse(PendingOrders.cancelLatest(sim, PLAYER, mine).ok());
    }

    @Test
    void dayConditionWaitsUntilDay30() {
        sim.setStance(mine, enemy, Stance.WAR);
        String reply = schedule(KIND_ORDER_ARMY, List.of(Integer.toString(army), Integer.toString(target)),
                new PendingOrders.Condition(30, 0), "出兵打「北岭堡」", false);
        assertTrue(reply.startsWith("已记下：第 30 天时出兵打「北岭堡」"), reply);
        assertEquals(1, PendingOrders.pendingCount(PLAYER));
        assertEquals(0, sim.army(army).targetCityId, "记下不等于立刻下令");

        // 下单当天日结不判
        assertEquals(0, PendingOrders.tickDay(sim, this::execute).size());
        assertEquals(0, sim.army(army).targetCityId);

        for (int d = 1; d <= 29; d++) {
            tickPinned(590);
            assertEquals(d, sim.day());
            assertEquals(0, sim.army(army).targetCityId, "第 " + d + " 天不该出兵");
            assertEquals(1, PendingOrders.pendingCount(PLAYER), "条件没到不该出队");
        }

        tickPinned(590);
        assertEquals(30, sim.day(), "应在第 30 天日结执行");
        assertEquals(target, sim.army(army).targetCityId, "第 30 天要出兵");
        assertTrue(sim.army(army).marching);
        assertEquals(0, PendingOrders.pendingCount(PLAYER), "执行后要出队");
    }

    // ---------------------------------------------------------------- G429

    @Test
    void troopConditionWaitsForSixtyThenFires() {
        schedule(KIND_SET_CITY_POLICY, List.of("muster", Integer.toString(home)),
                new PendingOrders.Condition(0, 60), "把 #1 改成征兵", true);
        assertEquals(CityPolicy.EXPAND, sim.city(home).policy, "记下不等于立刻改");
        assertEquals(1, PendingOrders.pendingCount(PLAYER));

        for (int d = 1; d <= 10; d++) {
            tickPinned(690);
            assertTrue(sim.city(home).troops < 60, "第 " + d + " 天兵还不够 60");
            assertEquals(CityPolicy.EXPAND, sim.city(home).policy, "兵没到 60 不该动");
            assertEquals(1, PendingOrders.pendingCount(PLAYER));
        }

        tickPinned(700);
        assertEquals(CityPolicy.MUSTER, sim.city(home).policy, "兵到 60 当天要执行");
        assertEquals(0, PendingOrders.pendingCount(PLAYER));
    }

    @Test
    void troopConditionExpiresAfterSixtyDays() {
        schedule(KIND_SET_CITY_POLICY, List.of("muster", Integer.toString(home)),
                new PendingOrders.Condition(0, 60), "把 #1 改成征兵", true);

        List<PendingOrders.Notice> last = new ArrayList<>();
        for (int d = 1; d <= 60; d++) {
            last = tickPinned(590);
        }

        assertEquals(60, sim.day());
        assertTrue(sim.city(home).troops < 60);
        assertEquals(CityPolicy.EXPAND, sim.city(home).policy, "过期也不能动手");
        assertEquals(0, PendingOrders.pendingCount(PLAYER), "过期要出队");
        assertTrue(last.stream().anyMatch(n -> n.message().contains("等了 60 天")
                        && n.message().contains("作废")),
                "过期要说明一句，实际：" + last);
    }

    // ---------------------------------------------------------------- G430

    @Test
    void capturedCityDropsTheOrderWithoutExecuting() {
        schedule(KIND_SET_CITY_POLICY, List.of("muster", Integer.toString(home)),
                new PendingOrders.Condition(10, 0), "把 #1 改成征兵", true);
        tickPinned(590);
        assertEquals(1, PendingOrders.pendingCount(PLAYER));

        sim.city(home).polityId = enemy;
        List<PendingOrders.Notice> notices = tickPinned(590);

        assertEquals(0, PendingOrders.pendingCount(PLAYER), "城易主要丢弃");
        assertEquals(CityPolicy.EXPAND, sim.city(home).policy, "丢弃了就不能再执行");
        assertTrue(notices.stream().anyMatch(n -> n.message().contains("作废")
                        && n.message().contains("不是你的了")),
                "要说明城不是自己的了，实际：" + notices);
    }

    @Test
    void destroyedCityDropsTheOrderWithoutExecuting() {
        var stateWithoutCity = sim.currentState();
        int outpost = sim.foundCityForce(mine, 180, 20, 100, "前哨");
        schedule(KIND_SET_CITY_POLICY, List.of("muster", Integer.toString(outpost)),
                new PendingOrders.Condition(10, 0), "把前哨改成征兵", true);

        sim.restoreState(stateWithoutCity);
        assertNull(sim.city(outpost));
        assertEquals(mine, sim.playerPolityId(PLAYER.toString()));
        List<PendingOrders.Notice> notices = PendingOrders.tickDay(sim,
                (ctl, order) -> fail("目标城已销毁，不可执行待办"));

        assertEquals(0, PendingOrders.pendingCount(PLAYER), "城没了要丢弃");
        assertTrue(notices.stream().anyMatch(n -> n.message().contains("作废")
                        && n.message().contains("不在了")),
                "要说明城不在了，实际：" + notices);
    }

    @Test
    void settlementIsDroppedWhenPlayerChangesKingdom() {
        schedule(AiActionService.KIND_SETTLE, List.of("180", "20"),
                new PendingOrders.Condition(10, 0), "派开拓队", false);

        sim.bindPlayerPolity(PLAYER.toString(), enemy);
        List<PendingOrders.Notice> notices = PendingOrders.tickDay(sim,
                (ctl, order) -> fail("玩家已经换了王国，不可执行原王国的开拓令"));

        assertEquals(0, PendingOrders.pendingCount(PLAYER));
        assertTrue(notices.getFirst().message().contains("不再指挥这个王国"), notices.toString());
    }

    @Test
    void reloadedOrderKeepsOriginalDateAndDoesNotRetargetACapturedCity() {
        schedule(KIND_ORDER_ARMY, List.of(Integer.toString(army), Integer.toString(target)),
                new PendingOrders.Condition(3, 0), "攻北岭堡", false);
        tickPinned(590);
        byte[] bytes = AdvisorSave.encode(sim);
        AdvisorSave.restore(sim, bytes);
        assertEquals(1, PendingOrders.pendingCount(PLAYER));
        assertTrue(tickPinned(590).isEmpty());
        assertEquals(0, sim.army(army).targetCityId);
        bytes = AdvisorSave.encode(sim);
        sim.city(target).polityId = sim.foundPolity("旁国", 0xFF884422);
        AdvisorSave.restore(sim, bytes);
        assertTrue(tickPinned(590).getFirst().message().contains("作废"));
        assertEquals(0, PendingOrders.pendingCount(PLAYER));
        assertEquals(0, sim.army(army).targetCityId);
    }

    // ---------------------------------------------------------------- 参数与文案

    @Test
    void conditionTailRoundTripsAndRejectsGarbage() {
        assertEquals("when:30:60", PendingOrders.encodeCondition(30, 60));
        assertEquals("", PendingOrders.encodeCondition(0, 0), "两个都 0 就不该往参数里塞尾巴");

        PendingOrders.Condition parsed = PendingOrders.peekCondition(List.of("1", "2", "when:30:60"));
        assertNotNull(parsed);
        assertEquals(30, parsed.whenDay());
        assertEquals(60, parsed.whenTroops());
        assertEquals(List.of("1", "2"), PendingOrders.argsWithoutCondition(List.of("1", "2", "when:30:60")));

        assertTrue(PendingOrders.peekCondition(List.of("1", "2")) == null, "没有尾巴就是没条件");
        IllegalArgumentException bad = org.junit.jupiter.api.Assertions.assertThrows(
                IllegalArgumentException.class, () -> PendingOrders.peekCondition(List.of("when:x:60")));
        assertTrue(bad.getMessage().contains("when_day"), bad.getMessage());
    }

    @Test
    void combinedConditionReadsLikeAHumanSentence() {
        String reply = schedule(KIND_ORDER_ARMY, List.of(Integer.toString(army), Integer.toString(target)),
                new PendingOrders.Condition(30, 60), "出兵打「北岭堡」", false);
        assertEquals("已记下：第 30 天且城里兵≥60 时出兵打「北岭堡」。早于条件不会动。", reply);
    }

    @Test
    void troopOnlyConditionReadsLikeAHumanSentence() {
        String reply = schedule(KIND_SET_CITY_POLICY, List.of("muster", Integer.toString(home)),
                new PendingOrders.Condition(0, 60), "把 #1 改成征兵", true);
        assertEquals("已记下：城里兵≥60 时把 #1 改成征兵。早于条件不会动。", reply);
    }

    // ---------------------------------------------------------------- 脚手架

    private String schedule(String kind, List<String> args, PendingOrders.Condition condition, String label,
            boolean everyCity) {
        return PendingOrders.schedule(sim, PLAYER, mine, kind, args, condition, label, everyCity);
    }

    /** 推一天；推之前把人口钉回去，免得人口增长把驻军带过门槛。 */
    private List<PendingOrders.Notice> tickPinned(int population) {
        if (sim.city(home) != null) {
            sim.city(home).population = population;
        }
        sim.tick();
        return PendingOrders.tickDay(sim, this::execute);
    }

    /** 等价于 {@code AiActionService.executePending}：照参数调模拟核心并回一句。 */
    private PendingOrders.Outcome execute(SimControl targetSim, PendingOrders.Order order) {
        if (KIND_ORDER_ARMY.equals(order.kind())) {
            targetSim.orderArmy(Integer.parseInt(order.args().get(0)), Integer.parseInt(order.args().get(1)));
            return PendingOrders.Outcome.ok("军队 #" + order.args().get(0) + " 改去城 #" + order.args().get(1));
        }
        if (KIND_SET_CITY_POLICY.equals(order.kind())) {
            CityPolicy policy = CityPolicy.fromId(order.args().get(0));
            for (int i = 1; i < order.args().size(); i++) {
                targetSim.setCityPolicy(Integer.parseInt(order.args().get(i)), policy);
            }
            return PendingOrders.Outcome.ok("改好城策了");
        }
        assertFalse(true, "测试不该出现别的动作：" + order.kind());
        return PendingOrders.Outcome.fail("不认识");
    }
}
