package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sim.SimEnding;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class LivingCivilizationsEndingGameTest {
    @GameTest(template = "empty", timeoutTicks = 600, batch = "living_civilizations_time_limit")
    public static void open_round_can_resume_after_time_limit(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        try {
            SandboxSim sim = startRound(helper, server, 20);
            helper.assertTrue(SimHost.jump(server, 90) == 20, "跳时应在第 20 天停止");
            helper.assertTrue(sim.day() == 20 && sim.speed() == 0 && sim.pendingJumpDays() == 0,
                    "时限应暂停并清空未执行的跳时");
            helper.assertTrue(sim.ending() == null && GameService.phase(server) == GamePhase.RUNNING,
                    "时限只暂停，阶段仍进行中");
            var pausedSave = SimHost.savedState(server);
            helper.assertTrue(pausedSave != null && pausedSave.day == 20 && pausedSave.speed == 0,
                    "到达时限应立即保存暂停的模拟");

            SimHost.reset(server);
            sim = SimHost.get(server);
            helper.assertTrue(sim != null && sim.day() == 20 && sim.speed() == 0, "限时暂停应可恢复");
            helper.assertTrue(sim.polities().isEmpty() && sim.cities().isEmpty(), "重载应保留空局");
            helper.assertTrue(GameService.resume(server).ok(), "房主应能恢复续玩");
            SimHost.reset(server);
            sim = SimHost.get(server);
            helper.assertTrue(sim != null && sim.speed() > 0, "续玩速度应进存档");
            helper.assertTrue(SimHost.advance(server, 2) == 2 && sim.day() == 22, "恢复后时间应继续");
            GameService.tick(server);
            helper.assertTrue(sim.ending() == null && sim.speed() > 0, "经过上限后应保持续玩");
            helper.assertTrue(GameService.timeLimitPauseCount(server) == 1
                    && GameService.timeLimitAnnouncementCount(server) == 1, "本局时限只暂停并公告一次");
        } finally {
            reset(server);
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 600, batch = "living_civilizations_competitive_ending")
    public static void competitive_round_still_settles_at_time_limit(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        try {
            SandboxSim sim = startRound(helper, server, 2);
            GameService.state(server).setParticipants(List.of(UUID.randomUUID(), UUID.randomUUID()));
            int center = sim.size() / 2;
            for (int offset : new int[]{-64, 64}) {
                int polity = sim.foundPolity("竞赛国" + offset, 0xFFFF0000);
                sim.foundCityForce(polity, center + offset, center, 150, "竞赛城" + offset);
            }
            helper.assertTrue(SimHost.advance(server, 5) == 2, "竞技局应在时限日停止");
            helper.assertTrue(sim.ending() != null && sim.ending().kind() == SimEnding.Kind.TIME_UP,
                    "竞技时限应按排行榜产生结局");
            GameService.tick(server);
            helper.assertTrue(GameService.phase(server) == GamePhase.ENDED && sim.speed() == 0,
                    "竞技时限应结束本局");
            helper.assertTrue(!GameService.resume(server).ok(), "竞技结局禁止续玩");
        } finally {
            reset(server);
        }
        helper.succeed();
    }

    private static SandboxSim startRound(GameTestHelper helper, MinecraftServer server, int limit) {
        helper.assertTrue(SandboxLevelFixture.get(server) != null, "沙盘维度应就绪");
        reset(server);
        SandboxSim sim = SimHost.startEmpty(server);
        if (sim == null) throw new AssertionError("沙盘未初始化");
        GameService.state(server).setPhase(GamePhase.RUNNING);
        helper.assertTrue(GameService.setRule(server, "maxGameDays", Integer.toString(limit)).ok(), "应可修改时限");
        sim.setSpeed(1);
        return sim;
    }

    private static void reset(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
    }
}
