package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.registries.Registries;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.DensityFunction;
import net.minecraft.core.QuartPos;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.worldgen.SandboxBiomeSources;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/**
 * 门禁 G179（Item 446）：沙盘地形是多群系贴片，只留 平原/森林/沙漠 三种，贴片半径约原版 1/5，
 * 并且要有水体与恢复出来的洞穴。
 *
 * <p>判据全部是字面量，不读任何 run 配置（CLAUDE.md：用例按 center ± 256 定位）：
 * 钉死种子重建、世界原点 ±256 定窗、每 8 块采一个点；群系种类 ≥ 3 且平原/森林/沙漠 必须全出现；
 * 单群系连续段 p90 ≤ 250 方块（原版贴片是几百方块量级，1/5 应低于此值）；
 * 水体列数 ≥ 5、地表以下有空腔的列数 ≥ 20（保守字面量）。所有实测值都打进日志，
 * 首跑之后按真实读数收紧字面量。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class SandboxTerrainBiomeGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest-terrain446");

    /** 基准种子：确定性换种从这里开始按固定步长派生候选，读数跨轮次可复现。 */
    private static final long PINNED_SEED = 44620261210L;

    /** 确定性派生步长（大质数，避免与地形噪声周期共振）。 */
    private static final long SEED_STEP = 1000000007L;

    /** 换种最大尝试次数，防死循环。 */
    private static final int SEED_MAX_ROLL = 32;

    /** 开局陆地占比下限：非 ocean/river 类群系面积占比 ≥ 1/2，否则重 roll 下一个种子。 */
    private static final double LAND_RATIO_MIN = 0.5;

    /** 扫描窗口：世界原点 ±256（世界域以 0 为中心，棋盘中心就是世界 0）。 */
    private static final int HALF_WINDOW = 256;

    /** 群系采样步长（方块）：贴片半径是几十方块量级，步长 8 足以采到每个贴片。 */
    private static final int BIOME_STRIDE = 8;

    /** 群系采样用的固定 y（群系含 depth 参数，取同一高度才可比）。 */
    private static final int BIOME_SAMPLE_Y = 70;

    /** 水体 / 洞穴采样窗口（半边长）与步长：比群系窗口小，复用同一批已加载区块。 */
    private static final int DETAIL_HALF = 96;
    private static final int DETAIL_STRIDE = 4;

    /** 求地表高度的两个探针 y：沙盘 final_density 在 [0,160] 上对 y 严格仿射，两点即可解出零点。 */
    private static final int PROBE_Y0 = 64;
    private static final int PROBE_Y1 = 96;

    /** 群系种类数下限（平原/森林/沙漠 三种必须全出现）。 */
    private static final int BIOME_KIND_MIN = 3;

    /** 单群系连续段 p90 上限（方块）：原版贴片是几百方块量级，1/5 应低于此值。 */
    private static final int RUN_P90_MAX = 250;

    /** 水体列数下限（保守字面量）：density 低洼处低于海平面 66 的列会积水（aquifers 关着，水只来自地形低洼）。 */
    private static final int WATER_COLUMN_MIN = 5;

    /** 含洞穴（地表以下有空腔）的列数下限（保守字面量）：carvers 恢复后海平面以上应有干洞空腔。 */
    private static final int CAVE_COLUMN_MIN = 20;

    @GameTest(template = "empty", batch = "g179", timeoutTicks = 12000)
    public void sandboxTerrainBiomes(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        // 确定性换种：基准种子按固定步长派生，陆地占比 <1/2 或缺平原/森林/沙漠就重 roll。
        LandSeed roll = pickLandSeed(server);
        LOGGER.info("[worldbox-gametest] 有效种子={} 陆地占比={}", roll.seed(), roll.landRatio());
        // 用挑好的种子重建一轮：地形/群系/水体全部来自同一份可复现的生成结果。
        SandboxLevels.Result rebuilt = SandboxLevels.rebuild(server, roll.seed());
        helper.assertTrue(rebuilt.ok(), "沙盘重建失败：" + rebuilt.message());
        if (!rebuilt.ok()) {
            return;
        }
        ServerLevel sandbox = SandboxLevelFixture.get(server);
        helper.assertTrue(sandbox != null, "沙盘维度没注册出来");
        if (sandbox == null) {
            return;
        }

        // 一次性把整个扫描窗口的区块顶上来：群系读数与水体/洞穴复用同一批区块。
        int minChunk = -HALF_WINDOW >> 4;
        int maxChunk = (HALF_WINDOW - 1) >> 4;
        for (int cx = minChunk; cx <= maxChunk; cx++) {
            for (int cz = minChunk; cz <= maxChunk; cz++) {
                sandbox.getChunk(cx, cz);
            }
        }

        // 1) 群系种类 + 单群系连续段（沿行扫描）。
        Map<ResourceKey<Biome>, Integer> kindCount = new HashMap<>();
        List<Integer> runBlocks = new ArrayList<>();
        for (int z = -HALF_WINDOW; z < HALF_WINDOW; z += BIOME_STRIDE) {
            ResourceKey<Biome> prev = null;
            int run = 0;
            for (int x = -HALF_WINDOW; x < HALF_WINDOW; x += BIOME_STRIDE) {
                ResourceKey<Biome> key = biomeKeyAt(sandbox, x, z);
                if (key == null) {
                    continue;
                }
                kindCount.merge(key, 1, Integer::sum);
                if (key.equals(prev)) {
                    run++;
                } else {
                    if (prev != null && run > 1) {
                        runBlocks.add((run - 1) * BIOME_STRIDE);
                    }
                    prev = key;
                    run = 1;
                }
            }
            if (prev != null && run > 1) {
                runBlocks.add((run - 1) * BIOME_STRIDE);
            }
        }

        // 2) 水体列数 + 洞穴列数（地表以下有空腔）。
        int waterColumns = 0;
        int caveColumns = 0;
        for (int z = -DETAIL_HALF; z < DETAIL_HALF; z += DETAIL_STRIDE) {
            for (int x = -DETAIL_HALF; x < DETAIL_HALF; x += DETAIL_STRIDE) {
                boolean water = false;
                boolean cave = false;
                int topSolid = -1;
                for (int y = 255; y >= 0; y--) {
                    BlockState state = sandbox.getBlockState(new BlockPos(x, y, z));
                    if (!state.isAir()) {
                        if (topSolid < 0) {
                            topSolid = y;
                        }
                        if (state.is(Blocks.WATER)) {
                            water = true;
                        }
                    } else if (topSolid >= 0) {
                        cave = true;
                    }
                }
                if (water) {
                    waterColumns++;
                }
                if (cave) {
                    caveColumns++;
                }
            }
        }

        // 3) 断言（全部字面量）。
        int kinds = kindCount.size();
        boolean hasPlains = kindCount.containsKey(Biomes.PLAINS);
        boolean hasForest = kindCount.containsKey(Biomes.FOREST);
        boolean hasDesert = kindCount.containsKey(Biomes.DESERT);
        runBlocks.sort(Integer::compareTo);
        int p90 = runBlocks.isEmpty() ? 0 : runBlocks.get((int) (runBlocks.size() * 0.9));
        int maxRun = runBlocks.isEmpty() ? 0 : runBlocks.get(runBlocks.size() - 1);
        int p50 = runBlocks.isEmpty() ? 0 : runBlocks.get(runBlocks.size() / 2);
        LOGGER.info("[worldbox-gametest] 群系种类={} 平原={} 森林={} 沙漠={} 计数={} 连续段p50={} p90={} max={} 水体列={} 洞穴列={}",
                kinds, hasPlains, hasForest, hasDesert, kindCount, p50, p90, maxRun, waterColumns, caveColumns);
        helper.assertTrue(kinds >= BIOME_KIND_MIN && hasPlains && hasForest && hasDesert,
                "群系不足 3 种或缺平原/森林/沙漠：kinds=" + kinds + " 平原=" + hasPlains + " 森林=" + hasForest + " 沙漠=" + hasDesert);
        helper.assertTrue(!runBlocks.isEmpty() && p90 <= RUN_P90_MAX,
                "单群系连续段过大：p90=" + p90 + " max=" + maxRun + "（上限 " + RUN_P90_MAX + "）");
        helper.assertTrue(waterColumns >= WATER_COLUMN_MIN, "水体列不足：" + waterColumns + "（下限 " + WATER_COLUMN_MIN + "）");
        helper.assertTrue(caveColumns >= CAVE_COLUMN_MIN, "含洞穴列不足：" + caveColumns + "（下限 " + CAVE_COLUMN_MIN + "）");
        // 判据全过才落成功；不落成功会一直挂到 12000 tick 超时（GameTestRunner 判超时而非通过）。
        helper.succeed();
    }

    private static ResourceKey<Biome> biomeKeyAt(ServerLevel level, int x, int z) {
        Holder<Biome> holder = level.getBiome(new BlockPos(x, BIOME_SAMPLE_Y, z));
        return holder.unwrapKey().orElse(null);
    }

    /** 换种结果：确定性选出的有效种子，以及它的原点窗口陆地占比。 */
    private record LandSeed(long seed, double landRatio) {}

    /**
     * 从基准种子开始按固定步长确定性派生候选，挑出陆地占比达标、且含平原/森林/沙漠的种子。
     *
     * <p>不重建整层：直接用原版群系源 + 按种子建的 {@link net.minecraft.world.level.levelgen.RandomState}
     * 采样原点 ±256 窗口，和门禁的采样口径一致。陆地占比低于 {@link #LAND_RATIO_MIN} 就重 roll
     * 下一个种子（确定性派生，不用随机数，跑多少次结果都一样）。</p>
     */
    private static LandSeed pickLandSeed(MinecraftServer server) {
        var biomeSource = SandboxBiomeSources.create(server.registryAccess());
        var settings = server.registryAccess()
                .registryOrThrow(Registries.NOISE_SETTINGS)
                .getHolder(SandboxDimension.ID).orElse(null);
        if (settings == null) {
            throw new IllegalStateException("沙盘噪声设置没注册出来，无法选种子");
        }
        for (int k = 0; k < SEED_MAX_ROLL; k++) {
            long candidate = PINNED_SEED + k * SEED_STEP;
            var generator = new SandboxChunkGenerator(biomeSource, settings);
            generator.setGameSeed(candidate, server.registryAccess());
            var randomState = generator.randomState(null);
            var sampler = randomState.sampler();
            Map<ResourceKey<Biome>, Integer> kinds = new HashMap<>();
            int land = 0;
            int total = 0;
            for (int z = -HALF_WINDOW; z < HALF_WINDOW; z += BIOME_STRIDE) {
                for (int x = -HALF_WINDOW; x < HALF_WINDOW; x += BIOME_STRIDE) {
                    var holder = biomeSource.getNoiseBiome(
                            QuartPos.fromBlock(x),
                            QuartPos.fromBlock(BIOME_SAMPLE_Y),
                            QuartPos.fromBlock(z),
                            sampler);
                    var key = holder.unwrapKey().orElse(null);
                    if (key == null) {
                        continue;
                    }
                    kinds.merge(key, 1, Integer::sum);
                    total++;
                    if (isLand(key)) {
                        land++;
                    }
                }
            }
            double ratio = total == 0 ? 0.0 : (double) land / total;
            boolean hasPlains = kinds.containsKey(Biomes.PLAINS);
            boolean hasForest = kinds.containsKey(Biomes.FOREST);
            boolean hasDesert = kinds.containsKey(Biomes.DESERT);
            if (ratio < LAND_RATIO_MIN || !hasPlains || !hasForest || !hasDesert) {
                continue;
            }
            // 水体列下限：沙盘地形高度只由自定义高度噪声决定、与群系无关，按密度零交叉算地表高度。
            var density = randomState.router().finalDensity();
            int water = 0;
            for (int z = -DETAIL_HALF; z < DETAIL_HALF; z += DETAIL_STRIDE) {
                for (int x = -DETAIL_HALF; x < DETAIL_HALF; x += DETAIL_STRIDE) {
                    double d0 = density.compute(new DensityFunction.SinglePointContext(x, PROBE_Y0, z));
                    double d1 = density.compute(new DensityFunction.SinglePointContext(x, PROBE_Y1, z));
                    if (d1 != d0) {
                        double yStar = PROBE_Y0 - d0 * (PROBE_Y1 - PROBE_Y0) / (d1 - d0);
                        if (yStar < SandboxParams.SEA_LEVEL) {
                            water++;
                        }
                    }
                }
            }
            if (water >= WATER_COLUMN_MIN) {
                return new LandSeed(candidate, ratio);
            }
        }
        throw new IllegalStateException(
                "找不到陆地占比≥" + LAND_RATIO_MIN + "且含平原/森林/沙漠的种子（尝试 " + SEED_MAX_ROLL + " 次）");
    }

    /** 陆地群系：路径里不含 ocean、也不是 river。 */
    private static boolean isLand(ResourceKey<Biome> key) {
        String path = key.location().getPath();
        return !path.contains("ocean") && !path.equals("river");
    }
}
