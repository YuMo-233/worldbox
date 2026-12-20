package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.advisor.Plans;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.GodTools;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.Stance;
import com.yumo233.worldbox.sim.SimHost;

/**
 * AI 参谋的服务端动作（工单 §4/§5，G253 ~ G255）。
 *
 * <p>这些用例<b>不碰 {@link com.yumo233.worldbox.sim.SimHost}</b>：直接 new 一台定死 seed 的
 * {@link SimControl}，把 {@link AiActionService#apply} / {@link AiActionService#handle} 当成
 * 「网络包进来之后那一半」来测。这样既不用真起沙盘维度，也不会跟别的 GameTest 抢模拟核心。</p>
 *
 * <p>每个用例独占一个 batch：{@code GameService} 的阶段是全局的，两条并发会互相把对方
 * 从 RUNNING 拧走。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class AdvisorActionGameTest {

    private static final long SEED = 20261206L;
    private static final int SIZE = 256;

    // ------------------------------------------------------------ G253

    /** G253：改别人的城 → 整批拒绝，自己那座明明合法也不能被改。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g253")
    public static void cannot_change_other_polity_city(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int other = sim.foundPolity("他", 0xFF0000FF);
        int mine = sim.foundCityForce(me, 60, 60, 100, "我的城");
        int theirs = sim.foundCityForce(other, 140, 60, 100, "他的城");

        // 只动别人的城：拒绝，且说清楚是哪一座
        // 带上确认标记跑：证越权该在权限检查就被拒，而不是被确认闸门先拦下
        AiActionResultPayload only = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SET_CITY_POLICY, "muster", Integer.toString(theirs),
                AiActionService.CONFIRMED));
        check(!only.ok(), "改别人的城必须被拒，实际：" + only.message());
        check(only.message().contains("#" + theirs + " 不是你的城"),
                "失败文案要点名越权的那座城，实际：" + only.message());
        check(sim.city(theirs).policy == CityPolicy.EXPAND, "被拒之后别人的城策不该变");

        // 合法的城混着别人一座：整批拒，自己那座也不能被改
        AiActionResultPayload mixed = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SET_CITY_POLICY, "muster",
                Integer.toString(mine), Integer.toString(theirs), AiActionService.CONFIRMED));
        check(!mixed.ok(), "混着越权必须整批拒，实际：" + mixed.message());
        check(sim.city(mine).policy == CityPolicy.EXPAND,
                "整批拒时自己那座也不能被改，实际 " + sim.city(mine).policy);
        check(sim.city(theirs).policy == CityPolicy.EXPAND, "被拒之后别人的城策不该变");

        // 别人的军队也不许调
        int theirArmy = sim.spawnArmy(theirs, 5);
        AiActionResultPayload army = AiActionService.apply(sim, me, action(
                AiActionService.KIND_ORDER_ARMY, Integer.toString(theirArmy), Integer.toString(mine),
                AiActionService.CONFIRMED));
        check(!army.ok(), "调别人的军队必须被拒，实际：" + army.message());
        check(army.message().contains("不是你的"), "失败文案要说清是谁的军队，实际：" + army.message());

        pass("cannot_change_other_polity_city");
        helper.succeed();
    }

    /** G253 之二：对局没在跑（IDLE）时发包一律拒。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g253b")
    public static void rejected_when_game_not_running(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameService.resetForTesting(server);
        check(GameService.state(server).phase() == GamePhase.IDLE,
                "用例前提：阶段应是 IDLE，实际 " + GameService.state(server).phase());

        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("我", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 60, 60, 100, "我的城");
        ServerLevel level = helper.getLevel();
        ServerPlayer player = detachedPlayer(server, level, "g253b-advisor");
        sim.bindPlayerPolity(player.getUUID().toString(), polity);

        AiActionResultPayload result = AiActionService.handle(server, player, sim,
                action(AiActionService.KIND_SET_CITY_POLICY, "muster", Integer.toString(city)));
        check(!result.ok(), "对局没跑时改城策必须被拒，实际：" + result.message());
        check(result.message().contains("对局不在进行中"),
                "失败文案要说明阶段，实际：" + result.message());
        check(sim.city(city).policy == CityPolicy.EXPAND, "被拒之后世界不该被改");

        GameService.resetForTesting(server);
        pass("rejected_when_game_not_running");
        helper.succeed();
    }

    // ------------------------------------------------------------ G254

    /** G254：改城策 / 调兵要玩家点头（Item 495）；带确认标记后，改策生效、调兵改目标生效、填 0 变驻守。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g254")
    public static void city_policy_and_army_order_take_effect(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        int a = sim.foundCityForce(me, 60, 60, 100, "城甲");
        int b = sim.foundCityForce(me, 100, 60, 100, "城乙");
        int target = sim.foundCityForce(enemy, 160, 60, 100, "敌城");
        int army = sim.spawnArmy(a, 10);

        // 没带确认标记：改策 / 调兵一律不动世界
        AiActionResultPayload noPolicy = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SET_CITY_POLICY, "muster", Integer.toString(a), Integer.toString(b)));
        check(!noPolicy.ok(), "没确认的改城策必须被拒，实际：" + noPolicy.message());
        check(noPolicy.message().contains("确认"), "失败文案要说明要玩家确认，实际：" + noPolicy.message());
        check(sim.city(a).policy == CityPolicy.DEFAULT && sim.city(b).policy == CityPolicy.DEFAULT,
                "确认前城策不该被改，实际 " + sim.city(a).policy + " / " + sim.city(b).policy);
        AiActionResultPayload noOrder = AiActionService.apply(sim, me, action(
                AiActionService.KIND_ORDER_ARMY, Integer.toString(army), Integer.toString(target)));
        check(!noOrder.ok(), "没确认的调兵必须被拒，实际：" + noOrder.message());
        check(sim.army(army).targetCityId == 0 && !sim.army(army).marching, "确认前军队不该被调动");

        // 玩家点头后：批量改策生效
        AiActionResultPayload policy = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SET_CITY_POLICY, "muster", Integer.toString(a), Integer.toString(b),
                AiActionService.CONFIRMED));
        check(policy.ok(), "带确认标记的改城策应成功，实际：" + policy.message());
        check(sim.city(a).policy == CityPolicy.MUSTER, "城甲应变成征兵，实际 " + sim.city(a).policy);
        check(sim.city(b).policy == CityPolicy.MUSTER, "城乙应变成征兵，实际 " + sim.city(b).policy);

        // 调兵：带确认后，军队从城甲出发去打敌城
        AiActionResultPayload order = AiActionService.apply(sim, me, action(
                AiActionService.KIND_ORDER_ARMY, Integer.toString(army), Integer.toString(target),
                AiActionService.CONFIRMED));
        check(order.ok(), "带确认标记调自己的军队应成功，实际：" + order.message());
        check(sim.army(army).targetCityId == target, "军队目标应是敌城，实际 " + sim.army(army).targetCityId);
        check(sim.army(army).marching, "下完令应在行军");

        AiActionResultPayload rest = AiActionService.apply(sim, me, action(
                AiActionService.KIND_ORDER_ARMY, Integer.toString(army), AiActionService.CONFIRMED));
        check(rest.ok(), "带确认、不给目标应成功（= 驻守），实际：" + rest.message());
        check(sim.army(army).targetCityId == 0, "驻守时目标应清成 0，实际 " + sim.army(army).targetCityId);
        check(!sim.army(army).marching, "驻守时不该还在行军");

        pass("city_policy_and_army_order_take_effect");
        helper.succeed();
    }

    // ------------------------------------------------------------ G255

    /** G255：宣战没带确认标记 → 不动；带上确认标记 → 真的开战。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g255")
    public static void war_needs_confirmation(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        sim.foundCityForce(me, 60, 60, 100, "城甲");
        sim.foundCityForce(enemy, 160, 60, 100, "敌城");
        // 宣战有外交门槛（SimRules.WAR_RENOWN_MIN = 50 声望），对局里是每天涨一点慢慢攒的。
        // 这里直接给够，测的是「确认前后生不生效」，不是声望怎么涨。
        sim.polity(me).renown = SimRules.WAR_RENOWN_MIN;

        // 就算客户端直接把宣战包发上来也没用：没 confirmed 就不执行
        AiActionResultPayload unconfirmed = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SEND_MAIL, Integer.toString(enemy), "declare_war", "看你不爽"));
        check(!unconfirmed.ok(), "没确认的宣战必须被拒，实际：" + unconfirmed.message());
        check(unconfirmed.message().contains("确认"), "失败文案要说明要玩家确认，实际：" + unconfirmed.message());
        check(sim.stance(me, enemy) == Stance.PEACE,
                "确认前两国应还是和平，实际 " + sim.stance(me, enemy));

        // 计划卡片点了「就这么干」之后，客户端补上 confirmed 才真打
        AiActionResultPayload confirmed = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SEND_MAIL, Integer.toString(enemy), "declare_war", "看你不爽",
                AiActionService.CONFIRMED));
        check(confirmed.ok(), "带确认标记的宣战应成功，实际：" + confirmed.message());
        // 宣战不是立刻打起来：sim.diplomacy().declareWar 先把双方置 TENSION，记下 warStartDay = 今天 +
        // warPrepDays（默认 5 天），到日子由 dailyTick 才转 WAR。所以确认后应该马上看到 TENSION。
        check(sim.stance(me, enemy) == Stance.TENSION,
                "确认后两国应先进入备战（TENSION），实际 " + sim.stance(me, enemy));
        // 备战期满转正式开战：tick 一天 = 一天。
        for (int i = 0; i <= SimRules.WAR_PREP_DAYS_MAX; i++) {
            sim.tick();
            if (sim.stance(me, enemy) == Stance.WAR) {
                break;
            }
        }
        check(sim.stance(me, enemy) == Stance.WAR,
                "备战期满两国应转入战争，实际 " + sim.stance(me, enemy));

        // 不改变世界的那几种信不需要确认
        AiActionResultPayload threat = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SEND_MAIL, Integer.toString(enemy), "threat", "再来就灭了你们"));
        check(threat.ok(), "威胁信应直接发出，实际：" + threat.message());

        pass("war_needs_confirmation");
        helper.succeed();
    }

    // ------------------------------------------------------------ 脚手架

    /** Item 403 Phase 5 缺口 3：非上帝的 settle 与含 settle 的 plan 一律拒，世界和计划都不变。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g253c")
    public static void non_god_settle_and_plan_rejected(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameService.resetForTesting(server);
        Plans.clear();
        GameService.state(server).setPhase(GamePhase.RUNNING);
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("我", 0xFFFF0000);
        int city = sim.foundCityForce(polity, 60, 60, 100, "我的城");
        ServerLevel level = helper.getLevel();
        ServerPlayer player = detachedPlayer(server, level, "g253c-non-god");
        sim.bindPlayerPolity(player.getUUID().toString(), polity);
        int citiesBefore = sim.cities().size();
        int popBefore = sim.city(city).population;

        AiActionResultPayload settle = AiActionService.handle(server, player, sim,
                action(AiActionService.KIND_SETTLE, "80", "80", "新村"));
        check(!settle.ok(), "非上帝建城必须被拒，实际：" + settle.message());
        check(GodTools.DENY_MESSAGE.equals(settle.message()) || GodTools.HOST_ONLY_MESSAGE.equals(settle.message()),
                "失败文案应是权限拒绝，实际：" + settle.message());
        check(sim.cities().size() == citiesBefore, "被拒后不该多城，实际 " + sim.cities().size());
        check(sim.city(city).population == popBefore, "被拒后人口不该变，实际 " + sim.city(city).population);

        AiActionPayload plan = new AiActionPayload(2, AiActionService.KIND_PLAN,
                Plans.encodePayload("圈地计划", List.of(new Plans.Step(AiActionService.KIND_SETTLE,
                        List.of("80", "80", "新村"), "建城"))));
        AiActionResultPayload planned = AiActionService.handle(server, player, sim, plan);
        check(!planned.ok(), "非上帝的含建城长线计划必须被拒，实际：" + planned.message());
        check(GodTools.DENY_MESSAGE.equals(planned.message()) || GodTools.HOST_ONLY_MESSAGE.equals(planned.message()),
                "计划失败文案应是权限拒绝，实际：" + planned.message());
        check(Plans.pendingCount() == 0, "被拒的计划不能留下待办，实际 " + Plans.pendingCount());
        check(sim.cities().size() == citiesBefore, "被拒后世界不该多城，实际 " + sim.cities().size());

        Plans.clear();
        GameService.resetForTesting(server);
        pass("non_god_settle_and_plan_rejected");
        helper.succeed();
    }

    private static AiActionPayload action(String kind, String... args) {
        return new AiActionPayload(1, kind, List.of(args));
    }

    /** 离线玩家：不连真连接，但 UUID / level / 指令上下文都在。 */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }

    private static void pass(String name) {
        System.out.println("[advisor] " + name + " ok");
    }
}
