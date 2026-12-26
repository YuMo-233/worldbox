package com.yumo233.worldbox.worldgen;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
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

    /** 水体探针 y：海平面 66 下方一格。这一格是实心 → 该列地表在海平面以上，没水；是空 → 有水。 */
    private static final int WATER_PROBE_Y = SandboxParams.SEA_LEVEL - 1;

    /** 单群系连续段 p90 上限：与 g179 门禁的 RUN_P90_MAX 同口径。 */
    private static final int RUN_P90_MAX = 250;

    /** 水体列数下限：与 g179 门禁的 WATER_COLUMN_MIN 同口径（地表零点低于海平面的列算有水）。 */
    private static final int WATER_COLUMN_MIN = 5;

    /**
     * 全盘地表高度上限：relief 门禁用 WORLD_SURFACE 量全盘，要求无山高过 y=95。
     * 选种阶段用粗步长抽样验全盘，避免挑中的种子在 relief 那一关翻车。
     */
    private static final int BOARD_MAX_Y = 95;

    // 全盘高峰余量：密度探针只算地形零点，不含树冠装饰；relief 门禁用真实方块，实测差约 9，留 12 格。
    private static final int BOARD_PEAK_MARGIN = 12;

    /** 全盘高度抽样步长（方块）：512² 全盘按 8 步长是 4 万列，够抓住高山。 */
    private static final int BOARD_STRIDE = 8;

    /** 全盘高度抽样边长：沙盘棋盘是 (0,0) 到 (size,size)，1024 档覆盖到 1024 即两档都够。 */
    private static final int BOARD_SIZE = 1024;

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
        int rejectedRun = 0;
        int rejectedPeak = 0;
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
            // 2) 陆地占比 + 三群系 + 单群系连续段 p90。
            var sampler = randomState.sampler();
            Map<ResourceKey<Biome>, Integer> kinds = new HashMap<>();
            List<Integer> runs = new ArrayList<>();
            ResourceKey<Biome> prev = null;
            int run = 0;
            int land = 0;
            int total = 0;
            for (int z = -HALF_WINDOW; z < HALF_WINDOW; z += BIOME_STRIDE) {
                prev = null;
                run = 0;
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
                    if (key.equals(prev)) {
                        run++;
                    } else {
                        if (prev != null && run > 1) {
                            runs.add((run - 1) * BIOME_STRIDE);
                        }
                        prev = key;
                        run = 1;
                    }
                }
                if (prev != null && run > 1) {
                    runs.add((run - 1) * BIOME_STRIDE);
                }
            }
            double ratio = total == 0 ? 0.0 : (double) land / total;
            int p90 = runP90(kinds, total, runs);
            if (ratio < LAND_RATIO_MIN || !kinds.containsKey(Biomes.PLAINS)
                    || !kinds.containsKey(Biomes.FOREST) || !kinds.containsKey(Biomes.DESERT)) {
                rejectedLand++;
                continue;
            }
            if (p90 > RUN_P90_MAX) {
                rejectedRun++;
                continue;
            }
            // 3) 全盘地表高度：不能有无山高过 y=95（relief 门禁用 WORLD_SURFACE 量全盘）。
            int boardMax = scanBoardMaxY(randomState.router().finalDensity());
            if (boardMax > BOARD_MAX_Y - BOARD_PEAK_MARGIN) {
                rejectedPeak++;
                continue;
            }
            LandSeed result = new LandSeed(candidate, ratio, water);
            cached = result;
            LOGGER.info("[worldbox-gametest] 选中种子={} 陆地占比={} 水体列={} p90={} 全盘最高={}（候选轮次 {}，被水体拒 {}，被陆地拒 {}，被贴片拒 {}，被高峰拒 {}）",
                    candidate, ratio, water, p90, boardMax, k, rejectedWater, rejectedLand, rejectedRun, rejectedPeak);
            return result;
        }
        throw new IllegalStateException("找不到同时满足陆地占比≥" + LAND_RATIO_MIN
                + "、含平原/森林/沙漠、水体列≥" + WATER_COLUMN_MIN + "、贴片 p90≤" + RUN_P90_MAX
                + " 的种子（尝试 " + SEED_MAX_ROLL + " 次：被水体拒 " + rejectedWater
                + "，被陆地拒 " + rejectedLand + "，被贴片拒 " + rejectedRun + "）");
    }

    /**
     * 统计海平面以下有空腔的列数（aquifers 关着，水只来自地形低洼）。
     *
     * <p>用单点求值而不是解密度零点：final_density 对 y 只是仿射，但中间还夹着 clamp 与
     * 多层噪声叠加，两点线性插值解出来的 yStar 在低洼处偏乐观（实测把 0 列水估成 177 列）。
     * 直接看海平面下方一格的密度：density &lt; 0 说明这格是空的，也就是地表沉到了海平面以下，
     * 该列会积水。与门禁「列里有 WATER 方块」的口径一致。</p>
     */
    private static int countWaterColumns(DensityFunction density) {
        int water = 0;
        for (int z = -DETAIL_HALF; z < DETAIL_HALF; z += DETAIL_STRIDE) {
            for (int x = -DETAIL_HALF; x < DETAIL_HALF; x += DETAIL_STRIDE) {
                double d = density.compute(new DensityFunction.SinglePointContext(x, WATER_PROBE_Y, z));
                if (d < 0.0) {
                    water++;
                }
            }
        }
        return water;
    }

    /**
     * 按门禁同口径算单群系连续段的 p90：沿行以 BIOME_STRIDE 扫描，相同群系累加，
     * 长度 >1 段折算成方块数后排序取 p90 分位。
     */
    private static int runP90(Map<ResourceKey<Biome>, Integer> kindCount, int total, List<Integer> runsOut) {
        if (runsOut.isEmpty() || total <= 0) {
            return 0;
        }
        runsOut.sort(Integer::compareTo);
        return runsOut.get((int) (runsOut.size() * 0.9));
    }

    /**
     * 全盘地表最高点的粗抽样：对每列用密度二分求 yStar（地表零点），取最大。
     *
     * <p>沙盘 final_density 对 y 单调递减（高度梯度主导），二分可靠；只按 BOARD_STRIDE 抽样，
     * 512² 全盘是 4 万列，够抓住高山又不拖慢选种。relief 门禁用 WORLD_SURFACE 量全盘，
     * 这里只是提前把「全盘无山高过 95」的种子挑出来。</p>
     */
    private static int scanBoardMaxY(DensityFunction density) {
        int max = 0;
        for (int z = 0; z <= BOARD_SIZE; z += BOARD_STRIDE) {
            for (int x = 0; x <= BOARD_SIZE; x += BOARD_STRIDE) {
                int y = columnSurfaceY(density, x, z);
                if (y > max) {
                    max = y;
                }
            }
        }
        return max;
    }

    /** 二分求一列的地表零点 y（密度从 + 变 - 的分界）；找不到（全空）返回 -1。 */
    private static int columnSurfaceY(DensityFunction density, int x, int z) {
        int lo = 0;
        int hi = 160;
        if (density.compute(new DensityFunction.SinglePointContext(x, lo, z)) < 0.0) {
            return -1;
        }
        if (density.compute(new DensityFunction.SinglePointContext(x, hi, z)) >= 0.0) {
            return hi;
        }
        while (lo + 1 < hi) {
            int mid = (lo + hi) >>> 1;
            if (density.compute(new DensityFunction.SinglePointContext(x, mid, z)) >= 0.0) {
                lo = mid;
            } else {
                hi = mid;
            }
        }
        return lo;
    }

    /** 陆地群系：路径里不含 ocean、也不是 river。 */
    private static boolean isLand(ResourceKey<Biome> key) {
        String path = key.location().getPath();
        return !path.contains("ocean") && !path.equals("river");
    }
}