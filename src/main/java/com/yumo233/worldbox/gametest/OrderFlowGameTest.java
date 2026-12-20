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
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.net.SimSnapshot;
import com.yumo233.worldbox.order.Aim;
import com.yumo233.worldbox.order.Intent;
import com.yumo233.worldbox.order.LlmPort;
import com.yumo233.worldbox.order.EmperorCommand;
import com.yumo233.worldbox.order.Order;
import com.yumo233.worldbox.order.OrderInterpreter;
import com.yumo233.worldbox.order.OrderOutcome;
import com.yumo233.worldbox.order.Target;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/**
 * 一句话下令走通全链路（Item 373 Phase 1 活 C）：真实沙盘快照 + 脚本化 {@link LlmPort} 替身（不联网、
 * 不打真模型）→ {@link OrderInterpreter} → 真 {@link AdvisorTools.Backend}（落 {@link AiActionService} 同一条
 * 服务端通道）→ 真 {@code SimControl} 世界真被改。
 *
 * <p>不碰 {@link SimHost} 之外的服务器资源：跟 {@code AdvisorActionGameTest} 一样用定死 seed/尺寸的
 * detached 沙盘，独占一个 batch。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class OrderFlowGameTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    /** 带条件的令认玩家身份（PendingOrders 按 UUID 分组），用例里固定一个。 */
    private static final UUID PLAYER = UUID.fromString("00000000-0000-0000-0000-000000000373");

    /** 剧本化模型：给一句话就回一条写死的意图，记下收到的原话与局势；润色缺席（返回 null）。 */
    static final class ScriptedLlm implements LlmPort {
        Intent intent;
        boolean explode;
        final List<String> said = new ArrayList<>();
        final List<String> contexts = new ArrayList<>();
        int polishCalls;

        ScriptedLlm(Intent intent) {
            this.intent = intent;
        }

        @Override
        public Intent parseOrder(String text, String context) {
            said.add(text);
            contexts.add(context);
            if (explode) {
                throw new IllegalStateException("模型挂了");
            }
            return intent;
        }

        @Override
        public String polish(String text) {
            polishCalls++;
            return null; // 润色缺席 → 编排层必须原样保留自己的话
        }
    }

    /** 真后端：把令按客户端那条路编码成 {@link AiActionPayload}，交给服务端同一个入口。 */
    static final class SimBackend implements AdvisorTools.Backend {
        private final SimControl sim;
        private final int selfPolityId;
        private final UUID player;
        private final AtomicInteger seq = new AtomicInteger(1);
        final List<String> calls = new ArrayList<>();

        SimBackend(SimControl sim, int selfPolityId, UUID player) {
            this.sim = sim;
            this.selfPolityId = selfPolityId;
            this.player = player;
        }

        private AdvisorTools.Result send(String kind, List<String> args) {
            calls.add(kind + " " + String.join(" ", args));
            AiActionResultPayload result = AiActionService.apply(sim, selfPolityId, player,
                    new AiActionPayload(seq.getAndIncrement(), kind, args));
            return result.ok() ? AdvisorTools.Result.ok(result.message()) : AdvisorTools.Result.fail(result.message());
        }

        @Override
        public String worldSummary() {
            return "家底";
        }

        @Override
        public String worldOverview() {
            return "世界总览";
        }

        @Override
        public String politySummary(int polityId) {
            return "国家 #" + polityId;
        }

        @Override
        public AdvisorTools.Result setCityPolicy(List<Integer> cityIds, CityPolicy policy, int whenDay,
                int whenTroops, boolean confirmed) {
            List<String> args = new ArrayList<>(cityIds.size() + 2);
            args.add(policy.id());
            for (Integer id : cityIds) {
                args.add(Integer.toString(id));
            }
            String condition = PendingOrders.encodeCondition(whenDay, whenTroops);
            if (!condition.isEmpty()) {
                args.add(condition);
            }
            return gated(AiActionService.KIND_SET_CITY_POLICY, args, confirmed);
        }

        @Override
        public AdvisorTools.Result orderArmy(int armyId, int targetCityId, int whenDay, int whenTroops,
                boolean confirmed) {
            List<String> args = new ArrayList<>(3);
            args.add(Integer.toString(armyId));
            args.add(Integer.toString(Math.max(0, targetCityId)));
            String condition = PendingOrders.encodeCondition(whenDay, whenTroops);
            if (!condition.isEmpty()) {
                args.add(condition);
            }
            return gated(AiActionService.KIND_ORDER_ARMY, args, confirmed);
        }

        /** 仿生产后端：玩家没点头只记下并回预览、不动世界；点了头才带 confirmed 真发。 */
        private AdvisorTools.Result gated(String kind, List<String> args, boolean confirmed) {
            if (!confirmed) {
                calls.add(kind + " " + String.join(" ", args));
                return AdvisorTools.Result.ok("已记下，等玩家点头");
            }
            List<String> withMark = new ArrayList<>(args);
            withMark.add(AiActionService.CONFIRMED);
            return send(kind, withMark);
        }

        @Override
        public AdvisorTools.Result sendMail(int toPolityId, AdvisorMailKind kind, String text, boolean confirmed) {
            List<String> args = new ArrayList<>(List.of(Integer.toString(toPolityId), kind.kind(), text));
            if (confirmed) {
                args.add(AiActionService.CONFIRMED);
            }
            return send(AiActionService.KIND_SEND_MAIL, args);
        }

        @Override
        public String mailboxText() {
            return "没有信";
        }

        @Override
        public String allianceText() {
            return "没有联盟";
        }

        @Override
        public AdvisorTools.Result draftMail(long mailId, String option, AdvisorMailKind counterKind, String text) {
            return AdvisorTools.Result.fail("这个用例不测回信");
        }
    }

    // ------------------------------------------------------------ 活 C 主用例

    /**
     * 「我要打下东南那个城」→ 定位到东南那座敌城 → order_army 真的发出去、真在行军；
     * 同在东北的另一座敌城不许被误打。
     */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "orderflow")
    public static void one_sentence_attack_reaches_the_southeast_city(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        int home = sim.foundCityForce(me, 60, 60, 100, "王城");
        int northeast = sim.foundCityForce(enemy, 140, 40, 100, "北边那座");
        int southeast = sim.foundCityForce(enemy, 140, 140, 100, "东城");
        // 新落的城没兵没墙；这里给东南那座一点守军和 2 级墙（要 140 兵才稳），王城放 400 兵可抽
        sim.city(southeast).troops = 120;
        sim.city(southeast).walls = 2;
        sim.city(home).troops = 400;
        int army = sim.spawnArmy(home, 400);

        SimSnapshot snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0,
                true, true, true, true);
        ScriptedLlm llm = new ScriptedLlm(new Intent(Intent.Action.ATTACK, "", "东南", "", 0, 0));
        SimBackend backend = new SimBackend(sim, me, PLAYER);
        OrderInterpreter interpreter = new OrderInterpreter(llm, backend);

        OrderOutcome outcome = interpreter.handle(snapshot, me, "我要打下东南那个城", Aim.none());

        check(llm.said.equals(List.of("我要打下东南那个城")),
                "编排层要把玩家原话原封不动交给模型，实际 " + llm.said);
        check(!llm.contexts.isEmpty() && llm.contexts.get(0).contains("王城")
                        && llm.contexts.get(0).contains("共 3 座城"),
                "给模型的局势里要有自己的城和世界规模，实际 " + llm.contexts);
        check(outcome.status() == OrderOutcome.Status.NEED_CONFIRM,
                "调兵是大动作，该先等玩家点头（NEED_CONFIRM），实际 " + outcome.status() + " / " + outcome.message());
        check(outcome.target() instanceof Target.City city && city.cityId() == southeast,
                "要定位到东南的「东城」(#" + southeast + ")，实际 " + outcome.target());
        check(outcome.orders().size() == 1 && outcome.orders().get(0).action() == Order.Action.ORDER_ARMY,
                "落下来的令该是一条 order_army，实际 " + outcome.orders());
        check(outcome.actionLines().size() == 1 && outcome.actionLines().get(0).startsWith("order_army"),
                "复盘行该是 order_army，实际 " + outcome.actionLines());
        check(outcome.message().contains("东城"), "给玩家的人话要点名打哪座城，实际 " + outcome.message());
        check(outcome.message().contains("东城") && !outcome.message().contains("北边那座"),
                "人话里不许把东北那座也算上，实际 " + outcome.message());
        check(outcome.message().contains("还没真的动兵"),
                "人话要讲清还没执行、等玩家点头，实际 " + outcome.message());

        // 没点头之前：命令只是被记下，世界一点没动
        check(backend.calls.size() == 1 && backend.calls.get(0).startsWith("order_army "),
                "后端该只记下一条 order_army，实际 " + backend.calls);
        check(!backend.calls.get(0).contains(AiActionService.CONFIRMED),
                "没点头前记下的命令不该带 confirmed，实际 " + backend.calls);
        check(sim.army(army).targetCityId == 0 && !sim.army(army).marching,
                "玩家没点头之前不许动兵，实际目标 #" + sim.army(army).targetCityId);

        // 玩家点头：按记下的命令原样重放（带 confirmed），世界这才真被改
        for (EmperorCommand cmd : outcome.commands()) {
            AdvisorTools.Result r = cmd.confirmed().run(backend);
            check(r.ok(), "确认后重放该成功，实际 " + r.message());
        }
        check(backend.calls.size() == 2 && backend.calls.get(1).startsWith("order_army "),
                "确认后该再收到一条 order_army，实际 " + backend.calls);
        check(backend.calls.get(1).contains(AiActionService.CONFIRMED),
                "确认后的命令该带 confirmed，实际 " + backend.calls);
        check(sim.army(army).targetCityId == southeast,
                "军队目标该是 #" + southeast + "，实际 #" + sim.army(army).targetCityId);
        check(sim.army(army).marching, "下完令军队该在行军");
        check(northeast != southeast, "用例前提：两座敌城要是不同的城");
        // 城策 / 外交一点没被动
        check(sim.city(home).policy == CityPolicy.DEFAULT,
                "兵够时不该动自己城的城策，实际 " + sim.city(home).policy);

        pass("one_sentence_attack_reaches_the_southeast_city");
        helper.succeed();
    }

    /**
     * 模型不可用（抛异常 / 返回 unknown）必须安全：不崩、不吞原话（原话照样交给模型）、世界不被改。
     */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "orderflow-safe")
    public static void model_down_is_safe_and_leaves_world_alone(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        int home = sim.foundCityForce(me, 60, 60, 100, "王城");
        int target = sim.foundCityForce(enemy, 140, 140, 100, "东城");
        sim.city(home).troops = 400;
        int army = sim.spawnArmy(home, 400);

        SimSnapshot snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0,
                true, true, true, true);

        // ① 模型直接炸
        ScriptedLlm exploding = new ScriptedLlm(new Intent(Intent.Action.ATTACK, "", "东南", "", 0, 0));
        exploding.explode = true;
        SimBackend backend = new SimBackend(sim, me, PLAYER);
        OrderOutcome broke = new OrderInterpreter(exploding, backend)
                .handle(snapshot, me, "我要打下东南那个城", Aim.none());
        check(broke.status() == OrderOutcome.Status.UNPARSED,
                "模型挂了该回 UNPARSED（安全回落），实际 " + broke.status());
        check(broke.message() != null && !broke.message().isBlank(), "模型挂了也要给玩家一句人话");
        check(exploding.said.equals(List.of("我要打下东南那个城")),
                "原话不能被吞：模型挂之前也该收到玩家原话，实际 " + exploding.said);
        check(backend.calls.isEmpty(), "模型挂了不许动世界，实际 " + backend.calls);
        check(sim.army(army).targetCityId == 0 && !sim.army(army).marching, "军队不该被调动");

        // ② 模型没听懂（unknown）
        ScriptedLlm confused = new ScriptedLlm(Intent.unknown());
        OrderOutcome unclear = new OrderInterpreter(confused, backend)
                .handle(snapshot, me, "……", Aim.none());
        check(unclear.status() == OrderOutcome.Status.UNPARSED,
                "没听懂该回 UNPARSED，实际 " + unclear.status());
        check(backend.calls.isEmpty(), "没听懂不许动世界，实际 " + backend.calls);
        check(sim.army(army).targetCityId == 0, "军队还是不该被调动");
        check(sim.city(target).polityId == enemy, "敌城还在敌国手里");

        pass("model_down_is_safe_and_leaves_world_alone");
        helper.succeed();
    }

    /**
     * 点名打北边那座时，不许因为「最近 / 方位」串到东北去：文字定位按名字来。
     */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "orderflow-name")
    public static void named_city_wins_over_neighbour(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        int home = sim.foundCityForce(me, 60, 60, 100, "王城");
        int north = sim.foundCityForce(enemy, 120, 40, 100, "北关");
        int south = sim.foundCityForce(enemy, 140, 140, 100, "南漠");
        sim.city(south).troops = 60;
        sim.city(home).troops = 400;
        int army = sim.spawnArmy(home, 400);

        SimSnapshot snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0,
                true, true, true, true);
        ScriptedLlm llm = new ScriptedLlm(new Intent(Intent.Action.ATTACK, "南漠", "", "", 0, 0));
        SimBackend backend = new SimBackend(sim, me, PLAYER);
        OrderOutcome outcome = new OrderInterpreter(llm, backend)
                .handle(snapshot, me, "打南漠", Aim.none());

        check(outcome.status() == OrderOutcome.Status.NEED_CONFIRM,
                "调兵是大动作，该先等玩家点头，实际 " + outcome.status() + " / " + outcome.message());
        check(outcome.target() instanceof Target.City city && city.cityId() == south,
                "该打点名的「南漠」(#" + south + ")，实际 " + outcome.target());
        for (EmperorCommand cmd : outcome.commands()) {
            AdvisorTools.Result r = cmd.confirmed().run(backend);
            check(r.ok(), "确认后重放该成功，实际 " + r.message());
        }
        check(sim.army(army).targetCityId == south,
                "军队该去打 #" + south + "，实际 #" + sim.army(army).targetCityId);
        check(sim.army(army).targetCityId != north, "不该串到「北关」去");

        pass("named_city_wins_over_neighbour");
        helper.succeed();
    }

    /**
     * 带条件的攻占据（「等兵攒到 200 再打」）→ 不立刻动兵，真记进 {@link PendingOrders}（挂在玩家名下）。
     */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "orderflow-pending")
    public static void conditional_attack_waits_in_pending_orders(GameTestHelper helper) {
        PendingOrders.clear();
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        int home = sim.foundCityForce(me, 60, 60, 100, "王城");
        int target = sim.foundCityForce(enemy, 140, 140, 100, "东城");
        sim.city(target).troops = 60;
        sim.city(home).troops = 400;
        int army = sim.spawnArmy(home, 400);

        SimSnapshot snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0,
                true, true, true, true);
        ScriptedLlm llm = new ScriptedLlm(new Intent(Intent.Action.ATTACK, "", "东南", "", 0, 200));
        SimBackend backend = new SimBackend(sim, me, PLAYER);
        OrderOutcome outcome = new OrderInterpreter(llm, backend)
                .handle(snapshot, me, "等兵攒到 200 再打下东南那个城", Aim.none());

        check(outcome.status() == OrderOutcome.Status.NEED_CONFIRM,
                "带条件的调兵同样要玩家点头，实际 " + outcome.status() + " / " + outcome.message());
        check(outcome.target() instanceof Target.City city && city.cityId() == target,
                "仍要定位到东南那座城，实际 " + outcome.target());
        String tail = PendingOrders.encodeCondition(0, 200);
        check(backend.calls.equals(List.of("order_army " + army + " " + target + " " + tail)),
                "没点头前只该记下带条件尾巴的一条 order_army，实际 " + backend.calls);
        check(PendingOrders.pendingCount(PLAYER) == 0, "没点头前不该记进待办，实际 " + PendingOrders.pendingCount(PLAYER));
        check(sim.army(army).targetCityId == 0 && !sim.army(army).marching, "没点头前不许动兵");

        // 玩家点头：条件令照原样重放，这才真进 PendingOrders
        for (EmperorCommand cmd : outcome.commands()) {
            AdvisorTools.Result r = cmd.confirmed().run(backend);
            check(r.ok(), "确认后重放该成功，实际 " + r.message());
        }
        check(backend.calls.equals(List.of("order_army " + army + " " + target + " " + tail,
                        "order_army " + army + " " + target + " " + tail + " " + AiActionService.CONFIRMED)),
                "确认后该收到带 confirmed 的同一条令，实际 " + backend.calls);
        check(PendingOrders.pendingCount(PLAYER) == 1,
                "命令该真记进 PendingOrders，实际 " + PendingOrders.pendingCount(PLAYER));
        check(sim.army(army).targetCityId == 0 && !sim.army(army).marching, "带条件的令现在不许动兵");
        PendingOrders.clear();
        pass("conditional_attack_waits_in_pending_orders");
        helper.succeed();
    }

    /**
     * Item 495：「把城策都改成征兵」→ 改城策同属大动作：先给预览等点头（NEED_CONFIRM），
     * 没点头前城策一点没动；点头后重放才真改。
     */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "orderflow-policy")
    public static void city_policy_waits_for_the_player(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int home = sim.foundCityForce(me, 60, 60, 100, "王城");
        sim.city(home).policy = CityPolicy.EXPAND;

        SimSnapshot snapshot = SimSnapshot.from(sim.snapshot(), SimSnapshot.SELECT_NONE, 0,
                true, true, true, true);
        ScriptedLlm llm = new ScriptedLlm(new Intent(Intent.Action.MUSTER, "", "", "", 0, 0));
        SimBackend backend = new SimBackend(sim, me, PLAYER);
        OrderOutcome outcome = new OrderInterpreter(llm, backend)
                .handle(snapshot, me, "把城策都改成征兵", Aim.none());

        check(outcome.status() == OrderOutcome.Status.NEED_CONFIRM,
                "改城策是大动作，该先等玩家点头，实际 " + outcome.status() + " / " + outcome.message());
        check(outcome.message().contains("征兵") && outcome.message().contains("还没真的改"),
                "人话要点清改的是什么、还没改，实际 " + outcome.message());
        check(backend.calls.size() == 1 && backend.calls.get(0).startsWith("set_city_policy "),
                "没点头前只该记下一条 set_city_policy，实际 " + backend.calls);
        check(!backend.calls.get(0).contains(AiActionService.CONFIRMED),
                "没点头前记下的命令不该带 confirmed，实际 " + backend.calls);
        check(sim.city(home).policy == CityPolicy.EXPAND,
                "没点头前城策不该被改，实际 " + sim.city(home).policy);

        for (EmperorCommand cmd : outcome.commands()) {
            AdvisorTools.Result r = cmd.confirmed().run(backend);
            check(r.ok(), "确认后重放该成功，实际 " + r.message());
        }
        check(sim.city(home).policy == CityPolicy.MUSTER,
                "点头后城策该改成征兵，实际 " + sim.city(home).policy);

        pass("city_policy_waits_for_the_player");
        helper.succeed();
    }

    // ------------------------------------------------------------ 脚手架

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void pass(String name) {
        System.out.println("[order] " + name + " ok");
    }
}