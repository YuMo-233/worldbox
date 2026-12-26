package com.yumo233.worldbox.gametest;

import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.BlueprintSeeds;
import com.yumo233.worldbox.build.BlueprintStore;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.build.HouseTypeCatalog;

/**
 * Item 687 全量叠加判据：烘焙库覆盖「群系组 × 等级 × 建筑类型」全矩阵，且运行时每一次落房请求
 * 都命中已烘焙种子（零死重）。纯映射断言,不碰世界;资源存在性单独一个用例,由两推流程在产物入库后转绿。
 *
 * <p>三通道并集（去重后 573 条）:
 * <ul>
 *   <li>可达通道:每 (group,tier) 按 buildingTypeForPlot(index) 烘满 cap 个房位——运行时真实落房集;</li>
 *   <li>连续性通道:group 0(default)住宅沿用旧 seed(tier,index),保 36 份既有产物字节连续;</li>
 *   <li>覆盖填充:每 group 补 1 条 tier1 生活房,让「等级1×生活」格非空(该房位运行时不摆放,纯覆盖)。</li>
 * </ul>
 *
 * <p>CI 日志抓结论:grep "worldbox-gametest: fullbake"。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ArchigenxFullBakeGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 三通道并集去重后的定案规模(可达 540 + 连续性重叠扣除 + 填充 15 = 573)。 */
    private static final int EXPECTED_TOTAL = 573;

    private static int cap(int tier) {
        return CityPlots.HOUSE_CAP[CityPlots.clampTier(tier)];
    }

    /** 判据A:全量结构——规模/唯一性/全矩阵每格非空/default 住宅连续性/变体回绕。不读资源,恒绿。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxffulbake")
    public static void fullbake_structure(GameTestHelper helper) {
        List<BlueprintSeeds.FullEntry> all = BlueprintSeeds.allFull();
        helper.assertTrue(all.size() == EXPECTED_TOTAL,
                "全量规模 " + all.size() + " != 定案 " + EXPECTED_TOTAL);
        helper.assertTrue(all.size() == BlueprintSeeds.countFull(),
                "allFull 规模与 countFull 不一致");

        Set<Long> seeds = new HashSet<>();
        Map<String, Integer> perCell = new HashMap<>();
        for (BlueprintSeeds.FullEntry e : all) {
            helper.assertTrue(seeds.add(e.seed()), "seed 重复,违反唯一性: " + e.seed());
            perCell.merge(e.group() + "/" + e.tier() + "/" + e.typeOrdinal(), 1, Integer::sum);
        }
        helper.assertTrue(seeds.size() == all.size(), "去重后 seed 数与条目数不一致");

        // 全矩阵:每 (group,tier,type) 至少 1 条
        for (int g = 0; g < BlueprintSeeds.GROUP_COUNT; g++) {
            for (int t = BlueprintSeeds.MIN_TIER; t <= BlueprintSeeds.MAX_TIER; t++) {
                for (int ty = 0; ty < HouseTypeCatalog.BuildingType.values().length; ty++) {
                    Integer n = perCell.get(g + "/" + t + "/" + ty);
                    helper.assertTrue(n != null && n >= 1,
                            "全矩阵缺格: group=" + g + " tier=" + t + " type=" + ty);
                }
            }
        }

        // 连续性:group 0 住宅 seed 必须逐位等于旧 seed(tier,index)
        for (int t = BlueprintSeeds.MIN_TIER; t <= BlueprintSeeds.MAX_TIER; t++) {
            for (int ix = 0; ix < cap(t); ix++) {
                helper.assertTrue(BlueprintSeeds.seedFull(0, t, 0, ix) == BlueprintSeeds.seed(t, ix),
                        "default 住宅连续性断裂: tier=" + t + " index=" + ix);
            }
        }

        // 变体回绕:同一 (group,tier,type) 下 index 超出 cap 回绕到同种子(护栏)
        for (int g = 0; g < BlueprintSeeds.GROUP_COUNT; g++) {
            for (int t = BlueprintSeeds.MIN_TIER; t <= BlueprintSeeds.MAX_TIER; t++) {
                for (int ty = 0; ty < HouseTypeCatalog.BuildingType.values().length; ty++) {
                    int c = cap(t);
                    helper.assertTrue(BlueprintSeeds.seedFull(g, t, ty, c) == BlueprintSeeds.seedFull(g, t, ty, 0),
                            "变体回绕失效: group=" + g + " tier=" + t + " type=" + ty);
                }
            }
        }

        StringBuilder matrix = new StringBuilder();
        for (int g = 0; g < BlueprintSeeds.GROUP_COUNT; g++) {
            matrix.append("g").append(g).append(':');
            for (int t = BlueprintSeeds.MIN_TIER; t <= BlueprintSeeds.MAX_TIER; t++) {
                int sum = 0;
                for (int ty = 0; ty < HouseTypeCatalog.BuildingType.values().length; ty++) {
                    Integer n = perCell.get(g + "/" + t + "/" + ty);
                    sum += (n == null ? 0 : n);
                }
                matrix.append("t").append(t).append('=').append(sum).append(' ');
            }
        }
        LOGGER.info("worldbox-gametest: fullbake_structure OK total=" + all.size() + " matrix=" + matrix);
        helper.succeed();
    }

    /** 判据B:运行时子集——每次落房请求的 seed 都落在烘焙集内(零死重)。纯映射,恒绿。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxffulbake")
    public static void fullbake_runtime_subset(GameTestHelper helper) {
        Set<Long> baked = new HashSet<>();
        for (BlueprintSeeds.FullEntry e : BlueprintSeeds.allFull()) {
            baked.add(e.seed());
        }
        for (int g = 0; g < BlueprintSeeds.GROUP_COUNT; g++) {
            for (int t = BlueprintSeeds.MIN_TIER; t <= BlueprintSeeds.MAX_TIER; t++) {
                for (int ix = 0; ix < cap(t); ix++) {
                    int ty = HouseTypeCatalog.buildingTypeForPlot(ix).ordinal();
                    long s = BlueprintSeeds.seedFull(g, t, ty, ix);
                    helper.assertTrue(baked.contains(s),
                            "运行时请求未命中烘焙集: group=" + g + " tier=" + t + " index=" + ix + " seed=" + s);
                }
            }
        }
        LOGGER.info("worldbox-gametest: fullbake_runtime_subset OK baked=" + baked.size());
        helper.succeed();
    }

    /** 判据C:全量资源存在——每条烘焙种子在 jar 内都有非空蓝图。产物入库后(两推第二推)转绿。 */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxffulbake")
    public static void fullbake_baked_resources(GameTestHelper helper) {
        int missing = 0;
        for (BlueprintSeeds.FullEntry e : BlueprintSeeds.allFull()) {
            var bp = BlueprintStore.load(e.seed());
            if (bp == null || bp.isEmpty()) {
                missing++;
                helper.assertTrue(false,
                        "jar 内缺预烘焙蓝图: group=" + e.group() + " tier=" + e.tier()
                                + " type=" + e.typeOrdinal() + " index=" + e.index() + " seed=" + e.seed());
            }
        }
        helper.assertTrue(missing == 0, "缺蓝图条目数=" + missing);
        LOGGER.info("worldbox-gametest: fullbake_baked_resources OK " + BlueprintSeeds.countFull() + " blueprints");
        helper.succeed();
    }
}
