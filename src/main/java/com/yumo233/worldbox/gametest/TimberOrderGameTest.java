package com.yumo233.worldbox.gametest;

import java.util.function.Consumer;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.entity.TimberOrder;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityPolicy;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimTerrain;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class TimberOrderGameTest {
    private static final int BOARD_SIZE = 512;
    private static final int CENTER = BOARD_SIZE / 2;

    private TimberOrderGameTest() {}

    @GameTest(template = "empty", timeoutTicks = 900, batch = "timber_order")
    public static void timber_order_harvests_nearby_trees_and_reports_stock(GameTestHelper helper) {
        withBoard(helper, level -> {
            SimControl sim = testSim();
            int polity = sim.foundPolity("本国", 0xFF123456);
            City city = sim.city(sim.foundCity(polity, CENTER + 7, CENTER + 7, 1, "木城"));
            city.policy = CityPolicy.DEFEND;
            city.food = 0;
            city.wood = 4090;
            ChunkPos chunk = new ChunkPos(city.x >> 4, city.z >> 4);
            clearGeneratedLogs(level, chunk);
            BlockPos near = tree(level, city.x, city.z);
            BlockPos next = tree(level, city.x + 5, city.z);
            BlockPos farther = tree(level, city.x, city.z + 6);
            indexFixture(level, chunk);

            String report = TimberOrder.run(level, sim, city);
            helper.assertTrue(report.contains("2 棵树") && report.contains("6 根原木")
                    && report.contains("4096") && city.wood == 4096, "回执应与实际入库一致：" + report);
            for (BlockPos root : new BlockPos[] {near, next}) {
                for (int i = 0; i < 3; i++) {
                    helper.assertTrue(level.getBlockState(root.above(i)).isAir(), "最近的两棵树应实际移除");
                }
            }
            helper.assertTrue(level.getBlockState(farther).is(Blocks.OAK_LOG), "入库空间用完后应保留下一棵");
            helper.assertTrue(city.food == 0 && city.policy == CityPolicy.DEFEND && sim.cities().size() == 1,
                    "守城和缺粮不应挡住伐木，也不应改城策或建新城");
            expectReject(helper, level, sim, city, "仓库装不下");
            helper.assertTrue(city.wood == 4096 && level.getBlockState(farther).is(Blocks.OAK_LOG),
                    "满仓重试应保留库存和剩下的树");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 900, batch = "timber_order")
    public static void timber_order_preserves_protected_and_far_trees(GameTestHelper helper) {
        withBoard(helper, level -> {
            SimControl sim = testSim();
            int polity = sim.foundPolity("本国", 0xFF123456);
            int foreign = sim.foundPolity("邻国", 0xFF654321);
            City city = sim.city(sim.foundCity(polity, CENTER + 7, CENTER + 7, 1, "木城"));
            sim.foundCity(foreign, city.x + 40, city.z, 1, "邻城");
            ChunkPos nearby = new ChunkPos(city.x >> 4, city.z >> 4);
            ChunkPos foreignChunk = new ChunkPos((city.x + 44) >> 4, city.z >> 4);
            ChunkPos far = new ChunkPos(city.x >> 4, (city.z + 64) >> 4);
            for (ChunkPos chunk : new ChunkPos[] {nearby, foreignChunk, far}) clearGeneratedLogs(level, chunk);
            BlockPos besideBuilding = tree(level, city.x, city.z);
            BlockPos building = besideBuilding.east();
            level.setBlock(building, Blocks.OAK_PLANKS.defaultBlockState(), 3);
            BlockPos abroad = tree(level, city.x + 44, city.z);
            BlockPos outOfRange = tree(level, city.x, city.z + 64);
            indexFixture(level, nearby, foreignChunk, far);

            int before = city.wood;
            expectReject(helper, level, sim, city, "没找到");
            helper.assertTrue(city.wood == before && level.getBlockState(building).is(Blocks.OAK_PLANKS),
                    "找不到合格树木时不应入库或碰建筑");
            for (BlockPos root : new BlockPos[] {besideBuilding, abroad, outOfRange}) {
                helper.assertTrue(level.getBlockState(root).is(Blocks.OAK_LOG), "受保护或超出范围的树必须保留");
            }

            level.removeBlock(building, false);
            String report = TimberOrder.run(level, sim, city);
            helper.assertTrue(report.contains("1 棵树") && city.wood == before + 3
                    && level.getBlockState(besideBuilding).isAir(), "去掉邻接建筑后应能采到这棵树");
            helper.assertTrue(level.getBlockState(abroad).is(Blocks.OAK_LOG)
                    && level.getBlockState(outOfRange).is(Blocks.OAK_LOG), "入库后仍应保留邻城和远处的树");
            expectReject(helper, level, sim, city, "没找到");
            helper.assertTrue(city.wood == before + 3, "树索引尚未刷新时重试也不能重复入库");
        });
    }

    @GameTest(template = "empty", timeoutTicks = 900, batch = "timber_order")
    public static void timber_order_trial_queues_directional_work_before_harvest(GameTestHelper helper) {
        withBoard(helper, level -> {
            SandboxSim sim = new SandboxSim(1L, BOARD_SIZE);
            sim.resetToEmpty();
            sim.setTrialFrontier(true);
            int polity = sim.foundPolity("本国", 0xFF123456);
            City city = sim.city(sim.foundCity(polity, CENTER + 7, CENTER + 7, 8, "木城"));
            ChunkPos chunk = new ChunkPos(city.x >> 4, city.z >> 4);
            clearGeneratedLogs(level, chunk);
            BlockPos east = tree(level, city.x + 5, city.z);
            BlockPos west = tree(level, city.x - 5, city.z);
            indexFixture(level, chunk);
            int before = city.wood;

            TimberOrder.run(level, sim, city, "派人去城东砍树");

            helper.assertTrue(sim.civic().jobs().size() == 1, "应登记一份伐木工单");
            CivicJob job = sim.civic().jobs().iterator().next();
            helper.assertTrue(job.cityId == city.id && job.owner == polity && job.kind == CivicJob.Kind.WOOD
                    && job.active() && !job.hasCargo(), "工单应归本城且尚未取得原木");
            helper.assertTrue(job.area.contains(east.getX(), east.getZ()) && !job.area.contains(west.getX(), west.getZ()),
                    "城东限制应保存在工单里");
            helper.assertTrue(city.wood == before && sim.armies().isEmpty(), "下单当下应保持库存，也不应出兵");
            for (BlockPos root : new BlockPos[] {east, west}) {
                for (int i = 0; i < 3; i++) {
                    helper.assertTrue(level.getBlockState(root.above(i)).is(Blocks.OAK_LOG), "到场前应保留原木");
                }
            }
        });
    }

    private static void expectReject(GameTestHelper helper, ServerLevel level, SimControl sim, City city, String reason) {
        try {
            TimberOrder.run(level, sim, city);
        } catch (IllegalArgumentException rejected) {
            helper.assertTrue(rejected.getMessage().contains(reason), "拒绝原因应清楚：" + rejected.getMessage());
            return;
        }
        helper.fail("伐木应被拒绝：" + reason);
    }

    private static SimControl testSim() {
        SimControl sim = SimHost.detachedSandbox(1L, BOARD_SIZE, SimTerrain.allLand());
        sim.resetToEmpty();
        sim.setSettleMinDistance(20);
        return sim;
    }

    private static void withBoard(GameTestHelper helper, Consumer<ServerLevel> test) {
        var server = helper.getLevel().getServer();
        SandboxParams previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(BOARD_SIZE));
        try {
            var rebuilt = SandboxLevels.rebuild(server, 44620261210L);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            test.accept(SandboxLevels.level(server));
        } finally {
            SandboxParams.set(previous);
            SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        }
        helper.succeed();
    }

    private static void clearGeneratedLogs(ServerLevel level, ChunkPos chunk) {
        level.getChunk(chunk.x, chunk.z);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = chunk.getMinBlockX(); x <= chunk.getMaxBlockX(); x++) {
            for (int z = chunk.getMinBlockZ(); z <= chunk.getMaxBlockZ(); z++) {
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
                for (int y = HarvestSiteGameTest.naturalTop(level, x, z) + 1; y < top; y++) {
                    if (level.getBlockState(pos.set(x, y, z)).is(BlockTags.LOGS)) {
                        level.setBlock(pos, Blocks.AIR.defaultBlockState(), 2);
                    }
                }
            }
        }
    }

    private static BlockPos tree(ServerLevel level, int x, int z) {
        BlockPos root = HarvestSiteGameTest.prepareGround(level, x, z, HarvestSiteGameTest.naturalTop(level, x, z));
        for (int i = 0; i < 3; i++) level.setBlock(root.above(i), Blocks.OAK_LOG.defaultBlockState(), 3);
        for (BlockPos leaf : BlockPos.betweenClosed(root.offset(-1, 3, -1), root.offset(1, 3, 1))) {
            level.setBlock(leaf, Blocks.OAK_LEAVES.defaultBlockState(), 3);
        }
        return root;
    }

    private static void indexFixture(ServerLevel level, ChunkPos... chunks) {
        SandboxTreeIndex.reset();
        for (ChunkPos chunk : chunks) SandboxTreeIndex.queueChunk(level, chunk);
        for (int i = 0; i < chunks.length; i++) SandboxTreeIndex.processPending();
    }
}
