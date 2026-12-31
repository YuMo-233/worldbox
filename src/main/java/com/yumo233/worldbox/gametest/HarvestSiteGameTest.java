package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.entity.HarvestSite;
import com.yumo233.worldbox.sandbox.SandboxTreeIndex;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** HarvestSite 的定向闭环测试，不启动客户端。 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class HarvestSiteGameTest {
    private HarvestSiteGameTest() {}

    @GameTest(template = "empty", timeoutTicks = 600, batch = "harvest_site")
    public static void natural_tree_is_found_and_removed(GameTestHelper helper) {
        ServerLevel level = sandbox(helper);
        int x = 128;
        int z = 128;
        int floor = naturalTop(level, x, z);
        BlockPos root = prepareGround(level, x, z, floor);
        for (int y = 0; y < 3; y++) level.setBlock(root.above(y), Blocks.OAK_LOG.defaultBlockState(), 3);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                if (Math.abs(dx) + Math.abs(dz) <= 2) {
                    level.setBlock(root.above(3).offset(dx, 0, dz), Blocks.OAK_LEAVES.defaultBlockState(), 3);
                }
            }
        }
        SandboxTreeIndex.queueChunk(level, new net.minecraft.world.level.ChunkPos(root));
        SandboxTreeIndex.processPending();
        City city = new City(1, 1, x, z, "测试城", 1, 0, 50, 0, 0L);
        BlockPos found = HarvestSite.find(level, city, true, root.offset(8, 1, 0));
        helper.assertTrue(root.equals(found), "应该找到树干底格，实际 " + found);
        int taken = HarvestSite.take(level, city, true, found);
        helper.assertTrue(taken == 3, "应该采下 3 根原木，实际 " + taken);
        helper.assertTrue(level.getBlockState(root).isAir(), "树桩应该消失");
        SandboxTreeIndex.processPending();
        for (long column : SandboxTreeIndex.indexedColumns(level, root.getX() >> 4, root.getZ() >> 4)) {
            int indexedX = (int) (column >> 32);
            int indexedZ = (int) column;
            helper.assertTrue(indexedX != root.getX() || indexedZ != root.getZ(), "采伐后树索引仍保留原木列");
        }
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 600, batch = "harvest_site")
    public static void exposed_stone_is_found_without_loading_new_chunks(GameTestHelper helper) {
        ServerLevel level = sandbox(helper);
        int x = 160;
        int z = 128;
        int floor = naturalTop(level, x, z);
        prepareGround(level, x, z, floor);
        BlockPos site = new BlockPos(x, floor, z);
        level.setBlock(site, Blocks.STONE.defaultBlockState(), 3);
        level.setBlock(site.below(), Blocks.STONE.defaultBlockState(), 3);
        City city = new City(2, 1, x, z, "石城", 1, 0, 50, 0, 0L);
        BlockPos found = HarvestSite.find(level, city, false, site.offset(1, 1, 0));
        helper.assertTrue(site.equals(found), "应该找到露天石料点，实际 " + found);
        int taken = HarvestSite.take(level, city, false, found);
        helper.assertTrue(taken == 4, "露天石料应该返回 4，实际 " + taken);
        helper.assertTrue(level.getBlockState(site).is(Blocks.STONE), "薄层裸岩应保留原石");
        helper.assertTrue(level.getBlockState(site.below()).is(Blocks.STONE), "采石不应挖穿地面");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 600, batch = "harvest_site")
    public static void old_city_can_open_a_quarry_on_flattened_ground(GameTestHelper helper) {
        ServerLevel level = sandbox(helper);
        int x = 192;
        int z = 128;
        int floor = naturalTop(level, x, z) + 1;
        BlockPos feet = prepareGround(level, x, z, floor);
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                level.setBlock(feet.offset(dx, -2, dz), Blocks.DIRT.defaultBlockState(), 3);
            }
        }
        int edge = CityPlots.platformRadius(3) - 2;
        City city = new City(3, 1, x - edge, z, "旧城", 250, 0, 50, 0, 0L);
        city.tier = 3;
        BlockPos site = feet.below();
        helper.assertTrue(HarvestSite.take(level, city, false, site) == 4, "旧城整平地的合格候选必须实际出石料");
        helper.assertTrue(level.getBlockState(site).is(Blocks.COBBLED_DEEPSLATE), "采石点应保留为可复采的料场");
        helper.succeed();
    }

    private static ServerLevel sandbox(GameTestHelper helper) {
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        if (level == null) throw new IllegalStateException("沙盘维度没有建立");
        return level;
    }

    static int naturalTop(ServerLevel level, int x, int z) {
        SandboxChunkGenerator generator = (SandboxChunkGenerator) level.getChunkSource().getGenerator();
        return generator.boardTerrain() == null
                ? generator.getBaseHeight(x, z, net.minecraft.world.level.levelgen.Heightmap.Types.OCEAN_FLOOR_WG,
                        level, level.getChunkSource().randomState()) - 1
                : generator.boardTerrain().topSolidAt(x, z);
    }

    static BlockPos prepareGround(ServerLevel level, int x, int z, int floor) {
        for (int dx = -1; dx <= 1; dx++) {
            for (int dz = -1; dz <= 1; dz++) {
                BlockPos ground = new BlockPos(x + dx, floor, z + dz);
                level.setBlock(ground, Blocks.GRASS_BLOCK.defaultBlockState(), 3);
                for (int y = 1; y <= 6; y++) level.setBlock(ground.above(y), Blocks.AIR.defaultBlockState(), 3);
            }
        }
        return new BlockPos(x, floor + 1, z);
    }
}
