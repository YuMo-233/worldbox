package com.yumo233.worldbox.worldgen;

import java.util.HashMap;
import java.util.Map;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.Holder;
import net.minecraft.core.QuartPos;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceKey;
import net.minecraft.server.MinecraftServer;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.levelgen.DensityFunction;

import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.worldgen.SandboxBiomeSources;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/**
 * 沙盘测试用确定性陆地种子挑选器（Item 690）。
 *
 * <p>背景：沙盘群系源换成原版全量气候（删掉只留平原/森林/沙漠的 KEEP 过滤）之后，
 * 随机世界种子有可能把原点 ±256 窗口落成海洋。m5 捏地形、city_border、relief 等用例
 * 走 {@code SandboxLevelFixture#resetTerrain}（按世界种子重建），对「开局是陆地」有硬假设，
 * 世界种子一摇到海洋窗口就整批崩；g179 门禁自己也要求陆地占比 ≥ 1/2。
 * 这里按固定步长从基准种子确定性派生候选，挑出同时满足「陆地占比达标 + 含平原/森林/沙漠
 * + 水体列达标」的种子，fixture 与 g179 共用同一份结果。</p>
 *
 * <p>全程不用随机数：跑多少次、跨多少轮次，选中的种子都一样，读数可复现。</p>
 */
public final class SandboxLandSeed {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest-landseed");

    private SandboxLandSeed() {
    }

    /** 选种结果：确定性选出的有效种子、它的原点窗口陆地占比、以及同窗口的水体列数。 */
    public record LandSeed(long seed, double landRatio, int waterColumns) {
    }

    /** 基准种子：确定性换种从这里开始按固定步长派生候选。 */
    private static final long SEED_BASE = 44620261210L;

    /** 确定性派生步长（大质数，避免与地形噪声周期共振）。 */
    private static final long SEED_STEP = 1000000007L;

    /**
     * 换种最大尝试次数，防死循环。
     * 陆地 + 三群系 + 水体三条同时达标的种子不算密集，32 次明显不够（实测 32 次全被水体条件拒掉），
     * 放到 256 次；每次只是一遍噪声采样，比整层重建便宜得多。
     */
    private static final int SEED_MAX_ROLL = 256;

    /** 开局陆地占比下限：非 ocean/river 类群系面积占比 ≥ 1/2，否则重 roll 下一个种子。 */
    private static final double LAND_RATIO_MIN = 0.5;

    /** 陆地占比扫描窗口：世界原点 ±256（世界域以 0 为中心，棋盘中心就是世界 0）。 */
    private static final int HALF_WINDOW = 256;

    /** 群系采样步长（方块）：贴片半径是几十方块量级，步长 8 足以采到每个贴片。 */
    private static final int BIOME_STRIDE = 8;

    /** 群系采样用的固定 y（群系含 depth 参数，取同一高度才可比）。 */
    private static final int BIOME_SAMPLE_Y = 70;

    /** 水体采样窗口（半边长）与步长：与 g179 门禁的 DETAIL_HALF / DETAIL_STRIDE 同口径。 */
    private static final int DETAIL_HALF = 96;
    private static final int DETAIL_STRIDE = 4;

    /** 求地表高度的两个探针 y：沙盘 final_density 在 [0,160] 上对 y 严格仿射，两点即可解出零点。 */
    private static final int PROBE_Y0 = 64;
    private static final int PROBE_Y1 = 96;

    /** 水体列数下限：与 g179 门禁的 WATER_COLUMN_MIN 同口径（地表零点低于海平面的列算有水）。 */
    private static final int WATER_COLUMN_MIN = 5;

    /** 挑选结果按 JVM 缓存：确定性选种，同一次进程里挑一次就够，34 个用例共享。 */
    private static volatile LandSeed cached;

    /**
     * 从基准种子开始按固定步长确定性派生候选，挑出三条硬条件同时满足的种子。
     *
     * <p>不重建整层：直接用原版群系源 + 按候选种子建的 {@link net.minecraft.world.level.levelgen.RandomState}
     * 采样，与 g179 门禁的采样口径一致。先查水体（代价低、筛得狠），再查陆地占比与三群系。</p>
     */
    public static LandSeed pick(MinecraftServer server) {
        LandSeed hit = cached;
        if (hit != null) {
            return hit;
        }
        var biomeSource = SandboxBiomeSources.create(server.registryAccess());
        var settings = server.registryAccess()
                .registryOrThrow(Registries.NOISE_SETTINGS)
                .getHolder(SandboxDimension.ID).orElse(null);
        if (settings == null) {
            throw new IllegalStateException("沙盘噪声设置没注册出来，无法选种子");
        }
        int rejectedWater = 0;
        int rejectedLand = 0;
        for (int k = 0; k < SEED_MAX_ROLL; k++) {
            long candidate = SEED_BASE + k * SEED_STEP;
            var generator = new SandboxChunkGenerator(biomeSource, settings);
            generator.setGameSeed(candidate, server.registryAccess());
            var randomState = generator.randomState(null);
            // 1) 水体列：沙盘地形高度只由自定义高度噪声决定、与群系无关，按密度零交叉解地表高度。
            int water = countWaterColumns(randomState.router().finalDensity());
            if (water < WATER_COLUMN_MIN) {
                rejectedWater++;
                continue;
            }
            // 2) 陆地占比 + 三群系。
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
            if (ratio < LAND_RATIO_MIN || !kinds.containsKey(Biomes.PLAINS)
                    || !kinds.containsKey(Biomes.FOREST) || !kinds.containsKey(Biomes.DESERT)) {
                rejectedLand++;
                continue;
            }
            LandSeed result = new LandSeed(candidate, ratio, water);
            cached = result;
            LOGGER.info("[worldbox-gametest] 选中种子={} 陆地占比={} 水体列={}（候选轮次 {}，被水体拒 {}，被陆地拒 {}）",
                    candidate, ratio, water, k, rejectedWater, rejectedLand);
            return result;
        }
        throw new IllegalStateException("找不到同时满足陆地占比≥" + LAND_RATIO_MIN
                + "、含平原/森林/沙漠、水体列≥" + WATER_COLUMN_MIN + " 的种子（尝试 "
                + SEED_MAX_ROLL + " 次：被水体拒 " + rejectedWater + "，被陆地拒 " + rejectedLand + "）");
    }

    /** 按密度零交叉解地表高度，统计地表低于海平面的列数（aquifers 关着，水只来自地形低洼）。 */
    private static int countWaterColumns(DensityFunction density) {
        int water = 0;
        for (int z = -DETAIL_HALF; z < DETAIL_HALF; z += DETAIL_STRIDE) {
            for (int x = -DETAIL_HALF; x < DETAIL_HALF; x += DETAIL_STRIDE) {
                double d0 = density.compute(new DensityFunction.SinglePointContext(x, PROBE_Y0, z));
                double d1 = density.compute(new DensityFunction.SinglePointContext(x, PROBE_Y1, z));
                if (d1 == d0) {
                    continue;
                }
                double yStar = PROBE_Y0 - d0 * (PROBE_Y1 - PROBE_Y0) / (d1 - d0);
                if (yStar < SandboxParams.SEA_LEVEL) {
                    water++;
                }
            }
        }
        return water;
    }

    /** 陆地群系：路径里不含 ocean、也不是 river。 */
    private static boolean isLand(ResourceKey<Biome> key) {
        String path = key.location().getPath();
        return !path.contains("ocean") && !path.equals("river");
    }
}