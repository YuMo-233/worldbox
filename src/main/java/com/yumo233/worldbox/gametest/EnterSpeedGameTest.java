package com.yumo233.worldbox.gametest;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.command.EnterSpeedPolicy;
import com.yumo233.worldbox.command.WorldBoxCommands;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameRules;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/**
 * 门禁 G323：进沙盘后模拟核心跑在「能动」的速度上（Item 323）。
 *
 * <p>原来 {@code /worldbox enter} 只负责把人搬过去和发高度图，不碰模拟核心的速度，模拟核心默认
 * 从暂停起步，于是进来就是一张不动的地图。这里断言三件事：</p>
 * <ol>
 *   <li>从 0 起步落默认档，速度 {@code > 0}；</li>
 *   <li>进入前已有非零速度 → 原样保留，不被默认档覆盖；</li>
 *   <li>对局在选点中 / 已结束（GameService 每节拍压回 0）→ 不假写速度，回执如实说暂停。</li>
 * </ol>
 *
 * <p>为什么不跑整条 {@code /worldbox enter}：enter 会给玩家发高度图 payload，而 GameTest 里
 * 造得出的玩家都挂在没有协商过协议的假连接上，NeoForge 的 {@code send} 会直接抛
 * {@code Payload worldbox:sandbox_heightmap may not be sent to the client!}（与 TravelGameTest
 * 注释里 yumoai:node_query 同一个坑）。所以这里直接调 enter 里落速度的那一步
 * {@code WorldBoxCommands.appendEnterSpeed}，用假命令源收回执。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class EnterSpeedGameTest {

    @GameTest(template = "empty", batch = "item323", timeoutTicks = 900)
    public void enterFromPausedSpeedBecomesRunnable(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        GameService.resetForTesting(server);
        SimControl sim = SimHost.control(server);
        GameTestSupport.check(sim != null, "模拟核心没建出来，无法断言速度");
        int savedSpeed = sim.speed();
        try {
            sim.setSpeed(0);
            GameTestSupport.FakeSource source = GameTestSupport.fakeSource(helper.getLevel(), server, Vec3.ZERO);
            WorldBoxCommands.appendEnterSpeed(source.stack(), "已进入世界盒子沙盘");
            GameTestSupport.check(sim.speed() > 0,
                    "enter 之后模拟核心速度该 > 0，实际是 " + sim.speed());
            GameTestSupport.check(sim.speed() == GameRules.GLOBAL_SPEED_DEFAULT,
                    "enter 应落默认档 " + GameRules.GLOBAL_SPEED_DEFAULT + "，实际是 " + sim.speed());
            String receipt = String.join("\n", source.recorder().messages());
            GameTestSupport.check(receipt.contains("已进入世界盒子沙盘")
                            && receipt.contains("速度") && receipt.contains(EnterSpeedPolicy.describe(GameRules.GLOBAL_SPEED_DEFAULT)),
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
        SimControl sim = SimHost.control(server);
        GameTestSupport.check(sim != null, "模拟核心没建出来，无法断言速度");
        int savedSpeed = sim.speed();
        try {
            sim.setSpeed(8);
            GameTestSupport.FakeSource source = GameTestSupport.fakeSource(helper.getLevel(), server, Vec3.ZERO);
            WorldBoxCommands.appendEnterSpeed(source.stack(), "已进入世界盒子沙盘");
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
        SimControl sim = SimHost.control(server);
        GameTestSupport.check(sim != null, "模拟核心没建出来，无法断言速度");
        int savedSpeed = sim.speed();
        GamePhase savedPhase = GameService.state(server).phase();
        try {
            sim.setSpeed(0);
            GameService.state(server).setPhase(GamePhase.PLACING);
            GameTestSupport.FakeSource source = GameTestSupport.fakeSource(helper.getLevel(), server, Vec3.ZERO);
            WorldBoxCommands.appendEnterSpeed(source.stack(), "已进入世界盒子沙盘");
            GameTestSupport.check(sim.speed() == 0,
                    "选点中阶段 GameService 压时间，enter 不该假写速度，实际是 " + sim.speed());
            String receipt = String.join("\n", source.recorder().messages());
            GameTestSupport.check(receipt.contains("暂停"),
                    "选点中进入时回执该如实说暂停，实际是：" + receipt);
            GameTestSupport.logLine("item323.enter_while_paused", "speed=" + sim.speed() + " receipt=" + receipt);
            helper.succeed();
        } finally {
            GameService.state(server).setPhase(savedPhase);
            sim.setSpeed(savedSpeed);
        }
    }
}