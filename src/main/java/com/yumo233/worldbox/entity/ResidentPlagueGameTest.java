package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.gametest.EntityTickFixture;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentPlagueGameTest {

    @GameTest(template = "empty", batch = "resident_plague", timeoutTicks = 1200)
    public static void plagueDeathsKeepRosterAndGarrisonInSync(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var level = SandboxLevelFixture.get(server);
        helper.assertTrue(level != null, "沙盘维度已准备");
        int center = 256 + 9;
        var feet = new BlockPos(center, 155, center);
        var chunk = new ChunkPos(feet);
        var chunks = level.getChunkSource();
        chunks.addRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, chunk, 3, chunk);
        boolean forced = level.setChunkForced(chunk.x, chunk.z, true);
        level.getChunk(chunk.x, chunk.z);
        Runnable unload = () -> {
            chunks.removeRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, chunk, 3, chunk);
            if (forced) level.setChunkForced(chunk.x, chunk.z, false);
        };
        EntityTickFixture.ready(helper, level, feet, unload, () -> {
            try {
                verifyPlagueDeaths(helper, level, feet);
            } finally {
                unload.run();
            }
            helper.succeed();
        });
    }

    private static void verifyPlagueDeaths(GameTestHelper helper, ServerLevel level, BlockPos feet) {
        var server = level.getServer();
        try {
            var sim = SimHost.startEmpty(server);
            helper.assertTrue(sim != null, "沙盘模拟核心已准备");
            int polity = sim.foundPolity("瘟疫试验国", 0xff884433);
            var city = sim.city(sim.foundCityForce(polity, feet.getX(), feet.getZ(), 20, "瘟疫试验城"));
            var roster = sim.residentsOf(city.id);
            Resident near = roster.getFirst();
            Resident far = roster.getLast();
            near.duty = ResidentDuty.SOLDIER;
            far.duty = ResidentDuty.SOLDIER;
            int before = city.population;
            city.troops = 2;

            var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            body.setResidentId(near.id);
            body.setCityId(city.id);
            body.setDuty(near.duty);
            body.setRaceKey(sim.polity(polity).race);
            body.setPos(city.x + 0.5, feet.getY(), city.z + 0.5);
            try {
                helper.assertTrue(ResidentEntityService.addSpawn(level, sim, near, body), "近景士兵接管真身");
                helper.assertTrue(sim.nearby().residentEntityId(near.id) == body.getId()
                        && level.getEntity(body.getId()) == body, "近景士兵可按认领编号从世界查到");
                helper.assertTrue(sim.nearby().residentEntityId(far.id) == 0, "远景士兵只在名册里");
                var ledger = ResidentDeaths.get(server);
                var previousNear = ledger.get(near.id);
                var previousFar = ledger.get(far.id);

                helper.assertTrue(ResidentDeathHandler.killByPlague(level, sim, near.id) && body.isDeadOrDying(),
                        "近景士兵走原版死亡链并成功摘册");
                helper.assertTrue(sim.resident(near.id) == null && city.population == before - 1 && city.troops == 1,
                        "近景士兵死亡当场各扣一人和一份驻军");
                var nearDeath = ledger.get(near.id);
                helper.assertTrue(nearDeath != null && nearDeath != previousNear, "近景死亡新增一条账本记录");
                body.discard();
                helper.assertTrue(ledger.get(near.id) == nearDeath && city.troops == 1,
                        "真身随后退场不重复记账或扣驻军");

                helper.assertTrue(ResidentDeathHandler.killByPlague(level, sim, far.id), "远景士兵成功摘册");
                helper.assertTrue(sim.resident(far.id) == null && city.population == before - 2 && city.troops == 0,
                        "远景士兵死亡当场各扣一人和一份驻军");
                var farDeath = ledger.get(far.id);
                helper.assertTrue(farDeath != null && farDeath != previousFar, "远景死亡新增一条账本记录");
                for (var death : java.util.List.of(nearDeath, farDeath)) {
                    helper.assertTrue(death.cityId() == city.id && death.day() == sim.day()
                            && death.duty().equals("SOLDIER") && death.cause().equals("plague")
                            && death.killer().isEmpty(), "近景和远景的账本字段应使用同一口径");
                }
                helper.assertTrue(!ResidentDeathHandler.killByPlague(level, sim, far.id)
                        && ledger.get(far.id) == farDeath, "已死亡的远景士兵不会被再次记为瘟疫死亡");
            } finally {
                body.discard();
            }
        } finally {
            SimHost.reset(server);
            SimHost.control(server);
        }
    }
}
