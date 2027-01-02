package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine")
@PrefixGameTestTemplate(false)
public final class CivicQuarryGameTest {
    private static final int CENTER = 256;
    private static final long SEED = 44620261210L;

    @GameTest(template = "empty", batch = "trial_quarry", timeoutTicks = 160)
    public static void civic_quarry_keeps_cover_and_credits_one_removed_rock(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previousParams = SandboxParams.get();
        var previousLevel = SandboxLevels.level(server);
        long previousSeed = previousLevel == null ? 0L : previousLevel.getSeed();
        try {
            SandboxParams.set(new SandboxParams(CENTER + 256));
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            ServerLevel level = SandboxLevels.level(server);
            int cityX = CENTER - 17;
            int cityZ = CENTER - 10;
            for (int cx = (cityX - 16) >> 4; cx <= (cityX + 16) >> 4; cx++) {
                for (int cz = (cityZ - 16) >> 4; cz <= (cityZ + 16) >> 4; cz++) level.getChunk(cx, cz);
            }
            SandboxSim sim = SimHost.startEmpty(server);
            sim.setTrialFrontier(true);
            int owner = sim.foundPolity("采石测试国", 0xff336699);
            int cityId = sim.foundCityForce(owner, cityX, cityZ, 20, "采石测试城");
            var city = sim.city(cityId);
            var book = sim.civic();
            var area = grasslandSite(level, sim, city);
            helper.assertTrue(area != null, "主图首都附近应有可采浅石的未改动草地。");
            var job = book.post(city, CivicJob.Kind.STONE, area, true, true);
            helper.assertTrue(CivicHarvest.locate(level, sim, city, job), "主图首都空旷草地应有可采浅石。" + job.reason);
            var rock = new BlockPos(job.x, job.y, job.z);
            var feet = new BlockPos(job.footX, job.footY, job.footZ);
            var survey = new HarvestSite.Survey(level, city, sim, job.id);
            var cover = new BlockPos(job.x, survey.naturalTop(job.x, job.z), job.z);
            helper.assertTrue(cover.getY() - rock.getY() == 4 && HarvestSite.stone(level.getBlockState(rock))
                    && survey.naturalSurface(feet.below()) && HarvestSite.standable(level, feet),
                    "应选择草地真实石层，工人在相邻地表站立。");
            var soil = level.getBlockState(cover);
            var support = level.getBlockState(rock.below());
            var beside = rock.east();
            var wall = level.getBlockState(beside);
            int stock = city.stone;
            var person = sim.residentsOf(cityId).getFirst();
            job.locked = true;
            helper.assertTrue(book.claim(job, person.id), "同城居民应能领采石单。");
            book.change(job, CivicJob.Stage.WORKING, "");
            job.lastX = feet.getX() + 0.5;
            job.lastY = feet.getY();
            job.lastZ = feet.getZ() + 0.5;

            city.stone = GatherTrip.MATERIAL_CAPACITY;
            helper.assertTrue(CivicHarvest.take(level, sim, city, job) == 0 && job.reason.contains("仓位不足")
                            && HarvestSite.stone(level.getBlockState(rock)) && job.sourceBlocks.length == 0,
                    "满仓应保留原岩和空手状态。");
            city.stone = stock;

            level.setBlock(beside, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(CivicHarvest.take(level, sim, city, job) == 0, "采石前应重查水体变化。");
            level.setBlock(beside, Blocks.AIR.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(CivicHarvest.take(level, sim, city, job) == 0, "浅石旁通向空腔时应放弃采石。");
            level.setBlock(beside, wall, Block.UPDATE_ALL);
            helper.assertTrue(HarvestSite.stone(level.getBlockState(rock)) && job.sourceBlocks.length == 0,
                    "安全复检失败时不得动石料或写入来源凭证。");

            job.amount = CivicHarvest.take(level, sim, city, job);
            helper.assertTrue(job.amount == 1 && level.getBlockState(rock).isAir() && job.sourceBlocks.length == 1
                    && job.sourceBlocks[0] == rock.asLong() && level.getBlockState(cover) == soil
                    && level.getBlockState(rock.below()) == support && city.stone == stock && book.town(cityId).stone == 0,
                    "浅层采石只扣一个石格，保留土层和底部支撑，采下后只记在途。");
            book.change(job, CivicJob.Stage.RETURNING, "");
            job.verifySource = true;
            helper.assertTrue(CivicRecovery.reconcile(level, sim, job) == CivicRecovery.Verification.VERIFIED,
                    "采后的实际空格应能核验在途来源。");
            job.verifySource = false;
            helper.assertTrue(CivicRecovery.deposit(sim, city, job) == 1 && CivicRecovery.deposit(sim, city, job) == 0
                    && job.delivered == 1 && city.stone == stock + 1 && book.town(cityId).stone == 1,
                    "使用返仓结算接口时，一份真石料只入库一次。");
            helper.assertTrue(!CivicHarvest.locate(level, sim, city, job), "同一空格不得重复开采。");
        } finally {
            SimHost.reset(server);
            SandboxParams.set(previousParams);
            SandboxLevels.rebuild(server, previousSeed);
        }
        helper.succeed();
    }

    private static CivicArea grasslandSite(ServerLevel level, SandboxSim sim, City city) {
        var survey = new HarvestSite.Survey(level, city, sim);
        var probe = new CivicJob();
        probe.cityId = city.id;
        probe.owner = city.polityId;
        probe.kind = CivicJob.Kind.STONE;
        probe.automatic = true;
        for (int x = city.x - 12; x <= city.x + 12; x++) {
            for (int z = city.z - 12; z <= city.z + 12; z++) {
                BlockPos cover = new BlockPos(x, survey.naturalTop(x, z), z);
                if (!level.getBlockState(cover).is(Blocks.GRASS_BLOCK) || HarvestSite.shallowRock(survey, cover) == null) continue;
                probe.area = new CivicArea("NEAR", x, z, x, z);
                if (CivicHarvest.locate(level, sim, city, probe)) return probe.area;
            }
        }
        return null;
    }
}
