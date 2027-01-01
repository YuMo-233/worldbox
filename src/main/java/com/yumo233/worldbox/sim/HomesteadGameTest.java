package com.yumo233.worldbox.sim;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.HeightmapTerrainSource;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class HomesteadGameTest {
    @GameTest(template = "empty", timeoutTicks = 900, batch = "homestead")
    public static void settlers_find_farmable_land_without_orders(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(512));
        try {
            long seed = 44620261210L;
            SandboxLevels.rebuild(server, seed);
            var level = SandboxLevels.level(server);
            var map = new HeightmapTerrainSource(level).buildHeightmap(512, SandboxParams.SEA_LEVEL);
            var terrain = new HeightmapTerrain(map);
            var sim = new SandboxSim(seed, 512, terrain);
            sim.setTrialFrontier(true);
            sim.setHomesteadCheck((x,z,n) -> SetupService.homesteadSuitable(level, sim, x, z, n));
            sim.setMarchSpeed(8);
            int nation = sim.foundPolity("西岸", 0xff008833);
            sim.bindPlayerPolity("player", nation);
            int id = 0;
            for (int z = 160; z <= 352 && id == 0; z += 4) {
                for (int x = 160; x <= 352; x += 4) {
                    if (!terrain.isSettleable(x, z) || terrain.siteResources(x, z).waterDistance() < 1) continue;
                    id = sim.foundCityForce(nation, x, z, 96, "西京");
                    break;
                }
            }
            helper.assertTrue(id > 0, "测试母城需在近水陆地，海平面 " + map.seaLevel());
            for (int i = 0; i < 100 && sim.cities().size() == 1; i++) {
                // 供粮隔离饥荒影响，出发、选址、行军和落户都走正常日结。
                sim.deliverFood(id, 100, false);
                sim.tick();
            }
            var news = sim.drainFrontierNotices();
            helper.assertTrue(sim.cities().size() == 2 && news.stream().anyMatch(n -> n.message().contains("建起了")),
                    "应在真实地形找到能种田的新家，日期 " + sim.day() + "，消息 " + news);
            com.mojang.logging.LogUtils.getLogger().info("[worldbox] 自主迁居第 {} 天 {}", sim.day(), news);
        } finally {
            SandboxParams.set(previous);
            SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        }
        helper.succeed();
    }
}
