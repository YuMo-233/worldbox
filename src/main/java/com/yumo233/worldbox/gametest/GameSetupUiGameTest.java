package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

import io.netty.buffer.Unpooled;
import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.mojang.authlib.GameProfile;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.god.DisasterKind;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.host.HostGate;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameSetupService;
import com.yumo233.worldbox.game.GameUiSyncService;
import com.yumo233.worldbox.net.GameSetupActionPayload;
import com.yumo233.worldbox.net.GameSetupNetwork;
import com.yumo233.worldbox.net.GameUiStatePayload;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sandbox.SetupSites;
import com.yumo233.worldbox.sandbox.SetupSession;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 对局设置界面（G290 ~ G295）：屏幕上那几个按钮背后的服务端行为。
 *
 * <p>界面的 DOM 契约在单测 {@code GameSetupPageTest} 里；这里只测「点下去之后服务端发生了啥」。
 * 全部走 {@link GameSetupNetwork#dispatch} —— 和客户端点按钮是同一条路径，不伪造网络连接。</p>
 *
 * <p>每个用例独占 batch：它们都会把模拟核心换成空局，同批并行会互相踩。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class GameSetupUiGameTest {

    // ------------------------------------------------------------ G290

    /** G290：非房主、非上帝在界面上点任何按钮都无效——不许改阶段、不许改规则、不许关局。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g290")
    public static void g290_non_host_ui_actions_are_refused(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);

        ServerPlayer guest = detachedPlayer(server, sandbox, "guest");
        ServerPlayer referee = godReferee(server, sandbox, "referee");

        // 普通玩家把界面上每个按钮都点一遍，结果必须是「拒绝 + 状态一动不动」。
        String[][] attempts = {
                {"start", "", ""},
                {"next", "", ""},
                {"end", "", ""},
                {"pause", "", ""},
                {"resume", "", ""},
                {"rule", "worldSize", "256"},
        };
        for (String[] attempt : attempts) {
            GameService.Outcome out = dispatch(guest, attempt[0], attempt[1], attempt[2]);
            check(!out.ok(), "普通玩家点 " + attempt[0] + " 必须失败，实际返回成功：" + out.message());
            check(out.message().contains(HostGate.DENY_MESSAGE),
                    "普通玩家点 " + attempt[0] + " 的拒绝文案应是「" + HostGate.DENY_MESSAGE
                            + "」，实际：" + out.message());
        }
        check(GameService.state(server).phase() == GamePhase.IDLE,
                "被拒之后阶段应仍是 IDLE，实际：" + GameService.state(server).phase());
        check(GameService.state(server).rules().worldSize() == GameRules.WORLD_SIZE_DEFAULT,
                "被拒之后世界大小不该变，实际：" + GameService.state(server).rules().worldSize());
        check(!GameUiSyncService.payloadFor(server, guest, "").canControl(),
                "普通玩家的界面状态包应是 canControl=false（按钮置灰靠它）");
        check(GameUiSyncService.payloadFor(server, referee, "").canControl(),
                "裁判（带 god 标签）应是 canControl=true");

        // 同一个「不是 op 但带 god 标签」的人就该放行：判权口径是「房主或上帝」。
        GameService.Outcome godOut = dispatch(referee, "start", "", "");
        check(godOut.ok(), "带 god 标签的玩家点「开始对局」应放行，实际：" + godOut.message());
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "放行后应进 PLACING，实际：" + GameService.state(server).phase());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G291

    /** G291：连着点两次「开始」不炸——第二次只回一句「已经在局中」，阶段和局号都不变。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g291")
    public static void g291_double_start_is_harmless(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        ServerPlayer host = godReferee(server, sandbox, "host");

        GameService.Outcome first = dispatch(host, "start", "", "");
        check(first.ok(), "第一次点「开始」应成功，实际：" + first.message());
        int round = GameService.state(server).round();
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "第一次点完应在 PLACING，实际：" + GameService.state(server).phase());

        GameService.Outcome second = dispatch(host, "start", "", "");
        check(!second.ok(), "第二次点「开始」应被拒，实际返回成功：" + second.message());
        check(second.message().contains("已经在局中"),
                "第二次的文案应是「已经在局中…」，实际：" + second.message());
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "第二次点完之后阶段还应在 PLACING，实际：" + GameService.state(server).phase());
        check(GameService.state(server).round() == round,
                "重复点「开始」不许把局号从 " + round + " 变成 " + GameService.state(server).round());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G292

    /** G292：选点人数不足不误开局——两人里只落了一个，阶段留在「选点」；第二个落完才自动开跑。 */
    @GameTest(template = "empty", timeoutTicks = 2400, batch = "g292")
    public static void g292_one_of_two_placed_does_not_start(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        SimControl sim = freshGame(server);
        ServerPlayer host = godReferee(server, sandbox, "host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "guest");

        // 本条只测「人数不足不误开局」：野生部落显式关掉，否则默认档（2026-12-10 起 3）
        // 会在开跑时补三个野生王国，下面「剩余国家应是 2」就变成五个。
        check(dispatch(host, "rule", "wildAiPolities", "0").ok(), "把野生部落改成 0 应成功");
        check(dispatch(host, "start", "", "").ok(), "点「开始」应成功");
        // start 会按「在线玩家」拍名单快照；GameTest 里的假玩家不在玩家列表里，这里显式补上，
        // 模拟「两个人都在线」。
        GameService.setParticipantsForTesting(server, List.of(host, guest));
        check(GameService.participantCount(server) == 2,
                "参与者应是两人，实际：" + GameService.participantCount(server));

        int[] first = placeAnywhere(server, sim, host, Integer.MIN_VALUE, Integer.MIN_VALUE);
        check(GameService.placedCount(server) == 1,
                "落完第一个人后已选人数应是 1，实际：" + GameService.placedCount(server));
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "只落了一个人绝不能开局，实际阶段：" + GameService.state(server).phase());
        check(sim.speed() == 0, "还没开局，模拟速度应仍是 0，实际：" + sim.speed());

        placeAnywhere(server, sim, guest, first[0], first[1]);
        check(GameService.placedCount(server) == 2,
                "两个人都该记成已选，实际：" + GameService.placedCount(server));
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "全员落定后应自动进 RUNNING，实际：" + GameService.state(server).phase());
        check(GameService.survivors(server) == 2,
                "两人各一国，剩余国家应是 2，实际：" + GameService.survivors(server));

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G293

    /** G293：界面改规则热生效——改完立刻在服务端看得到；地图项开局后拒绝；非房主改不动。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g293")
    public static void g293_ui_rule_change_is_hot(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        ServerPlayer host = godReferee(server, sandbox, "host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "guest");

        // 选点阶段就能改世界大小（还没开局，地图没锁）。
        GameService.Outcome sizing = dispatch(host, "rule", "worldSize", "512");
        check(sizing.ok(), "开局前改 worldSize 应成功，实际：" + sizing.message());
        check(GameService.state(server).rules().worldSize() == 512,
                "规则层应立刻是新值 512，实际：" + GameService.state(server).rules().worldSize());

        check(dispatch(host, "start", "", "").ok(), "点「开始」应成功");
        GameService.beginRunning(server);
        check(GameService.state(server).phase() == GamePhase.RUNNING,
                "应进 RUNNING，实际：" + GameService.state(server).phase());

        // 随机种子开局会替换模拟实例，应检查当前世界。
        SimControl sim = SimHost.control(server);
        GameService.Outcome speed = dispatch(host, "rule", "globalSpeed", "4");
        check(speed.ok(), "进局后改全局速度应成功，实际：" + speed.message());
        check(sim.speed() == 4, "全局速度应立刻热生效成 4，实际：" + sim.speed());
        check(GameService.state(server).rules().globalSpeed() == 4, "规则层也应是 4");

        GameService.Outcome prep = dispatch(host, "rule", "warPrepDays", "7");
        check(prep.ok(), "改备战天数应成功，实际：" + prep.message());
        check(GameService.state(server).rules().warPrepDays() == 7,
                "备战天数应立刻是 7，实际：" + GameService.state(server).rules().warPrepDays());

        GameService.Outcome locked = dispatch(host, "rule", "worldSize", "1024");
        check(!locked.ok() && locked.message().contains("地图已锁定"),
                "开局后改世界大小应回「地图已锁定…」，实际：" + locked.message());

        GameService.Outcome denied = dispatch(guest, "rule", "globalSpeed", "2");
        check(!denied.ok() && denied.message().contains(HostGate.DENY_MESSAGE),
                "非房主改规则应被拒，实际：" + denied.message());
        check(sim.speed() == 4, "被拒之后速度不许被改成 2，实际：" + sim.speed());

        GameService.Outcome paused = dispatch(host, "pause", "", "");
        check(paused.ok() && sim.speed() == 0, "点「暂停」应把时间按停，实际速度：" + sim.speed()
                + "，回执：" + paused.message());
        GameService.Outcome resumed = dispatch(host, "resume", "", "");
        check(resumed.ok() && sim.speed() == 4,
                "点「恢复」应回到规则里的速度 4，实际：" + sim.speed() + "，回执：" + resumed.message());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G294

    /** G294：结束后才能点「下一局」；点完回到选点、局号 +1，选点阶段再点无效。 */
    @GameTest(template = "empty", timeoutTicks = 1200, batch = "g294")
    public static void g294_next_only_after_end(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        ServerPlayer host = godReferee(server, sandbox, "host");

        check(dispatch(host, "start", "", "").ok(), "点「开始」应成功");
        int round = GameService.state(server).round();

        GameService.Outcome tooEarly = dispatch(host, "next", "", "");
        check(!tooEarly.ok(), "还在选点就点「下一局」应被拒，实际：" + tooEarly.message());
        check(tooEarly.message().contains("只有已结束的对局"),
                "文案应是「只有已结束的对局才能开下一局…」，实际：" + tooEarly.message());

        GameService.beginRunning(server);
        check(dispatch(host, "end", "", "").ok(), "点「结束」应成功");
        check(GameService.state(server).phase() == GamePhase.ENDED,
                "结束后应在 ENDED，实际：" + GameService.state(server).phase());

        GameService.Outcome next = dispatch(host, "next", "", "");
        check(next.ok(), "结束后点「下一局」应成功，实际：" + next.message());
        check(GameService.state(server).phase() == GamePhase.PLACING,
                "下一局应回到选点，实际：" + GameService.state(server).phase());
        check(GameService.state(server).round() == round + 1,
                "局号应从 " + round + " 变成 " + (round + 1) + "，实际：" + GameService.state(server).round());

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G295

    /** G295：界面状态包须原样通过网络编解码。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g295")
    public static void g295_ui_state_payload_round_trip(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        ServerPlayer host = godReferee(server, sandbox, "host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "guest");

        GameUiStatePayload idle = GameUiSyncService.payloadFor(server, host, "");
        check(idle.phase() == GameUiStatePayload.PHASE_IDLE,
                "没开局时阶段应是 idle，实际：" + idle.phase());
        check(idle.fields().size() == 12,
                "状态包应含十条高级规则、游戏模式与自然天灾，实际：" + idle.fields());
        check("defaultGameMode|spectator".equals(idle.fields().get(10)),
                "默认游戏模式应为旁观者，实际：" + idle.fields());
        check("autoDisasters|false".equals(idle.fields().get(11)),
                "自然天灾缺省应关闭，实际：" + idle.fields());
        check(idle.ruleLines().size() == 10,
                "「当前规则」区要显示全部十条规则，实际：" + idle.ruleLines().size() + " 行");
        check(idle.canControl(), "op 玩家应拿到 canControl=true");

        GameUiStatePayload guestView = GameUiSyncService.payloadFor(server, guest, "");
        check(!guestView.canControl(), "普通玩家要拿到 canControl=false（按钮置灰靠它）");

        check(dispatch(host, "rule", "startPopulation", "40").ok(), "改开局人口应成功");
        check(dispatch(host, "start", "", "").ok(), "点「开始」应成功");
        GameService.setParticipantsForTesting(server, List.of(host, guest));
        GameService.beginRunning(server);

        GameUiStatePayload running = GameUiSyncService.payloadFor(server, host, "落子成功");
        check(running.phase() == GameUiStatePayload.PHASE_RUNNING,
                "开跑后阶段应是 running，实际：" + running.phase());
        check("落子成功".equals(running.message()), "回执要带回去，实际：" + running.message());
        check(running.fields().contains("startPopulation|40"),
                "状态包里要能读到刚改的 startPopulation=40，实际：" + running.fields());
        check(running.participants() == 2, "人数应是 2，实际：" + running.participants());

        // 过一遍线上格式：解码回来必须和原对象一模一样（字段一个不少、顺序不乱）。
        FriendlyByteBuf buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            GameUiStatePayload.STREAM_CODEC.encode(buf, running);
            GameUiStatePayload decoded = GameUiStatePayload.STREAM_CODEC.decode(buf);
            check(decoded.equals(running), "状态包编解码后应完全一致\n原：" + running + "\n解：" + decoded);
            check(buf.readableBytes() == 0, "解码后不该剩字节，实际剩 " + buf.readableBytes());
        } finally {
            buf.release();
        }

        cleanup(server);
        helper.succeed();
    }

    // ------------------------------------------------------------ G296

    /**
     * G296：「清空重来」必须带确认串，且只有房主/上帝能点（Item 328）。
     *
     * <p>这道闸门是这单的核心：界面上「点两下」只是防手滑，拦不住手搓的包。所以判据落在
     * 服务端——不带 {@link GameSetupActionPayload#RESET_TOKEN} 的 reset 一律拒，已投名单和
     * 存档一点不动；带串的才真清；普通玩家带串也照样拒。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "g296")
    public static void g296_reset_needs_confirm_and_host(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        freshGame(server);
        ServerPlayer host = godReferee(server, sandbox, "host");
        ServerPlayer guest = detachedPlayer(server, sandbox, "guest");

        // 先造出「有东西可丢」的局面：改一条规则 + 开一局（会有已投名单与存档）。
        check(dispatch(host, "rule", "startPopulation", "40").ok(), "改开局人口应成功");
        check(dispatch(host, "start", "", "").ok(), "点「开始」应成功");
        GameService.setParticipantsForTesting(server, List.of(host));
        // 再给已投名单塞一个人，让「清空」有真实的东西可清、可对比。
        check(SetupSession.get(server).markPlaced(host.getUUID()), "给已投名单塞一个人应成功");
        GamePhase before = GameService.state(server).phase();
        int popBefore = GameService.state(server).rules().startPopulation();
        String busyStatus = SetupService.status(server);
        check(busyStatus.contains("players=1"), "清空前已投名单应有 1 人，实际状态行：" + busyStatus);

        // ① 不带确认串：必须被拒，且状态一动不动（这就是「误触不丢配置」）。
        GameService.Outcome noToken = dispatch(host, GameSetupActionPayload.ACTION_RESET, "", "");
        check(!noToken.ok(), "没带确认串的 reset 必须被拒，实际返回成功：" + noToken.message());
        check(GameService.state(server).phase() == before,
                "被拒之后阶段不该变，实际：" + GameService.state(server).phase() + "，原为 " + before);
        check(GameService.state(server).rules().startPopulation() == popBefore,
                "被拒之后规则不该变，实际：" + GameService.state(server).rules().startPopulation());
        check(SetupService.status(server).contains("players=1"),
                "没确认就不该清空已投名单，实际状态行：" + SetupService.status(server));

        // ② 串不对（手滑/旧客户端）：同样必须被拒。
        GameService.Outcome wrongToken =
                dispatch(host, GameSetupActionPayload.ACTION_RESET, "", "not-the-token");
        check(!wrongToken.ok(), "确认串不对也必须被拒，实际：" + wrongToken.message());
        check(GameService.state(server).rules().startPopulation() == popBefore,
                "串不对时规则不该变，实际：" + GameService.state(server).rules().startPopulation());
        check(SetupService.status(server).contains("players=1"),
                "串不对时不该清空已投名单，实际状态行：" + SetupService.status(server));

        // ③ 普通玩家即使带对串也必须被拒（权限闸门在确认闸门之前）。
        GameService.Outcome guestOut =
                dispatch(guest, GameSetupActionPayload.ACTION_RESET, "", GameSetupActionPayload.RESET_TOKEN);
        check(!guestOut.ok(), "普通玩家带确认串也必须被拒，实际：" + guestOut.message());
        check(guestOut.message().contains(HostGate.DENY_MESSAGE),
                "普通玩家被拒的文案应是「" + HostGate.DENY_MESSAGE + "」，实际：" + guestOut.message());

        // ④ 房主带对串：这时才真的清空。
        GameService.Outcome ok = dispatch(host, GameSetupActionPayload.ACTION_RESET, "",
                GameSetupActionPayload.RESET_TOKEN);
        check(ok.ok(), "房主带确认串的 reset 应成功，实际：" + ok.message());
        // 清空的证据看沙盘状态行（人数/城市/天数都归零），而不是 GameService 的相位：
        // 这条路径与 /worldbox setup reset 同一条，只清沙盘和存档，不碰对局相位。
        String status = SetupService.status(server);
        check(status.contains("players=0"), "清空后已投名单应归零，实际状态行：" + status);
        check(status.contains("cities=0"), "清空后沙盘应归零，实际状态行：" + status);
        check(GameService.state(server).phase() == before,
                "清空不该顺手改对局相位，实际：" + GameService.state(server).phase() + "，原为 " + before);
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 1200, batch = "setup_auto_disasters")
    public static void natural_disasters_setting_is_authoritative(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        var host = godReferee(server, sandbox, "host");
        var guest = detachedPlayer(server, sandbox, "guest");
        freshGame(server);
        try {
            check(!SimHost.get(server).autoDisasterEnabled(), "自然天灾默认关闭");
            check(!dispatch(guest, "rule", "autoDisasters", "true").ok(), "普通玩家不能开启自然天灾");
            check(!SimHost.get(server).autoDisasterEnabled(), "拒绝后自动调度仍关闭");

            check(dispatch(host, "rule", "worldSize", "512").ok(), "设置测试地图尺寸");
            check(dispatch(host, "rule", "worldSeed", "493").ok(), "设置固定种子");
            check(dispatch(host, "rule", "autoDisasters", "true").ok(), "裁判可在开局前开启自然天灾");
            check(SimHost.get(server).autoDisasterEnabled(), "开启后自动调度立即生效");
            check(dispatch(host, "start", "", "").ok(), "使用选定规则开局");
            check(GameService.beginRunning(server).ok(), "结束选点并开始模拟");
            check(GameService.state(server).phase() == GamePhase.RUNNING, "应进入进行中");
            check(SimHost.get(server).autoDisasterEnabled(), "地图重建后应保留自然天灾选择");
            var guestView = GameUiSyncService.payloadFor(server, guest, "");
            check(!guestView.canControl() && guestView.fields().contains("autoDisasters|true"),
                    "普通玩家应同步真实状态与权限：" + guestView);

            check(dispatch(host, "rule", "autoDisasters", "false").ok(), "局中可关闭自然天灾");
            check(!SimHost.get(server).autoDisasterEnabled(), "关闭后必须停止自动调度");
            check(GameUiSyncService.payloadFor(server, host, "").fields().contains("autoDisasters|false"),
                    "关闭后必须同步实际状态");
            check(DisasterService.start(server, DisasterKind.DROUGHT, 256, 256, 8, 1).ok(),
                    "关闭自动调度时应允许手动触发旱灾");
        } finally {
            cleanup(server);
        }
        helper.succeed();
    }

    @GameTestHolder("trial_mine_works")
    @PrefixGameTestTemplate(false)
    public static final class TrialClock {
        @GameTest(template = "empty", timeoutTicks = 600, batch = "setup_trial_time_control")
        public static void trial_time_control_applies_only_to_requested_round(GameTestHelper helper) {
            checkTrialTimeControl(helper);
        }
    }

    private static void checkTrialTimeControl(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        ServerLevel sandbox = sandboxLevel(helper);
        var previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(512));
        try {
            SimControl sim = freshGame(server);
            ServerPlayer host = godReferee(server, sandbox, "trial-clock-host");
            ServerPlayer guest = godReferee(server, sandbox, "trial-clock-guest");
            var state = GameService.state(server);
            state.setHostUuid(host.getUUID().toString());
            state.setRound(2);
            state.setPhase(GamePhase.RUNNING);
            int runningSpeed = state.rules().globalSpeed();
            sim.setSpeed(runningSpeed);

            check(!dispatch(host, "pause", "round", "2").ok() && sim.speed() == runningSpeed,
                    "普通局不能接收试玩暂停请求");
            check(dispatch(host, "pause", "", "").ok() && sim.speed() == 0, "普通局仍能用空字段暂停");
            check(dispatch(host, "resume", "", "").ok() && sim.speed() == runningSpeed,
                    "普通局仍能用空字段恢复");

            state.setTrial(true);
            check(!dispatch(host, "pause", "round", "1").ok() && sim.speed() == runningSpeed,
                    "上一局的暂停请求不能使新局停下来");
            check(!dispatch(host, "pause", "", "").ok() && sim.speed() == runningSpeed,
                    "试玩暂停必须带当前局号");
            check(!dispatch(guest, "pause", "round", "2").ok() && sim.speed() == runningSpeed,
                    "带 god 标签的旁观者也不能暂停试玩");
            check(dispatch(host, "pause", "round", "2").ok() && sim.speed() == 0,
                    "房主可以暂停指定的当前局");
            check(!dispatch(host, "resume", "round", "1").ok() && sim.speed() == 0,
                    "上一局的恢复请求不能让新局继续");
            check(!dispatch(host, "resume", "round", "").ok() && sim.speed() == 0,
                    "缺少局号的恢复请求不能生效");
            check(dispatch(host, "resume", "round", "2").ok() && sim.speed() == runningSpeed,
                    "房主可以恢复指定的当前局");
        } finally {
            CityBuilder.forceActive(server, false);
            SandboxParams.set(previous);
            cleanup(server);
        }
        helper.succeed();
    }

    // ================================================================ 工具

    /** 走界面动作分派：包结构和客户端发的那个字节级一致。 */
    private static GameService.Outcome dispatch(ServerPlayer player, String action, String field, String value) {
        return GameSetupNetwork.dispatch(player, new GameSetupActionPayload(action, field, value));
    }

    /**
     * 在沙盘上给自己找个能建城的地方落子，直到生产侧放过为止。
     *
     * <p>先按 {@link SetupService#gridOf} 的栅格筛一遍（和生产判可建同一份栅格），再真落；
     * {@code avoidX/avoidZ} 给另一座城时还会拉开新城间距。</p>
     *
     * @return 落子的 {x, z}
     */
    private static int[] placeAnywhere(MinecraftServer server, SimControl sim, ServerPlayer player,
            int avoidX, int avoidZ) {
        SetupSites.Grid grid = SetupService.gridOf(server, sim);
        if (grid == null) {
            throw new AssertionError("真实沙盘高度图不可用，算不出可建栅格");
        }
        int size = sim.size();
        int minDistance = sim.settleMinDistance();
        String lastMessage = "一个候选点都没试到";
        for (int radius = 0; radius < size / 2; radius += 8) {
            for (int dx = -radius; dx <= radius; dx += 8) {
                for (int dz = -radius; dz <= radius; dz += 8) {
                    int x = size / 2 + dx;
                    int z = size / 2 + dz;
                    if (x < 4 || z < 4 || x >= size - 4 || z >= size - 4) {
                        continue;
                    }
                    if (grid.reasonAt(x, z) != SetupSites.Reason.OK) {
                        continue;
                    }
                    if (avoidX != Integer.MIN_VALUE
                            && Math.max(Math.abs(x - avoidX), Math.abs(z - avoidZ)) < minDistance + 8) {
                        continue;
                    }
                    GameService.Outcome out = GameService.placePlayer(player, x, z);
                    if (out.ok()) {
                        return new int[] {x, z};
                    }
                    lastMessage = out.message();
                }
            }
        }
        throw new AssertionError("找不到能落子的地方：" + lastMessage);
    }

    private static SimControl freshGame(MinecraftServer server) {
        GameService.resetForTesting(server);
        GameService.clearParticipantsForTesting(server);
        GameUiSyncService.resetForTesting();
        SimHost.clearSaved(server);
        SimHost.startEmpty(server);
        CityBuilder.setPersistenceEnabled(false);
        CityBuilder.clearAll(server);
        CityBuilder.resetTracking(server);
        CityBuilder.forceActive(server, true);
        SimControl sim = SimHost.control(server);
        if (sim == null) {
            throw new AssertionError("沙盘维度没准备好，SimHost.get 返回 null");
        }
        return sim;
    }

    private static void cleanup(MinecraftServer server) {
        CityBuilder.clearAll(server);
        GameService.clearParticipantsForTesting(server);
        GameService.resetForTesting(server);
        GameService.resetClockForTesting();
        GameUiSyncService.resetForTesting();
        SimHost.clearSaved(server);
        SimHost.reset(server);
        SimHost.control(server);
    }

    private static ServerLevel sandboxLevel(GameTestHelper helper) {
        ServerLevel sandbox = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (sandbox == null) {
            throw new AssertionError("沙盘维度没注册出来");
        }
        return sandbox;
    }

    /**
     * 造一个「脱离玩家列表」的真 ServerPlayer：只挂内存连接，不调 placeNewPlayer。
     *
     * <p>不能走 {@code helper.makeMockServerPlayerInLevel()}：它进 placeNewPlayer 会触发
     * PlayerLoggedInEvent，dev 环境里的 yumoai 会借这个事件推自定义 payload，伪造连接没做过协议协商，
     * NeoForge 直接抛 {@code UnsupportedOperationException}。</p>
     */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }

    /**
     * 带 {@code god} 标签的裁判：GameTest 里造不出「在玩家列表里的第一个 op」
     * （假玩家不在 {@code PlayerList} 里），所以走 {@link HostGate} 的另一条放行路径。
     *
     * <p>生产里 op 房主走的是同一条判定：<code>HostGate.isHost(level, isFirstOp) || hasGodTag</code>。</p>
     */
    private static ServerPlayer godReferee(MinecraftServer server, ServerLevel level, String name) {
        ServerPlayer player = detachedPlayer(server, level, name);
        player.addTag("god");
        return player;
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new AssertionError(message);
        }
    }
}
