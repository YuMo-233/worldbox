package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicInteger;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AdvisorMailKind;
import com.yumo233.worldbox.advisor.AdvisorTools;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.advisor.PendingOrders;
import com.yumo233.worldbox.advisor.Plans;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.order.Aim;
import com.yumo233.worldbox.order.Intent;
import com.yumo233.worldbox.order.OrderInterpreter;
import com.yumo233.worldbox.order.OrderOutcome;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimAchievement;
import com.yumo233.worldbox.sim.SimEvent;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 长线多步计划走真 sim：一句「把这片地发展起来」→ 圈框 → 2–4 步计划 → 每天一步真建城/真设城策；
 * 另验叫停（剩下不办）与撤销（已改城策改回原样）。独占 batch，不碰服务器资源。
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class PlanFlowGameTest {

    private static final long SEED = 20261207L;
    private static final int SIZE = 256;
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000374");

    @GameTest(template = "empty", timeoutTicks = 400, batch = "planflow")
    public static void develop_area_settles_and_expands_over_days(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        Plans.clear();
        PendingOrders.clear();
        int me = sim.foundPolity("我", 0xFFFF6600);
        sim.setPlayerPolity(me);
        sim.bindPlayerPolity(PLAYER.toString(), me);
        int home = sim.foundCityForce(me, 30, 30, 300, "王城");
        int before = sim.cities().size();

        SimSnapshot snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0,
                true, true, true, true);
        OrderFlowGameTest.ScriptedLlm llm = new OrderFlowGameTest.ScriptedLlm(Intent.develop());
        PlanBackend backend = new PlanBackend(sim, me, PLAYER);
        OrderInterpreter interpreter = new OrderInterpreter(llm, backend);

        OrderOutcome outcome = interpreter.handle(snapshot, me, "把这片地发展起来", Aim.box(100, 100, 250, 250));
        check(outcome.status() == OrderOutcome.Status.PENDING,
                "一句发展应该记成待办长线计划（PENDING），实际 " + outcome.status() + " / " + outcome.message());
        check(outcome.message().contains("步"), "回话要说清拆成了几步：" + outcome.message());
        check(Plans.pendingCount(PLAYER) == 1, "计划要真记进 Plans，实际 " + Plans.pendingCount(PLAYER));
        SimEvent started = lastEvent(sim, SimEventKind.PLAN_STARTED);
        check(started != null, "计划开始要进史官事件日志");
        check(started != null && SimEvent.KEY_PLAN_STARTED.equals(started.messageKey()),
                "计划开始事件文案键不对：" + (started == null ? null : started.messageKey()));
        check(started != null && started.params().length >= 2
                && Integer.valueOf(stepsFor(backend)).equals(started.params()[1]),
                "计划开始事件要带标题和总步数");
        int steps = backend.lastSteps.size();
        check(steps >= 2 && steps <= 4, "长线计划步数要在 2–4 步，实际 " + steps);
        check(backend.lastSteps.get(0).kind().equals(AdvisorTools.SETTLE), "第 1 步该是建城");
        check(backend.lastSteps.get(1).kind().equals(AdvisorTools.SET_CITY_POLICY), "第 2 步该给新城设扩张");

        // 记计划当天不抢跑：建城步要等下一个模拟日才办
        check(sim.cities().size() == before, "记计划当天不该立刻多城");
        String day1 = tick(sim);
        check(sim.cities().size() == before + 1, "第 1 步该真建出一座城，实际城数 " + sim.cities().size());
        check(day1.contains("第 1/" + steps + " 步") && day1.contains("办成"), "第 1 步要回执：" + day1);
        check(Plans.pendingCount(PLAYER) == 1, "还剩步数时计划要继续挂着");

        String last = "";
        for (int d = 2; d <= steps; d++) {
            last = tick(sim);
        }
        check(Plans.pendingCount(PLAYER) == 0, "全部办完计划该摘掉");
        check(last.contains("全部办完了"), "最后一步要告诉玩家全部办完：" + last);
        SimEvent completed = lastEvent(sim, SimEventKind.PLAN_COMPLETED);
        check(completed != null, "计划完成要进史官事件日志");
        check(completed != null && SimEvent.KEY_PLAN_COMPLETED.equals(completed.messageKey()),
                "计划完成事件文案键不对：" + (completed == null ? null : completed.messageKey()));
        check(sim.achievements().stream().anyMatch(a -> SimAchievement.PLAN_FINISHER.equals(a.id()) && a.unlocked()),
                "首个长线计划全部办完应解锁 plan_finisher");
        check(sim.cities().size() == before + steps / 2,
                "两步一城：最后该多 " + (steps / 2) + " 座城，实际 " + sim.cities().size());
        for (var city : sim.cities()) {
            if (city.id != home) {
                check(city.policy == CityPolicy.EXPAND, "新城要设成扩张，实际 " + city.policy);
            }
        }
        // 再推一天不该再动
        String after = tick(sim);
        check(after.isEmpty(), "计划办完后再推天不该有回执：" + after);
        Plans.clear();
        pass("develop_area_settles_and_expands_over_days");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, batch = "planflow")
    public static void interrupt_stops_remaining_and_undo_restores_policy(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        Plans.clear();
        PendingOrders.clear();
        int me = sim.foundPolity("我", 0xFF0066FF);
        sim.setPlayerPolity(me);
        sim.bindPlayerPolity(PLAYER.toString(), me);
        int home = sim.foundCityForce(me, 30, 30, 300, "王城");
        String homeId = Integer.toString(home);

        // 叫停：第 1 步把城策改成征兵；叫停后第 2 步（守城）不许再跑
        List<Plans.Step> two = List.of(
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("muster", homeId), "征兵"),
                new Plans.Step(AdvisorTools.SET_CITY_POLICY, List.of("defend", homeId), "守城"));
        check(Plans.start(sim, PLAYER, me, "两段", two).ok(), "计划要记上");
        tick(sim);
        check(sim.city(home).policy == CityPolicy.MUSTER, "第 1 步要真改成征兵，实际 " + sim.city(home).policy);
        String stopped = Plans.interrupt(PLAYER);
        check(stopped.contains("已叫停"), "叫停要回一句人话：" + stopped);
        check(Plans.pendingCount(PLAYER) == 0, "叫停后计划要摘掉");
        tick(sim);
        check(sim.city(home).policy == CityPolicy.MUSTER, "叫停后剩下的步不许再执行");

        // 撤销：再起一份计划，第 1 步改成征兵，撤销后要把城策改回原样（expand），剩下的步不跑
        sim.setCityPolicy(home, CityPolicy.DEFAULT);
        check(Plans.start(sim, PLAYER, me, "再两段", two).ok(), "第二份计划要记上");
        tick(sim);
        check(sim.city(home).policy == CityPolicy.MUSTER, "第 1 步要真改成征兵");
        String undone = Plans.undo(sim, PLAYER);
        check(undone.contains("改回原样"), "撤销要说明城策改回：" + undone);
        check(sim.city(home).policy == CityPolicy.DEFAULT, "撤销后城策要改回原样，实际 " + sim.city(home).policy);
        tick(sim);
        check(sim.city(home).policy == CityPolicy.DEFAULT, "撤销后剩下的步不许再执行");
        Plans.clear();
        pass("interrupt_stops_remaining_and_undo_restores_policy");
        helper.succeed();
    }

    /** Item 538：长线计划里的调兵步能真撤销 —— 把那支军队原样调回军令前的目标城，不装样子。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "planflow")
    public static void undo_recalls_army_to_previous_target(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        Plans.clear();
        PendingOrders.clear();
        int me = sim.foundPolity("我", 0xFFFF6600);
        sim.setPlayerPolity(me);
        sim.bindPlayerPolity(PLAYER.toString(), me);
        int home = sim.foundCityForce(me, 30, 30, 300, "王城");
        int enemy = sim.foundPolity("敌", 0xFF0066FF);
        int enemyCity = sim.foundCityForce(enemy, 200, 30, 300, "敌城");
        int army = sim.spawnArmy(home, 30);
        check(sim.army(army) != null, "spawnArmy 该给出军队");
        sim.orderArmy(army, enemyCity);
        check(sim.army(army).targetCityId == enemyCity,
                "军令前该指向敌城，实际 " + sim.army(army).targetCityId);

        List<Plans.Step> three = List.of(
                new Plans.Step(AiActionService.KIND_RENAME_CITY,
                        List.of(Integer.toString(home), "新王城"), "给王城改名（撤不回）"),
                new Plans.Step(AdvisorTools.ORDER_ARMY, List.of(Integer.toString(army), "0"), "原地驻守"),
                new Plans.Step(AdvisorTools.ORDER_ARMY,
                        List.of(Integer.toString(army), Integer.toString(enemyCity)), "再回敌城"));
        check(Plans.start(sim, PLAYER, me, "改名调兵三步", three).ok(), "计划要记上");
        String day1 = tick(sim);
        check(day1.contains("第 1/3 步"), "每一步都要带步数回执：" + day1);
        String day2 = tick(sim);
        check(day2.contains("第 2/3 步"), "每一步都要带步数回执：" + day2);
        check(sim.army(army).targetCityId == 0,
                "第 2 步该让军队原地驻守（目标 0），实际 " + sim.army(army).targetCityId);

        String undone = Plans.undo(sim, PLAYER);
        check(undone.contains("调回原地"), "撤销要说明把军队调回原地：" + undone);
        check(undone.contains("撤不回"), "撤不回的步要明说，不装样子：" + undone);
        check(sim.city(home).name.equals("新王城"),
                "撤不回的改名不许假回退，改名要留着：" + sim.city(home).name);
        check(sim.army(army).targetCityId == enemyCity,
                "撤销后该原样调回军令前的目标城（" + enemyCity + "），实际 " + sim.army(army).targetCityId);
        tick(sim);
        check(sim.army(army).targetCityId == enemyCity, "撤销后剩下的调兵步不许再执行");
        Plans.clear();
        pass("undo_recalls_army_to_previous_target");
        helper.succeed();
    }

    /** Item 403 Phase 5：圈地写进史官事件（坐标归一）并解锁 land_surveyor。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "planflow")
    public static void area_selection_records_event_and_unlocks_achievement(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.recordAreaSelection(120, 80, 40, 30);
        SimEvent area = lastEvent(sim, SimEventKind.AREA_SELECTED);
        check(area != null, "圈地要记一条 AREA_SELECTED 史官事件");
        check(area != null && SimEvent.KEY_AREA_SELECTED.equals(area.messageKey()),
                "圈地事件文案键不对：" + (area == null ? null : area.messageKey()));
        check(area != null && area.x() == 40 && area.z() == 30, "圈地事件坐标要归一");
        Object[] params = area == null ? new Object[0] : area.params();
        check(params.length == 4
                && Integer.valueOf(40).equals(params[0]) && Integer.valueOf(30).equals(params[1])
                && Integer.valueOf(120).equals(params[2]) && Integer.valueOf(80).equals(params[3]),
                "圈地事件参数应是归一后的 x0,z0,x1,z1");
        check(sim.achievements().stream().anyMatch(a -> SimAchievement.LAND_SURVEYOR.equals(a.id()) && a.unlocked()),
                "首次圈地应解锁 land_surveyor");
        pass("area_selection_records_event_and_unlocks_achievement");
        helper.succeed();
    }

    private static SimEvent lastEvent(SimControl sim, SimEventKind kind) {
        SimEvent found = null;
        for (SimEvent event : sim.recentEvents(80)) {
            if (event.kind() == kind) {
                found = event;
            }
        }
        return found;
    }

    private static int stepsFor(PlanBackend backend) {
        return backend.lastSteps.size();
    }

    private static String tick(SimControl sim) {
        sim.tick();
        StringBuilder sb = new StringBuilder();
        for (Plans.Notice notice : Plans.tickDay(sim, AiActionService::executePlanStep)) {
            if (sb.length() > 0) {
                sb.append('\n');
            }
            sb.append(notice.message());
        }
        return sb.toString();
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void pass(String name) {
        System.out.println("[plan] " + name + " ok");
    }

    /** 只实现长线计划需要的那条通道；其它工具在这个用例里不碰。 */
    private static final class PlanBackend implements AdvisorTools.Backend {
        private final SimControl sim;
        private final int me;
        private final UUID player;
        private final AtomicInteger seq = new AtomicInteger();
        List<Plans.Step> lastSteps = List.of();

        PlanBackend(SimControl sim, int me, UUID player) {
            this.sim = sim;
            this.me = me;
            this.player = player;
        }

        @Override
        public AdvisorTools.Result startPlan(String title, List<Plans.Step> steps) {
            lastSteps = List.copyOf(steps);
            AiActionResultPayload r = AiActionService.apply(sim, me, player,
                    new AiActionPayload(seq.getAndIncrement(), AiActionService.KIND_PLAN,
                            Plans.encodePayload(title, steps)));
            return new AdvisorTools.Result(r.ok(), r.message());
        }

        @Override public String worldSummary() { return ""; }
        @Override public String worldOverview() { return ""; }
        @Override public String politySummary(int polityId) { return ""; }
        @Override public String mailboxText() { return ""; }
        @Override public String allianceText() { return ""; }
        @Override public AdvisorTools.Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay, int whenTroops, boolean confirmed) { return AdvisorTools.Result.fail("不走这个口"); }
        @Override public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops, boolean confirmed) { return AdvisorTools.Result.fail("不走这个口"); }
        @Override public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) { return AdvisorTools.Result.fail("不走这个口"); }
        @Override public AdvisorTools.Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text) { return AdvisorTools.Result.fail("不走这个口"); }
    }
}