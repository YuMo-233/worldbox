package com.yumo233.worldbox.gametest;

import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.ArchigenxHouses;
import com.yumo233.worldbox.build.BlueprintSeeds;
import com.yumo233.worldbox.build.BlueprintStore;
import com.yumo233.worldbox.build.CityPlots;

/**
 * Item 529 落地判据：预烘焙蓝图已打进 jar，运行时零推理。
 *
 * <ul>
 * <li>判据1：烘焙集合规模与 {@link CityPlots#HOUSE_CAP} 一致（单一事实源，不硬编码容量）；</li>
 * <li>判据2：每个 (tier,index) 的蓝图都能在 jar 内预烘焙资源读到、且非空（缺资源=硬回归）；</li>
 * <li>判据3：seed 有界——索引越界（&gt; 房位上限）取模后仍落回烘焙集合，不会触发在线回退；</li>
 * <li>判据4：同栋同城两次落位产出一致（replay 不漂）；</li>
 * <li>判据5：同栋跨城产出不同（确定性旋转/镜像变体，整局不重复）；</li>
 * <li>判据6：变体落位仍在宅基地内（18×18 旋转安全，不越界、不穿底）；</li>
 * <li>判据7：(tier,index) 到 seed 双射，烘焙集合内 seed 全不同（防换行撞种回归）。</li>
 * </ul>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ArchigenxPrebakeGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 宅基地边长（Item 448 原生落房：18×18）。 */
    private static int plotSize(int tier) {
        return CityPlots.HOUSE_MAX[CityPlots.clampTier(tier)];
    }

    /** 用 sink 收集相对宅基地原点的 (x,y,z)→BlockState。 */
    private static int collect(int x0, int z0, int tier, long layoutSeed, int cityId, int index,
                              Map<Long, BlockState> out) {
        ArchigenxHouses.BlockSink sink = (x, y, z, st) -> {
            if (st != null) {
                out.put(BlockPos.asLong(x - x0, y - 100, z - z0), st);
            }
        };
        BlockState floor = Blocks.OAK_PLANKS.defaultBlockState();
        return ArchigenxHouses.place(x0, z0, plotSize(tier), 100, tier, layoutSeed,
                cityId, index, null, floor, sink);
    }

    /** 判据1：烘焙集合规模 = sum(HOUSE_CAP)，且每个条目的 seed 与公式逐位一致。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxprebake")
    public static void prebake_set_matches_house_cap(GameTestHelper helper) {
        int expect = 0;
        for (int tier = BlueprintSeeds.MIN_TIER; tier <= BlueprintSeeds.MAX_TIER; tier++) {
            expect += CityPlots.HOUSE_CAP[CityPlots.clampTier(tier)];
        }
        List<BlueprintSeeds.Entry> entries = BlueprintSeeds.all();
        helper.assertTrue(entries.size() == expect,
                "烘焙集合规模 " + entries.size() + " != sum(HOUSE_CAP) " + expect);
        for (BlueprintSeeds.Entry e : entries) {
            helper.assertTrue(e.seed() == BlueprintSeeds.seed(e.tier(), e.index()),
                    "条目 seed 与公式不一致: " + e);
        }
        LOGGER.info("worldbox-gametest: prebake_set_matches_house_cap OK entries=" + entries.size());
        helper.succeedIf(() -> {});
    }

    /** 判据2：每个烘焙户型在 jar 内都有非空蓝图（资源确实打包）。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxprebake")
    public static void baked_resources_non_empty(GameTestHelper helper) {
        for (BlueprintSeeds.Entry e : BlueprintSeeds.all()) {
            var bp = BlueprintStore.load(e.seed());
            helper.assertTrue(bp != null && !bp.isEmpty(),
                    "jar 内缺预烘焙蓝图: tier=" + e.tier() + " index=" + e.index() + " seed=" + e.seed());
        }
        LOGGER.info("worldbox-gametest: baked_resources_non_empty OK " + BlueprintSeeds.count() + " types");
        helper.succeedIf(() -> {});
    }

    /** 判据3：索引越界仍落回烘焙集合（seed 取模有界），且烘焙集合内 seed 无冲突。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxprebake")
    public static void seed_bounded_to_baked_set(GameTestHelper helper) {
        int cap = CityPlots.HOUSE_CAP[4];
        long beyond = BlueprintSeeds.seed(4, 9999);
        helper.assertTrue(beyond == BlueprintSeeds.seed(4, Math.floorMod(9999, cap)),
                "越界 seed 未落回烘焙集合: " + beyond);
        Set<Long> seeds = new HashSet<>();
        for (BlueprintSeeds.Entry e : BlueprintSeeds.all()) {
            seeds.add(e.seed());
        }
        helper.assertTrue(seeds.size() == BlueprintSeeds.count(),
                "烘焙 seed 出现重复（键冲突会互相覆盖）");
        helper.succeedIf(() -> {});
    }

    /** 判据4+5：同栋同城一致；同栋跨城不同。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxprebake")
    public static void variant_deterministic_and_city_distinct(GameTestHelper helper) {
        Map<Long, BlockState> a = new LinkedHashMap<>();
        int nA = collect(64, 64, 3, 0x1234L, 1, 0, a);
        helper.assertTrue(nA > 0, "tier3 首栋应产出方块");

        Map<Long, BlockState> b = new LinkedHashMap<>();
        collect(64, 64, 3, 0x1234L, 1, 0, b);
        helper.assertTrue(a.equals(b), "同栋同城两次落位不一致（replay 漂）");

        Map<Long, BlockState> c = new LinkedHashMap<>();
        collect(64, 64, 3, 0x1234L, 7, 0, c);
        helper.assertTrue(!a.equals(c), "同栋跨城落位一致（整局不重复变体没生效）");

        LOGGER.info("worldbox-gametest: variant OK city1=" + a.size() + " city7=" + c.size() + " blocks");
        helper.succeedIf(() -> {});
    }

    /** 判据6：变体落位仍在宅基地内（18×18 旋转安全，不越界、不穿底）。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxprebake")
    public static void variant_stays_in_plot(GameTestHelper helper) {
        for (int cityId = 0; cityId < 8; cityId++) {
            Map<Long, BlockState> m = new LinkedHashMap<>();
            int n = collect(64, 64, 4, 0xABCD_EF0L, cityId, 3, m);
            helper.assertTrue(n > 0, "cityId=" + cityId + " 产出为空");
            for (long key : m.keySet()) {
                BlockPos p = BlockPos.of(key);
                int plot = plotSize(4);
                helper.assertTrue(p.getX() >= 0 && p.getX() < plot
                                && p.getZ() >= 0 && p.getZ() < plot,
                        "cityId=" + cityId + " 变体后越出宅基地: " + p);
                helper.assertTrue(p.getY() >= 0, "cityId=" + cityId + " 变体后穿底: " + p);
            }
        }
        LOGGER.info("worldbox-gametest: variant_stays_in_plot OK");
        helper.succeedIf(() -> {});
    }

    /** 判据7：(tier,index) 到 seed 是双射——36 个条目 seed 全不同（早期 XOR 混入撞过 8 条）。 */
    @GameTest(template = "empty", timeoutTicks = 400, batch = "archigenxprebake")
    public static void seeds_are_unique(GameTestHelper helper) {
        Set<Long> seeds = new HashSet<>();
        for (BlueprintSeeds.Entry e : BlueprintSeeds.all()) {
            helper.assertTrue(seeds.add(e.seed()),
                    "seed 撞车: tier=" + e.tier() + " index=" + e.index() + " seed=" + e.seed());
        }
        helper.assertTrue(seeds.size() == BlueprintSeeds.all().size(), "seed 数与条目数不一致");
        LOGGER.info("worldbox-gametest: seeds unique n=" + seeds.size());
        helper.succeedIf(() -> {});
    }
}
