package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.mojang.brigadier.exceptions.CommandSyntaxException;
import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.advisor.AiActionService;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameSetupService;
import com.yumo233.worldbox.god.GodActionKind;
import com.yumo233.worldbox.god.GodActionService;
import com.yumo233.worldbox.god.GodModeService;
import com.yumo233.worldbox.god.GodPermissions;
import com.yumo233.worldbox.god.SettleService;
import com.yumo233.worldbox.host.HostCheck;
import com.yumo233.worldbox.net.AiActionPayload;
import com.yumo233.worldbox.net.DiplomacyActionPayload;
import com.yumo233.worldbox.net.DiplomacyService;
import com.yumo233.worldbox.sim.MailType;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimHost;

import io.netty.channel.embedded.EmbeddedChannel;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.level.GameType;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class TrialPermissionsGameTest {

    @GameTest(template = "empty", timeoutTicks = 200, batch = "trial_permissions")
    public static void trial_separates_host_control_from_nation_commands(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(512));
        GameService.resetForTesting(server);
        try {
            ServerLevel sandbox = SandboxLevelFixture.get(server);
            var sim = SimHost.startEmpty(server);
            GameTestSupport.check(sandbox != null && sim != null, "测试需要已加载的空沙盘");
            ServerPlayer host = detachedPlayer(server, sandbox, "trial-host");
            ServerPlayer watcher = detachedPlayer(server, sandbox, "trial-watcher");
            ServerPlayer entrant = detachedPlayer(server, sandbox, "trial-entrant");
            host.addTag("god");
            watcher.addTag("god");
            CommandSourceStack watcherOp = watcher.createCommandSourceStack().withPermission(4);
            var state = GameService.state(server);
            state.setHostUuid(host.getUUID().toString());
            GameTestSupport.check(GameSetupService.rule(host, "godToolsEnabled", "true").ok(),
                    "自由模式保留原有的规则控制入口");
            GameTestSupport.check(GameSetupService.rule(host, "godSharedActions", "disaster.fire").ok(),
                    "开放一项旧上帝动作作为回归测试前提");
            GameTestSupport.check(GodPermissions.allowed(server, watcher, GodActionKind.DISASTER_FIRE),
                    "自由模式旁观者仍可使用共享动作");

            host.removeTag("god");
            state.setTrial(true);
            state.setPhase(GamePhase.PLACING);
            GameTestSupport.check(HostCheck.isHostOrGod(host), "没有国家或 god 标签的房主仍能管理试赛");
            GameTestSupport.check(GameSetupService.rule(host, "godToolsEnabled", "true").ok(),
                    "试赛房主可以维护对局规则");
            GameTestSupport.check(!HostCheck.isHostOrGod(watcherOp), "god 标签与 OP 权限均无法取得试赛房主管理权");
            GameTestSupport.check(!GameSetupService.rule(watcher, "godToolsEnabled", "false").ok(),
                    "试赛的带标签旁观者不能改规则");
            GameTestSupport.check(!GameSetupService.start(host).ok(), "旧开始按钮不能跳过试赛大厅");
            GameTestSupport.check(command(server, watcherOp, "worldbox setup diplo") == 0,
                    "试赛报名期间不能通过旧场景给旁观者发国家");
            GameTestSupport.check(!GodModeService.toggle(host.createCommandSourceStack(), false).ok(),
                    "旁观房主不能借关闭上帝视角切创造模式");

            int own = sim.foundPolity("参赛国", 0xFF436AE0);
            int rival = sim.foundPolity("其他国", 0xFFAB4231);
            int stale = sim.foundPolity("旧绑定", 0xFF518854);
            sim.foundCityForce(own, 96, 96, 20, "参赛城");
            sim.foundCityForce(rival, 400, 400, 20, "对手城");
            sim.foundCityForce(stale, 96, 400, 20, "旧城");
            sim.bindPlayerPolity(entrant.getUUID().toString(), own);
            sim.bindPlayerPolity(watcher.getUUID().toString(), stale);
            state.setParticipants(List.of(entrant.getUUID()));
            var send = DiplomacyActionPayload.ofSend(rival, MailType.THREAT, "权限测试");
            GameTestSupport.check(!DiplomacyService.handle(entrant, send).ok(),
                    "正式参战者也要等对局开始才能发信");
            state.setPhase(GamePhase.RUNNING);
            GameTestSupport.check(!GodPermissions.panelAllowed(server, watcher),
                    "共享动作、god 标签和旧国家绑定都不开放试赛上帝面板");
            GameTestSupport.check(!GodPermissions.allowed(watcherOp, GodActionKind.DISASTER_FIRE),
                    "OP 旁观者不能发动试赛灾害");
            GameTestSupport.check(!GodPermissions.allowed(server.createCommandSourceStack()),
                    "无玩家身份的来源不能使用试赛上帝工具");
            GameTestSupport.check(!GodPermissions.allowed(server, host, GodActionKind.DISASTER_FIRE),
                    "开赛后旁观房主仍然没有世界干预权");
            GameTestSupport.check(!DiplomacyService.handle(watcher, send).ok() && sim.inbox(rival).isEmpty(),
                    "有旧绑定的旁观者也不能发信");
            var advisorSend = new AiActionPayload(1, AiActionService.KIND_SEND_MAIL,
                    List.of(Integer.toString(rival), "threat", "参谋权限测试", AiActionService.CONFIRMED));
            GameTestSupport.check(!AiActionService.handle(server, watcher, advisorSend).ok() && sim.inbox(rival).isEmpty(),
                    "有旧绑定的旁观者也不能经参谋发信");
            GameTestSupport.check(DiplomacyService.handle(entrant, send).ok() && sim.inbox(rival).size() == 1,
                    "本局参战者可以代表自己的国家发信");
            GameTestSupport.check(GodPermissions.allowed(server, entrant, GodActionKind.ORDER_EXPAND),
                    "普通参战者可下本国军令");
            GameTestSupport.check(!GodPermissions.allowed(server, entrant, GodActionKind.DISASTER_FIRE),
                    "普通参战者没有世界工具权");
            GameTestSupport.check(!SettleService.settle(entrant.createCommandSourceStack(), 0, 0, "", rival).ok(),
                    "能下国家命令的参战者也不能派别国的开拓队");
            long mail = sim.inbox(rival).getFirst().id;
            sim.bindPlayerPolity(host.getUUID().toString(), rival);
            state.setParticipants(List.of(entrant.getUUID(), host.getUUID()));
            GameTestSupport.check(GodPermissions.allowed(server, host, GodActionKind.DISASTER_FIRE),
                    "参战的房主在开卡后可用世界工具");
            GameTestSupport.check(!GodPermissions.allowed(server, host, GodActionKind.VIEW_GOD_OFF),
                    "当前未旁观的房主没有退出旁观动作");
            entrant.setGameMode(GameType.SPECTATOR);
            GameTestSupport.check(!GodPermissions.panelAllowed(server, entrant)
                            && !GodModeService.toggle(entrant.createCommandSourceStack(), false).ok(),
                    "普通参战者进入旁观后不能借上帝面板切创造模式");
            entrant.setGameMode(GameType.CREATIVE);
            GameTestSupport.check(command(server, entrant.createCommandSourceStack().withPermission(4),
                    "worldbox diplo respond " + mail + " reject " + rival) == 0,
                    "带 OP 的参战者不能代另一国答复");
            var hostSource = host.createCommandSourceStack();
            GameTestSupport.check(GodModeService.toggle(hostSource, true).ok() && host.isSpectator(),
                    "参战房主可以进入旁观视角");
            GameTestSupport.check(!GodPermissions.allowed(server, host, GodActionKind.ORDER_EXPAND)
                            && !GodPermissions.allowed(server, host, GodActionKind.DISASTER_FIRE),
                    "参战房主在旁观中不能使用国家军令或世界工具");
            var advisorWhileWatching = AiActionService.handle(server, host, sim, advisorSend);
            GameTestSupport.check(!advisorWhileWatching.ok() && advisorWhileWatching.message().contains("旁观"),
                    "已有本国的旁观玩家不能通过军师发信");
            GameTestSupport.check(!DiplomacyService.handle(host,
                            DiplomacyActionPayload.ofSend(own, MailType.THREAT, "旁观期间")).ok(),
                    "已有本国的旁观玩家不能通过外交面板发信");
            GameTestSupport.check(command(server, host.createCommandSourceStack(),
                    "worldbox diplo respond " + mail + " reject " + rival) == 0,
                    "已有本国的旁观玩家不能通过命令答复");
            GameTestSupport.check(GameSetupService.rule(host, "godToolsEnabled", "false").ok(),
                    "旁观房主可以关闭对局的世界工具规则卡");
            for (GodActionKind kind : GodActionKind.values()) {
                GameTestSupport.check(GodPermissions.allowed(server, host, kind) == (kind == GodActionKind.VIEW_GOD_OFF),
                        "关卡后旁观房主的权限仅保留退出视角：" + kind);
            }
            GameTestSupport.check(GodPermissions.panelAllowed(server, host)
                            && GodActionService.apply(host, GodActionKind.VIEW_GOD_OFF).ok() && !host.isSpectator(),
                    "关卡后旁观房主可从面板退出并恢复下令");
            GameTestSupport.check(!GodPermissions.panelAllowed(server, host),
                    "退出旁观后，关闭的规则卡继续限制房主的世界工具面板");
            GameTestSupport.check(command(server, host.createCommandSourceStack(),
                    "worldbox diplo respond " + mail + " reject " + rival) == 1,
                    "收信国退出旁观后可以自行答复");
        } finally {
            GameService.resetForTesting(server);
            SimHost.clearSaved(server);
            SimHost.reset(server);
            SandboxParams.set(previous);
        }
        helper.succeed();
    }

    private static int command(MinecraftServer server, CommandSourceStack source, String command) {
        try {
            return server.getCommands().getDispatcher().execute(command, source.withSuppressedOutput());
        } catch (CommandSyntaxException e) {
            throw new AssertionError("试赛权限测试里的命令解析失败：" + command, e);
        }
    }

    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level, String name) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), name);
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }
}
