package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.tags.BlockTags;
import net.minecraft.tags.FluidTags;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.level.levelgen.RandomState;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/** G179：新图的实际群系、方块、预采色、高度图与生成器查询逐点对账。 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SandboxTerrainBiomeGameTest {
    private static final long PINNED_SEED = 44620261210L;
    private static final int HALF_WINDOW = 256;

    @GameTest(template = "empty", batch = "g179", timeoutTicks = 12000)
    public void sandboxTerrainBiomes(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        SandboxLevels.Result rebuilt = SandboxLevels.rebuild(server, PINNED_SEED);
        helper.assertTrue(rebuilt.ok(), rebuilt.message());
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        helper.assertTrue(sandbox != null, "沙盘维度没注册出来");
        var generator = (SandboxChunkGenerator) sandbox.getChunkSource().getGenerator();
        helper.assertTrue(generator.boardTerrain() != null && generator.gameSeed() == PINNED_SEED, "重建未绑定新版地形种子");
        int size = generator.boardTerrain().size();
        int seaLevel = SandboxParams.SEA_LEVEL;
        SandboxHeightmap map = SandboxHeightmapFactory.build(sandbox, size, seaLevel);
        RandomState random = sandbox.getChunkSource().randomState();
        Map<ResourceKey<Biome>, BlockPos> samples = new LinkedHashMap<>();
        int min = Math.max(4, size / 2 - HALF_WINDOW);
        int max = Math.min(size - 4, size / 2 + HALF_WINDOW);
        List<Integer> runs = new ArrayList<>();
        int waterColumns = 0;
        for (int z = min; z < max; z += 8) {
            ResourceKey<Biome> previous = null;
            int run = 0;
            for (int x = min; x < max; x += 8) {
                int top = map.topSolidAt(x, z);
                ResourceKey<Biome> key = biomeKeyAt(generator, random, x, top, z);
                if (top < seaLevel) {
                    waterColumns++;
                }
                if (key.equals(previous)) {
                    run += 8;
                } else {
                    if (run > 8) {
                        runs.add(run - 8);
                    }
                    previous = key;
                    run = 8;
                }
            }
            if (run > 8) {
                runs.add(run - 8);
            }
        }
        runs.sort(Integer::compareTo);
        int p90 = runs.isEmpty() ? 0 : runs.get(runs.size() * 9 / 10);
        helper.assertTrue(p90 > 0 && p90 <= 250, "单群系连续段 p90 不在 1–250 格内：" + p90);
        helper.assertTrue(waterColumns >= 5, "水域列不足：" + waterColumns);

        // 只加载每种群系的一个代表区块。大棋盘的固定窗可能看不到最外侧群系。
        for (int z = 4; z < size - 4 && samples.size() < 7; z += 8) {
            for (int x = 4; x < size - 4 && samples.size() < 7; x += 8) {
                int top = map.topSolidAt(x, z);
                ResourceKey<Biome> key = biomeKeyAt(generator, random, x, top, z);
                if ((top < seaLevel) == key.equals(Biomes.RIVER)) {
                    samples.putIfAbsent(key, new BlockPos(x, top, z));
                }
            }
        }
        helper.assertTrue(samples.size() == 7, "地表群系取样不足：" + samples.keySet());
        int caveColumns = 0;
        Set<Long> checkedChunks = new HashSet<>();
        for (var sample : samples.entrySet()) {
            BlockPos pos = sample.getValue();
            int x = pos.getX();
            int z = pos.getZ();
            int top = pos.getY();
            String context = " 坐标=" + pos + " 群系=" + sample.getKey().location();
            var chunk = sandbox.getChunk(x >> 4, z >> 4);
            Holder<Biome> actual = chunk.getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(top), QuartPos.fromBlock(z));
            helper.assertTrue(actual.is(sample.getKey()), "生成区块群系与源不一致" + context);
            helper.assertTrue(map.biomeGrassAt(x, z) == (actual.value().getGrassColor(x & ~3, z & ~3) & 0xFFFFFF),
                    "采色与实际区块群系不一致" + context);
            helper.assertTrue(generator.getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG, sandbox, random) == top + 1,
                    "生成器查询高度与高度图不一致" + context);
            helper.assertTrue(topAt(sandbox, x, z) == top, "真实固体高度与高度图不一致" + context);
            helper.assertTrue(sandbox.getFluidState(new BlockPos(x, seaLevel - 1, z)).is(FluidTags.WATER) == (top < seaLevel),
                    "真实水方块与高度图湿格不一致" + context);
            if (sample.getKey().equals(Biomes.DESERT) && top > seaLevel + 1) {
                helper.assertTrue(sandbox.getBlockState(pos).is(Blocks.SAND), "沙漠样地没有沙面" + context);
            }
            if (checkedChunks.add(chunk.getPos().toLong())) {
                for (BlockPos blockEntityPos : chunk.getBlockEntitiesPos()) {
                    helper.assertTrue(chunk.getBlockState(blockEntityPos).hasBlockEntity(),
                            "清除地表装饰后残留方块实体 " + blockEntityPos);
                }
                for (int dx = 0; dx < 16; dx++) {
                    for (int dz = 0; dz < 16; dz++) {
                        if (hasDeepCave(sandbox, chunk.getPos().getMinBlockX() + dx, chunk.getPos().getMinBlockZ() + dz)) {
                            caveColumns++;
                        }
                    }
                }
            }
        }
        helper.assertTrue(caveColumns >= 20, "深层洞穴样本不足：" + caveColumns);
        BlockPos rim = new BlockPos(0, map.topSolidAt(0, size / 2), size / 2);
        helper.assertTrue(sandbox.getBlockState(rim).is(Blocks.STONE_BRICKS) && topAt(sandbox, 0, size / 2) == rim.getY(),
                "真实棋盘边墙高度与高度图不一致");
        helper.succeed();
    }

    private static ResourceKey<Biome> biomeKeyAt(SandboxChunkGenerator generator, RandomState random, int x, int y, int z) {
        return generator.getBiomeSource().getNoiseBiome(QuartPos.fromBlock(x), QuartPos.fromBlock(y), QuartPos.fromBlock(z),
                random.sampler()).unwrapKey().orElseThrow();
    }

    private static int topAt(ServerLevel level, int x, int z) {
        for (int y = 130; y >= level.getMinBuildHeight(); y--) {
            BlockState state = level.getBlockState(new BlockPos(x, y, z));
            if (!state.isAir() && state.getFluidState().isEmpty() && !state.is(BlockTags.LEAVES)
                    && !state.is(BlockTags.LOGS) && !state.canBeReplaced()) {
                return y;
            }
        }
        return level.getMinBuildHeight() - 1;
    }

    private static boolean hasDeepCave(ServerLevel level, int x, int z) {
        for (int y = 2; y < 50; y++) {
            if (level.getBlockState(new BlockPos(x, y, z)).isAir()) {
                return true;
            }
        }
        return false;
    }
}
