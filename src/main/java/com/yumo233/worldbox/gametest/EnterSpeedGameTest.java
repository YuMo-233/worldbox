package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.authlib.GameProfile;

import io.netty.channel.embedded.EmbeddedChannel;

import net.minecraft.commands.CommandSource;
import net.minecraft.commands.CommandSourceStack;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.network.Connection;
import net.minecraft.network.chat.Component;
import net.minecraft.network.protocol.PacketFlow;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.server.network.ServerGamePacketListenerImpl;
import net.minecraft.world.phys.Vec2;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sim.SandboxSim;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 门禁 G323：{@code /worldbox enter} 进沙盘后模拟核心跑在「能动」的默认速度上。
 *
 * <p>原来进沙盘只负责把人搬过去和发高度图，不碰模拟核心的速度，模拟核心默认从暂停起步，
 * 于是进来就是一张不动的地图。这里断言三件事：</p>
 * <ol>
 *   <li>从 0 起步进入沙盘 → 落默认档，速度 {@code > 0}；</li>
 *   <li>进入前已有非零速度 → 原样保留，不被默认档覆盖；
 *   <li>对局在选点中 / 已结束（GameService 每节拍压回 0）→ 不假写速度，回执如实说暂停。</li>
 * </ol>
 *
 * <p>每条用例只改相位和速度，不碰取图口径；收尾把相位与速度复位，免得污染同批次别的用例。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class EnterSpeedGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    @GameTest(template = "empty", batch = "item323", timeoutTicks = 900)
    public void enterFromPausedSpeedBecomesRunnable(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameService.resetForTesting(server);
        SandboxSim sim = SimHost.get(server);
        GameTestSupport.check(sim != null, "模拟核心没建出来，无法断言速度");
        int savedSpeed = sim.speed();
        try {
            sim.setSpeed(0);
            ServerPlayer player = detachedPlayer(server, server.overworld());
            List<String> messages = runEnter(server, server.overworld(), player);
            GameTestSupport.check(sim.speed() > 0,
                    "enter 之后模拟核心速度该 > 0，实际是 " + sim.speed());
            GameTestSupport.check(sim.speed() == GameRules.GLOBAL_SPEED_DEFAULT,
                    "enter 应落默认档 " + GameRules.GLOBAL_SPEED_DEFAULT + "，实际是 " + sim.speed());
            String receipt = String.join("\n", messages);
            GameTestSupport.check(receipt.contains("速度") && receipt.contains("500 ms"),
                    "enter 回执没说清当前速度，实际是：" + receipt);
            GameTestSupport.logLine("item323.enter_from_zero", "speed=" + sim.speed() + " receipt=" + receipt);
            helper.succeed();
        } finally {
            sim.setSpeed(savedSpeed);
        }
    }

    @GameTest(template = "empty", batch = "item323", timeoutTicks = 900)
    public void enterKeepsExistingNonZeroSpeed(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameService.resetForTesting(server);
        SandboxSim sim = SimHost.get(server);
        GameTestSupport.check(sim != null, "模拟核心没建出来，无法断言速度");
        int savedSpeed = sim.speed();
        try {
            sim.setSpeed(8);
            ServerPlayer player = detachedPlayer(server, server.overworld());
            runEnter(server, server.overworld(), player);
            GameTestSupport.check(sim.speed() == 8,
                    "进入前已有 8× 速度，enter 不该覆盖，实际是 " + sim.speed());
            GameTestSupport.logLine("item323.enter_keeps_speed", "speed=" + sim.speed());
            helper.succeed();
        } finally {
            sim.setSpeed(savedSpeed);
        }
    }

    @GameTest(template = "empty", batch = "item323", timeoutTicks = 900)
    public void enterDuringGamePauseStaysPaused(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameService.resetForTesting(server);
        SandboxSim sim = SimHost.get(server);
        GameTestSupport.check(sim != null, "模拟核心没建出来，无法断言速度");
        int savedSpeed = sim.speed();
        GamePhase savedPhase = GameService.state(server).phase();
        try {
            sim.setSpeed(0);
            GameService.state(server).setPhase(GamePhase.PLACING);
            ServerPlayer player = detachedPlayer(server, server.overworld());
            List<String> messages = runEnter(server, server.overworld(), player);
            GameTestSupport.check(sim.speed() == 0,
                    "选点中阶段 GameService 压时间，enter 不该假写速度，实际是 " + sim.speed());
            String receipt = String.join("\n", messages);
            GameTestSupport.check(receipt.contains("暂停"),
                    "选点中进入时回执该如实说暂停，实际是：" + receipt);
            GameTestSupport.logLine("item323.enter_while_paused", "speed=" + sim.speed() + " receipt=" + receipt);
            helper.succeed();
        } finally {
            GameService.state(server).setPhase(savedPhase);
            sim.setSpeed(savedSpeed);
        }
    }

    /** 用带假命令源的命令栈跑 {@code /worldbox enter}，玩家是真实 ServerPlayer，回话逐行收回来。 */
    private static List<String> runEnter(MinecraftServer server, ServerLevel level, ServerPlayer player) {
        GameTestSupport.Recorder recorder = new GameTestSupport.Recorder();
        CommandSourceStack stack = new CommandSourceStack(recorder, Vec3.ZERO, Vec2.ZERO, level,
                4, "enter-speed", Component.literal("enter-speed"), server, player);
        server.getCommands().performPrefixedCommand(stack, "worldbox enter");
        return recorder.messages();
    }

    /** 造一个不在玩家列表里的测试玩家（与 TravelGameTest 同一套路），放在给定维度。 */
    private static ServerPlayer detachedPlayer(MinecraftServer server, ServerLevel level) {
        GameProfile profile = new GameProfile(UUID.randomUUID(), "enter-speed-test");
        CommonListenerCookie cookie = CommonListenerCookie.createInitial(profile, false);
        ServerPlayer player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        Connection connection = new Connection(PacketFlow.SERVERBOUND);
        new EmbeddedChannel(connection);
        new ServerGamePacketListenerImpl(server, connection, player, cookie);
        return player;
    }
}
