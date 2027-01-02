package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.entity.HarvestSite;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.FarmBlock;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_nature")
@PrefixGameTestTemplate(false)
public final class LivingTimberGameTest {
    private static final int SIZE = 512;
    private static final int CENTER = SIZE / 2;
    private static final long SEED = 44620261210L;

    private LivingTimberGameTest() {}

    @GameTest(template = "empty", batch = "living_nature_timber", timeoutTicks = 2800)
    public static void harvested_tree_recovers_but_a_new_field_is_preserved(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxParams previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(SIZE));
        boolean scheduled = false;
        try {
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            ServerLevel level = SandboxLevels.level(server);
            ChunkPos chunk = dryChunk(level);
            helper.assertTrue(chunk != null, "棋盘中央附近应有适合树木生长的干地");
            level.setChunkForced(chunk.x, chunk.z, true);
            level.getChunk(chunk.x, chunk.z);
            int x = chunk.getMinBlockX(), z = chunk.getMinBlockZ() + 7;
            BlockPos open = plantFixtureTree(level, x + 5, z);
            BlockPos field = plantFixtureTree(level, x + 11, z);
            City city = new City(1, 1, x + 8, z, "林场", 1, 0, 50, 0, 0L);

            for (BlockPos root : new BlockPos[] {open, field}) {
                helper.assertTrue(HarvestSite.take(level, city, true, root) == 3, "居民应采下整棵树：" + root);
                assertTrunkAbsent(helper, level, root);
            }
            level.setBlock(field.east().below(), Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
            level.setBlock(field.below(), Blocks.FARMLAND.defaultBlockState().setValue(FarmBlock.MOISTURE, 7),
                    Block.UPDATE_ALL);
            level.setBlock(field, Blocks.WHEAT.defaultBlockState(), Block.UPDATE_ALL);

            long harvestedAt = level.getGameTime();
            helper.runAfterDelay(2400 + 40, () -> {
                try {
                    boolean loaded = level.getChunkSource().getChunkNow(chunk.x, chunk.z) != null;
                    for (int dy = 0; dy < 3; dy++) {
                        BlockPos expected = open.above(dy);
                        helper.assertTrue(level.getBlockState(expected).is(Blocks.OAK_LOG),
                                "采伐后的空地应恢复三格原木：" + expected + "，实际=" + level.getBlockState(expected)
                                        + "，根下=" + level.getBlockState(open.below())
                                        + "，地面=" + level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES,
                                                open.getX(), open.getZ())
                                        + "，区块已加载=" + loaded
                                        + "，沙盘仍在线=" + (SandboxLevels.level(server) == level)
                                        + "，采伐时钟=" + harvestedAt + "，当前时钟=" + level.getGameTime());
                    }
                    helper.assertTrue(level.getBlockState(open.above(3)).is(Blocks.OAK_LEAVES), "应恢复树冠");
                    helper.assertTrue(level.getBlockState(field.below()).is(Blocks.FARMLAND)
                                    && level.getBlockState(field).is(Blocks.WHEAT), "树木恢复不得覆盖新麦田");
                    helper.assertTrue(level.getBlockState(field.above()).isAir() && level.getBlockState(field.above(2)).isAir(),
                            "受保护的一棵树不能只恢复部分树干");
                    helper.assertTrue(HarvestSite.take(level, city, true, open) == 3, "恢复的原木应能再次采伐");
                    assertTrunkAbsent(helper, level, open);
                } finally {
                    level.setChunkForced(chunk.x, chunk.z, false);
                    restoreBoard(server, previous);
                }
                helper.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) restoreBoard(server, previous);
        }
    }

    private static void restoreBoard(MinecraftServer server, SandboxParams previous) {
        SandboxParams.set(previous);
        SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
    }

    private static void assertTrunkAbsent(GameTestHelper helper, ServerLevel level, BlockPos root) {
        for (int dy = 0; dy < 3; dy++) {
            helper.assertTrue(level.getBlockState(root.above(dy)).isAir(), "采伐后原木应实际消失：" + root.above(dy));
        }
    }

    private static ChunkPos dryChunk(ServerLevel level) {
        // 海面以下清出的临时空地会被周围海水重新淹没。两棵树在同一区块的干地布置。
        int centerChunk = CENTER >> 4;
        for (int cz = centerChunk - 4; cz <= centerChunk + 4; cz++) {
            for (int cx = centerChunk - 4; cx <= centerChunk + 4; cx++) {
                ChunkPos chunk = new ChunkPos(cx, cz);
                int x = chunk.getMinBlockX(), z = chunk.getMinBlockZ() + 7;
                if (HarvestSiteGameTest.naturalTop(level, x + 5, z) >= SandboxParams.SEA_LEVEL
                        && HarvestSiteGameTest.naturalTop(level, x + 11, z) >= SandboxParams.SEA_LEVEL) {
                    return chunk;
                }
            }
        }
        return null;
    }

    private static BlockPos plantFixtureTree(ServerLevel level, int x, int z) {
        int floor = HarvestSiteGameTest.naturalTop(level, x, z);
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                BlockPos ground = new BlockPos(x + dx, floor, z + dz);
                int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, ground.getX(), ground.getZ());
                level.setBlock(ground, Blocks.GRASS_BLOCK.defaultBlockState(), Block.UPDATE_CLIENTS);
                for (int y = floor + 1; y < Math.max(top, floor + 6); y++) {
                    level.setBlock(new BlockPos(ground.getX(), y, ground.getZ()), Blocks.AIR.defaultBlockState(),
                            Block.UPDATE_CLIENTS);
                }
            }
        }
        BlockPos root = new BlockPos(x, floor + 1, z);
        for (int dy = 0; dy < 3; dy++) {
            level.setBlock(root.above(dy), Blocks.OAK_LOG.defaultBlockState(), Block.UPDATE_ALL);
        }
        for (BlockPos leaf : BlockPos.betweenClosed(root.offset(-1, 3, -1), root.offset(1, 3, 1))) {
            level.setBlock(leaf, Blocks.OAK_LEAVES.defaultBlockState(), Block.UPDATE_ALL);
        }
        return root;
    }
}
