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
import com.yumo233.worldbox.advisor.PendingOrders;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.AiActionResultPayload;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sim.internal.WarCounsel;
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

    /** G255：客户端确认标记只能发起请示，服务端确认后才能开始备战。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g255")
    public static void war_needs_confirmation(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int me = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        sim.foundCityForce(me, 60, 60, 100, "城甲");
        sim.foundCityForce(enemy, 160, 60, 100, "敌城");
        sim.bindPlayerPolity("test-player", me);
        // 声望已满足时，验证两种确认方式分别能做什么。
        sim.polity(me).renown = SimRules.WAR_RENOWN_MIN;

        // 就算客户端直接把宣战包发上来也没用：没 confirmed 就不执行
        AiActionResultPayload unconfirmed = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SEND_MAIL, Integer.toString(enemy), "declare_war", "看你不爽"));
        check(!unconfirmed.ok(), "没确认的宣战必须被拒，实际：" + unconfirmed.message());
        check(unconfirmed.message().contains("确认"), "失败文案要说明要玩家确认，实际：" + unconfirmed.message());
        check(sim.stance(me, enemy) == Stance.PEACE,
                "确认前两国应还是和平，实际 " + sim.stance(me, enemy));

        // 客户端标记即使传到了模拟入口，也只能产生王国请示。
        AiActionResultPayload confirmed = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SEND_MAIL, Integer.toString(enemy), "declare_war", "看你不爽",
                AiActionService.CONFIRMED));
        check(confirmed.ok() && confirmed.message().contains("手动确认"), confirmed.message());
        check(sim.stance(me, enemy) == Stance.PEACE && sim.outbox(me).isEmpty(), "客户端标记不能使宣战生效");
        var approved = WarCounsel.executeApprovedOrder(sim, me, enemy, MailType.DECLARE_WAR);
        check(approved.ok(), "已获授权的宣战应进入备战，实际：" + approved.message());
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

        // 即使是威胁信也要点确认，正文中的 confirmed 不能代替卡片确认。
        AiActionResultPayload threat = AiActionService.apply(sim, me, action(
                AiActionService.KIND_SEND_MAIL, Integer.toString(enemy), "threat", AiActionService.CONFIRMED));
        check(!threat.ok(), "威胁信应等待确认");

        pass("war_needs_confirmation");
        helper.succeed();
    }

    /** 普通玩家可以从自己的王国派队。未入局时，房主王国也不会被当成默认归属。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "g253c")
    public static void ordinary_player_can_dispatch_a_colony(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameService.resetForTesting(server);
        try {
            GameService.state(server).setPhase(GamePhase.RUNNING);
            SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
            sim.setSettleMinDistance(60);
            int polity = sim.foundPolity("房主国", 0xFFFF0000);
            int other = sim.foundPolity("玩家国", 0xFF0000FF);
            sim.setPlayerPolity(polity);
            int hostCity = sim.foundCityForce(polity, 32, 32, 300, "房主城");
            int home = sim.foundCityForce(other, 128, 192, 300, "出发城");
            ServerPlayer player = detachedPlayer(server, helper.getLevel(), "g253c-guest");
            AiActionPayload order = action(AiActionService.KIND_SETTLE, "208", "192", AiActionService.CONFIRMED);
            AiActionResultPayload unbound = AiActionService.handle(server, player, sim, order);
            check(!unbound.ok() && unbound.message().contains("还没有王国"), unbound.message());
            check(sim.armies().isEmpty(), "未入局不该派队");

            sim.bindPlayerPolity(player.getUUID().toString(), other);
            AiActionResultPayload forged = AiActionService.apply(sim, polity, player.getUUID(), order);
            var preview = AiActionService.handle(server, player, sim,
                    action(AiActionService.KIND_SETTLE, "208", "192"));
            check(!preview.ok() && preview.message().contains("确认") && sim.armies().isEmpty(),
                    "未确认的开拓令不能派队");
            check(!forged.ok(), "指定别人王国必须拒绝");
            int people = sim.city(home).population;
            int food = sim.city(home).food;
            int troops = sim.city(home).troops;
            AiActionResultPayload accepted = AiActionService.handle(server, player, sim, order);
            check(accepted.ok() && accepted.message().contains("抵达后才会建城")
                    && accepted.message().contains("粮食"), accepted.message());
            check(sim.cities().size() == 2 && sim.armies().stream().anyMatch(army -> army.settling
                    && army.homeCityId == home && army.polityId == other), "应从自己的城派出开拓队");
            check(sim.city(home).population < people && sim.city(home).food < food && sim.city(home).troops < troops,
                    "派队须消耗实际人口、粮食和护卫");
            check(sim.city(hostCity).population == 300, "房主城的资源不该被抽走");
        } finally {
            GameService.resetForTesting(server);
        }
        pass("ordinary_player_can_dispatch_a_colony");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, batch = "advisor_delayed_colony")
    public static void dated_colony_order_dispatches_at_the_right_time(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        sim.setSettleMinDistance(60);
        int polity = sim.foundPolity("我", 0xFFFF0000);
        sim.foundCityForce(polity, 128, 128, 300, "出发城");
        UUID player = UUID.randomUUID();
        sim.bindPlayerPolity(player.toString(), polity);
        PendingOrders.clear();
        try {
            long date = sim.day() + 2;
            AiActionResultPayload scheduled = AiActionService.apply(sim, polity, player,
                    action(AiActionService.KIND_SETTLE, "208", "128", "when:" + date + ":0",
                            AiActionService.CONFIRMED));
            check(scheduled.ok(), scheduled.message());
            check(sim.armies().isEmpty(), "登记开拓令不能立即派队");
            sim.tick();
            check(PendingOrders.tickDay(sim, AiActionService::executePending).isEmpty(), "日期未到不能执行");
            sim.tick();
            var notices = PendingOrders.tickDay(sim, AiActionService::executePending);
            check(notices.size() == 1 && notices.getFirst().message().contains("抵达后才会建城"), notices.toString());
            check(sim.cities().size() == 1 && sim.armies().stream().anyMatch(army -> army.settling),
                    "到期须派真开拓队，城数仍须等抵达才增加");
        } finally {
            PendingOrders.clear();
        }
        pass("dated_colony_order_dispatches_at_the_right_time");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 400, batch = "advisor_polity_attack")
    public static void polity_attack_confirms_and_prepares_before_marching(GameTestHelper helper) {
        SimControl sim = SimHost.detachedSandbox(SEED, SIZE);
        int polity = sim.foundPolity("我", 0xFFFF0000);
        int enemy = sim.foundPolity("敌", 0xFF0000FF);
        int home = sim.foundCityForce(polity, 32, 128, 300, "王城");
        int target = sim.foundCityForce(enemy, 208, 128, 100, "敌城");
        UUID player = UUID.randomUUID();
        sim.bindPlayerPolity(player.toString(), polity);
        sim.bindPlayerPolity(UUID.randomUUID().toString(), enemy);
        sim.polity(polity).renown = SimRules.WAR_RENOWN_MIN;
        String targetPolity = Integer.toString(enemy);
        AiActionPayload confirmed = action(AiActionService.KIND_POLITY_ATTACK, targetPolity, "0",
                AiActionService.CONFIRMED);
        AiActionResultPayload noConfirmation = AiActionService.apply(sim, polity, player,
                action(AiActionService.KIND_POLITY_ATTACK, targetPolity, "0"));
        check(!noConfirmation.ok() && noConfirmation.message().contains("确认"), noConfirmation.message());
        check(!AiActionService.apply(sim, polity, UUID.randomUUID(), confirmed).ok(), "未绑定的玩家不能下令");
        AiActionResultPayload wrongTarget = AiActionService.apply(sim, polity, player,
                action(AiActionService.KIND_POLITY_ATTACK, targetPolity, Integer.toString(home),
                        AiActionService.CONFIRMED));
        check(!wrongTarget.ok() && wrongTarget.message().contains("目标王国"), wrongTarget.message());
        check(sim.stance(polity, enemy) == Stance.PEACE && sim.armies().isEmpty(), "拒绝的军令不改变局势");

        var peaceOrder = AiActionService.apply(sim, polity, player, confirmed);
        check(!peaceOrder.ok() && peaceOrder.message().contains("宣战"), peaceOrder.message());
        check(sim.stance(polity, enemy) == Stance.PEACE && sim.armies().isEmpty(), "攻城军令不能隐式宣战");
        var approved = WarCounsel.executeApprovedOrder(sim, polity, enemy, MailType.DECLARE_WAR);
        check(approved.ok(), approved.message());
        AiActionResultPayload queued = AiActionService.apply(sim, polity, player, confirmed);
        check(queued.ok() && queued.message().contains("备战") && queued.message().contains("敌城"), queued.message());
        check(sim.stance(polity, enemy) == Stance.TENSION && sim.armies().isEmpty(), "备战先排期，暂不出兵");
        for (int day = 0; day <= SimRules.WAR_PREP_DAYS_MAX && sim.stance(polity, enemy) != Stance.WAR; day++) {
            sim.tick();
        }
        check(sim.armies().stream().anyMatch(army -> army.homeCityId == home && army.targetCityId == target
                && army.marching && army.polityId == polity), "开战时需要按排期实际行军");

        int reinforcements = sim.foundCityForce(polity, 32, 32, 300, "后卫城");
        AiActionResultPayload launched = AiActionService.apply(sim, polity, player, confirmed);
        check(launched.ok() && launched.message().contains("已派军队") && launched.message().contains("敌城"),
                launched.message());
        check(sim.armies().stream().anyMatch(army -> army.homeCityId == reinforcements
                && army.targetCityId == target), "已开战时须当即出兵");
        pass("polity_attack_confirms_and_prepares_before_marching");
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
