package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameSavedData;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.Stance;
import java.util.List;
import java.util.UUID;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.nbt.CompoundTag;
import net.minecraft.server.MinecraftServer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_ending")
@PrefixGameTestTemplate(false)
public class SoloUnificationGameTest {
    @GameTest(template = "empty", timeoutTicks = 600, batch = "living_civilizations_solo_unification")
    public static void solo_round_continues_after_unification_and_reload(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxParams previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(1024));
        try {
            reset(server);
            helper.assertTrue(SandboxLevelFixture.get(server) != null, "沙盘维度应就绪");
            var state = GameService.state(server);
            UUID player = UUID.fromString("00000000-0000-0000-0000-000000000001");
            state.setParticipants(List.of(player));
            state.setPhase(GamePhase.RUNNING);
            helper.assertTrue(GameService.setRule(server, "maxGameDays", "0").ok(), "单人局应可不设时限");
            var sim = SimHost.startEmpty(server);
            helper.assertTrue(sim != null && sim.size() == 1024, "应创建固定尺寸的单人棋盘");
            sim.setSpeed(1);
            int center = sim.size() / 2;
            int playerPolity = sim.foundPolity("甲国", 0xFFFF0000);
            int rival = sim.foundPolity("乙国", 0xFF0000FF);
            int sourceId = sim.foundCityForce(playerPolity, center - 256, center, 200, "甲城");
            int targetId = sim.foundCityForce(rival, center + 256, center, 20, "乙城");
            helper.assertTrue(sourceId > 0 && targetId > 0, "两国都应有首都");
            sim.bindPlayerPolity(player.toString(), playerPolity);
            var target = sim.city(targetId);
            sim.city(sourceId).troops = 160;
            target.troops = 1;
            sim.setStance(playerPolity, rival, Stance.WAR);
            var attack = sim.orderPolityAttack(playerPolity, rival, targetId, sourceId);
            helper.assertTrue(attack.success() && attack.armyId() > 0, "单人王国应能派兵攻打对手");
            // 从城边开始，让正式日结完成抵达、攻城和灭国。
            var army = sim.army(attack.armyId());
            army.x = target.x - 1;
            army.z = target.z;

            helper.assertTrue(SimHost.advance(server, 1) == 1, "应结算攻城日");
            GameService.tick(server);
            GameService.tick(server);
            helper.assertTrue(sim.polity(rival) == null && sim.polities().size() == 1
                    && target.polityId == playerPolity, "最后一个对手应在失去首都后灭亡");
            helper.assertTrue(GameService.phase(server) == GamePhase.RUNNING && sim.ending() == null
                    && sim.speed() == 1, "统一后原局应保持进行和原速度");
            helper.assertTrue(GameService.survivorAnnouncementCount(server) == 1, "统一应只公告一次");

            long unifiedDay = sim.day();
            helper.assertTrue(SimHost.saveNow(server) >= 2, "应保存统一后的两座城市");
            var data = GameSavedData.get(server).save(new CompoundTag(), server.registryAccess());
            var restoredState = GameSavedData.load(data, server.registryAccess()).state();
            helper.assertTrue(restoredState.phase() == GamePhase.RUNNING && restoredState.survivorAnnounced(),
                    "对局存档应保留进行阶段及已公告标记");
            SimHost.reset(server);
            var restored = SimHost.get(server);
            helper.assertTrue(restored != null && restored.day() == unifiedDay && restored.speed() == 1,
                    "重载模拟后应保留统一时的日期和速度");
            helper.assertTrue(restored.polity(rival) == null && restored.city(targetId) != null
                    && restored.city(targetId).polityId == playerPolity
                    && restored.playerPolityId(player.toString()) == playerPolity,
                    "重载后应保留攻下的城池、灭国结果和玩家归属");
            helper.assertTrue(SimHost.advance(server, 2) == 2 && restored.day() == unifiedDay + 2,
                    "统一后的存档应能继续结算模拟日");
            GameService.tick(server);
            helper.assertTrue(GameService.phase(server) == GamePhase.RUNNING && restored.ending() == null
                    && restored.speed() == 1 && GameService.survivorAnnouncementCount(server) == 1,
                    "续局应保持进行且不重复公告");
        } finally {
            reset(server);
            SandboxParams.set(previous);
        }
        helper.succeed();
    }

    private static void reset(MinecraftServer server) {
        GameService.resetForTesting(server);
        SimHost.clearSaved(server);
        SimHost.reset(server);
    }
}
