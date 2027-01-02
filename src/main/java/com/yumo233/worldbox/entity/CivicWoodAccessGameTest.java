package com.yumo233.worldbox.entity;

import java.util.Arrays;

import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine")
@PrefixGameTestTemplate(false)
public final class CivicWoodAccessGameTest {
    private static final int CENTER = 256;
    private static final long SEED = 44620261210L;

    private CivicWoodAccessGameTest() {}

    @GameTest(template = "empty", batch = "trial_wood_access", timeoutTicks = 6000)
    public static void wood_job_loads_survey_and_cuts_unindexed_trunk(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previousParams = SandboxParams.get();
        var previousLevel = SandboxLevels.level(server);
        long previousSeed = previousLevel == null ? 0L : previousLevel.getSeed();
        Runnable cleanup = () -> {
            SimHost.reset(server);
            SandboxParams.set(previousParams);
            SandboxLevels.rebuild(server, previousSeed);
        };
        boolean scheduled = false;
        try {
            SandboxParams.set(new SandboxParams(CENTER + 256));
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            ServerLevel level = SandboxLevels.level(server);
            SandboxSim sim = SimHost.startEmpty(server);
            sim.setTrialFrontier(true);
            int owner = sim.foundPolity("采木测试国", 0xff336699);
            City city = sim.city(sim.foundCityForce(owner, CENTER - 17, CENTER - 10, 20, "采木测试城"));
            city.wood = 0;
            var town = sim.civic().manage(city);
            BlockPos site = uncachedLand(level, sim, city);
            var area = new CivicArea("NEAR", site.getX(), site.getZ(), site.getX(), site.getZ());
            var job = sim.civic().post(city, CivicJob.Kind.WOOD, area, true, true);
            town.stopWood = true;
            helper.assertTrue(!CivicHarvest.locate(level, sim, city, job) && !job.reason.contains("勘察"),
                    "停伐时自动工单不得发起林地勘察。");
            town.stopWood = false;
            helper.assertTrue(!CivicHarvest.locate(level, sim, city, job) && job.reason.contains("勘察")
                    && level.getChunkSource().getChunkNow(site.getX() >> 4, site.getZ() >> 4) == null,
                    "空白林地应请求异步加载，第一次探查不得同步加载或派工。");
            awaitSurvey(helper, level, sim, city, job, site, cleanup, 5800);
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    private static BlockPos uncachedLand(ServerLevel level, SandboxSim sim, City city) {
        var survey = new HarvestSite.Survey(level, city, sim);
        for (int dx = -80; dx <= 80; dx += 16) {
            for (int dz = -80; dz <= 80; dz += 16) {
                if (Math.max(Math.abs(dx), Math.abs(dz)) < 48) continue;
                int x = city.x + dx;
                int z = city.z + dz;
                if (level.getChunkSource().getChunkNow(x >> 4, z >> 4) == null
                        && sim.isSettleable(x, z) && sim.isSettleable(x + 1, z)) {
                    return new BlockPos(x, survey.naturalTop(x, z) + 1, z);
                }
            }
        }
        throw new AssertionError("固定种子需要一处远离城区、尚未加载的可通行样地。");
    }

    private static void awaitSurvey(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                    CivicJob job, BlockPos root, Runnable cleanup, int remaining) {
        helper.runAfterDelay(1, () -> {
            boolean scheduled = false;
            try {
                var chunk = new ChunkPos(root);
                if (!surveyLoaded(level, chunk)) {
                    helper.assertTrue(remaining > 0, "自动勘察应加载目标格和完整的外围核验区块。");
                    CivicHarvest.locate(level, sim, city, job);
                    awaitSurvey(helper, level, sim, city, job, root, cleanup, remaining - 1);
                    scheduled = true;
                    return;
                }
                verifyHarvest(helper, level, sim, city, job, unindexedColumn(level, sim, city, chunk));
                helper.succeed();
            } finally {
                if (!scheduled) cleanup.run();
            }
        });
    }

    private static boolean surveyLoaded(ServerLevel level, ChunkPos center) {
        var chunks = level.getChunkSource();
        for (int x = center.x - 2; x <= center.x + 2; x++) {
            for (int z = center.z - 2; z <= center.z + 2; z++) {
                if (chunks.getChunkNow(x, z) == null) return false;
            }
        }
        return true;
    }

    private static BlockPos unindexedColumn(ServerLevel level, SandboxSim sim, City city, ChunkPos chunk) {
        long[] indexed = SandboxTreeIndex.indexedColumns(level, chunk.x, chunk.z);
        var survey = new HarvestSite.Survey(level, city, sim);
        // 根靠东边界，实际验证树冠与树旁站位时会读东侧区块。
        for (int x = chunk.getMaxBlockX() - 1; x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ() + 4; z <= chunk.getMaxBlockZ() - 4; z++) {
                long column = ((long) x << 32) | (z & 0xffffffffL);
                if (Math.abs(x - city.x) <= HarvestSite.SEARCH_RADIUS && Math.abs(z - city.z) <= HarvestSite.SEARCH_RADIUS
                        && sim.isSettleable(x, z) && sim.isSettleable(x + 1, z)
                        && Arrays.stream(indexed).noneMatch(value -> value == column)) {
                    return new BlockPos(x, survey.naturalTop(x, z) + 1, z);
                }
            }
        }
        throw new AssertionError("样地需要一列未进入远景索引、可站立的干地。");
    }

    private static void verifyHarvest(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                      CivicJob job, BlockPos root) {
        for (BlockPos pos : BlockPos.betweenClosed(root.offset(-2, 0, -2), root.offset(2, 5, 2))) {
            level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
        }
        level.setBlock(root.below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        level.setBlock(root.east().below(), Blocks.GRASS_BLOCK.defaultBlockState(), 2);
        job.area = new CivicArea("NEAR", root.getX(), root.getZ(), root.getX(), root.getZ());
        helper.assertTrue(!CivicHarvest.locate(level, sim, city, job) && !CivicHarvest.awaitingWoodSurvey(job)
                && city.wood == 0, "区块就绪后空地勘察应结束，零库存不得凭空增加。");
        for (int y = 0; y < 3; y++) level.setBlock(root.above(y), Blocks.OAK_LOG.defaultBlockState(), 2);
        for (BlockPos pos : BlockPos.betweenClosed(root.offset(-1, 3, -1), root.offset(1, 3, 1))) {
            level.setBlock(pos, Blocks.OAK_LEAVES.defaultBlockState(), 2);
        }
        var chunk = new ChunkPos(root);
        helper.assertTrue(Arrays.stream(SandboxTreeIndex.indexedColumns(level, chunk.x, chunk.z))
                .noneMatch(column -> (int) (column >> 32) == root.getX() && (int) column == root.getZ()),
                "现场新增的树根列尚未进入远景索引。");
        var book = sim.civic();
        var competing = book.post(city, CivicJob.Kind.WOOD, job.area, false, false);
        competing.x = root.getX();
        competing.z = root.getZ();
        competing.locked = true;
        helper.assertTrue(!CivicHarvest.locate(level, sim, city, job), "其他工单已锁定的树不得争抢。");
        book.close(competing, false, "测试释放采集点");
        helper.assertTrue(CivicHarvest.locate(level, sim, city, job) && root.equals(new BlockPos(job.x, job.y, job.z)),
                "无需等待远景索引即可从已加载区块认出树根。" + job.reason);
        job.locked = true;
        helper.assertTrue(book.claim(job, sim.residentsOf(city.id).getFirst().id), "应由同城居民领单。");
        book.change(job, CivicJob.Stage.WORKING, "");
        job.amount = CivicHarvest.take(level, sim, city, job);
        helper.assertTrue(job.amount == 3 && level.getBlockState(root).isAir()
                && job.sourceBlocks.length == 3 && city.wood == 0, "采下实木时只记录在途凭证。");
        book.change(job, CivicJob.Stage.RETURNING, "");
        helper.assertTrue(CivicRecovery.deposit(sim, city, job) == 3 && city.wood == 3
                && CivicRecovery.deposit(sim, city, job) == 0, "木料在返仓结算时只入库一次。");
    }
}