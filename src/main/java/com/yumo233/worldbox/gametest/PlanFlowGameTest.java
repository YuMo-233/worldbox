package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AdvisorTools;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.advisor.PendingOrders;
import com.yumo233.worldbox.advisor.Plans;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.order.PlanGate;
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
 * 长线多步计划走真 sim：一句「把这片地发展起来」→ 圈框 → 派开拓队 → 抵达建城后设城策；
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
        sim.setSettleMinDistance(60);
        sim.setMarchSpeed(4);
        int home = sim.foundCityForce(me, 128, 128, 300, "王城");
        int before = sim.cities().size();

        SimSnapshot snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0,
                true, true, true, true);
        OrderFlowGameTest.ScriptedLlm llm = new OrderFlowGameTest.ScriptedLlm(Intent.develop());
        var requests = new ArrayList<PlanGate.PlanRequest>();
        var backend = new OrderFlowGameTest.SimBackend(sim, me, PLAYER);
        var interpreter = new OrderInterpreter(llm, backend, requests::add);

        OrderOutcome outcome = interpreter.handle(snapshot, me, "把这片地发展起来", Aim.box(204, 128, 208, 128));
        check(outcome.status() == OrderOutcome.Status.NEED_CONFIRM && requests.size() == 1,
                "发展计划应先让玩家确认，实际 " + outcome.status() + " / " + outcome.message());
        var card = requests.getFirst();
        check(card.commands().size() == 1 && card.steps().size() == 2, "一张卡应展示开拓与城策两步");
        var cmd = card.commands().getFirst();
        check(AiActionService.KIND_PLAN.equals(cmd.kind()), "按天推进的步骤应作为一个计划提交");
        var preview = Plans.decodePayload(cmd.args());
        check(preview.steps().stream().map(Plans.Step::label).toList().equals(card.steps()), "预览要与待办步骤一致");
        var unconfirmed = AiActionService.apply(sim, me, PLAYER, new AiActionPayload(1, cmd.kind(), cmd.args()));
        check(!unconfirmed.ok() && unconfirmed.message().contains("确认") && Plans.pendingCount(PLAYER) == 0
                && sim.armies().isEmpty() && lastEvent(sim, SimEventKind.PLAN_STARTED) == null,
                "未确认的计划不应登记或派遣");
        var args = new ArrayList<>(cmd.args());
        args.add(AiActionService.CONFIRMED);
        var accepted = AiActionService.apply(sim, me, PLAYER, new AiActionPayload(2, cmd.kind(), args));
        check(accepted.ok(), accepted.message());
        check(Plans.pendingCount(PLAYER) == 1, "计划要真记进 Plans，实际 " + Plans.pendingCount(PLAYER));
        SimEvent started = lastEvent(sim, SimEventKind.PLAN_STARTED);
        check(started != null, "计划开始要进史官事件日志");
        check(started != null && SimEvent.KEY_PLAN_STARTED.equals(started.messageKey()),
                "计划开始事件文案键不对：" + (started == null ? null : started.messageKey()));
        check(started != null && started.params().length >= 2
                && Integer.valueOf(preview.steps().size()).equals(started.params()[1]),
                "计划开始事件要带标题和总步数");
        int steps = preview.steps().size();
        check(steps >= 2 && steps <= 4, "长线计划步数要在 2–4 步，实际 " + steps);
        check(preview.steps().get(0).kind().equals(AdvisorTools.SETTLE), "第 1 步该是建城");
        check(preview.steps().get(1).kind().equals(AdvisorTools.SET_CITY_POLICY), "第 2 步该给新城设扩张");

        // 下一天才派队，队伍安全抵达后才建城。
        check(sim.cities().size() == before, "记计划当天不该立刻多城");
        String day1 = tick(sim);
        check(sim.cities().size() == before, "派队当天城数不变");
        check(sim.armies().stream().anyMatch(army -> army.settling && army.homeCityId == home), "须有真实开拓队");
        check(day1.contains("第 1/" + steps + " 步") && day1.contains("已派遣"), "第 1 步要先回派遣：" + day1);
        check(Plans.pendingCount(PLAYER) == 1, "还剩步数时计划要继续挂着");
        check(tick(sim).isEmpty(), "开拓队在路上时后续步骤须等待");

        String last = "";
        for (int d = 0; d < 32 && Plans.pendingCount(PLAYER) > 0; d++) {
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
}
