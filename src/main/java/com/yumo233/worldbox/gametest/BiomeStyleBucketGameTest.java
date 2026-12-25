package com.yumo233.worldbox.gametest;

import java.util.LinkedHashSet;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.BiomeStyleBucket;
import com.yumo233.worldbox.build.BiomeTagProfile;
import com.yumo233.worldbox.build.BlueprintSeeds;
import com.yumo233.worldbox.build.CityPlots;

/**
 * Item 530：群系标签分桶 + 嵌套（群系外层 / 阶段内层）语义判据。
 *
 * <p>郁酱口径：群系是外层维度（定风格/材料/屋顶），阶段 tier 是群系内部的变体（定规模）；
 * 屋型库结构是 biome -> tier -> house。本用例按字面量断：</p>
 * <ul>
 * <li>判据1：标签组合 -> 风格桶 -> 模板，逐条钉死（FOREST= birch / JUNGLE= jungle /
 * DESERT/SAVANNA/BADLANDS= sand，其余回落 tier 默认 null）；</li>
 * <li>判据2：同一群系不同阶段——桶模板不随 tier 变（群系风格不变），规模由 blueprint 种子变；</li>
 * <li>判据3：不同群系同阶段——同 tier 下相邻桶的模板互不相同（群系风格有区分度）；</li>
 * <li>判据4：有界种子集合 = 4+6+12+14，且与 CityPlots.HOUSE_CAP 对齐，index 取模后全覆盖。</li>
 * </ul>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class BiomeStyleBucketGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static void log(String line) {
        System.out.println("[BiomeStyleBucket] " + line);
        System.out.flush();
        LOGGER.info("[BiomeStyleBucket] {}", line);
    }

    private static Set<BiomeTagProfile.Tag> tags(BiomeTagProfile.Tag... items) {
        Set<BiomeTagProfile.Tag> set = new LinkedHashSet<>();
        for (BiomeTagProfile.Tag t : items) {
            set.add(t);
        }
        return set;
    }

    /** 判据1：标签组合 -> 桶 -> 模板，逐条钉死。 */
    @GameTest(template = "empty", timeoutTicks = 300)
    public void biome_tags_classify_into_style_buckets(GameTestHelper helper) {
        check(helper, "is_forest", BiomeStyleBucket.FOREST, "birch", tags(BiomeTagProfile.Tag.FOREST));
        check(helper, "is_jungle", BiomeStyleBucket.JUNGLE, "jungle",
                tags(BiomeTagProfile.Tag.JUNGLE, BiomeTagProfile.Tag.HOT, BiomeTagProfile.Tag.WET));
        check(helper, "is_desert", BiomeStyleBucket.DESERT, "sand",
                tags(BiomeTagProfile.Tag.DESERT, BiomeTagProfile.Tag.HOT, BiomeTagProfile.Tag.DRY));
        check(helper, "is_savanna", BiomeStyleBucket.SAVANNA, "sand", tags(BiomeTagProfile.Tag.SAVANNA));
        check(helper, "is_badlands", BiomeStyleBucket.BADLANDS, "sand", tags(BiomeTagProfile.Tag.BADLANDS));
        check(helper, "is_cold+is_snowy", BiomeStyleBucket.SNOWY, null,
                tags(BiomeTagProfile.Tag.COLD, BiomeTagProfile.Tag.SNOWY));
        check(helper, "is_mountain", BiomeStyleBucket.MOUNTAIN, null, tags(BiomeTagProfile.Tag.MOUNTAIN));
        check(helper, "is_plains", BiomeStyleBucket.PLAINS, null,
                tags(BiomeTagProfile.Tag.PLAINS, BiomeTagProfile.Tag.TEMPERATE));
        check(helper, "empty", BiomeStyleBucket.DEFAULT, null, tags());
        log("classify_ok=9");
        helper.succeed();
    }

    private static void check(GameTestHelper helper, String label, BiomeStyleBucket expectedBucket,
                              String expectedTemplate, Set<BiomeTagProfile.Tag> tagSet) {
        BiomeStyleBucket bucket = BiomeStyleBucket.classify(tagSet);
        if (bucket != expectedBucket) {
            helper.fail("[BiomeStyleBucket] " + label + " 桶=" + bucket + " 期望 " + expectedBucket);
        }
        String template = bucket.templateFor(1);
        if (expectedTemplate == null ? template != null : !expectedTemplate.equals(template)) {
            helper.fail("[BiomeStyleBucket] " + label + " 模板=" + template + " 期望 " + expectedTemplate);
        }
        log(label + " -> bucket=" + bucket.id() + " template=" + template);
    }

    /** 判据2：同一群系不同阶段——模板不随 tier 变（群系风格不变），但种子随 tier 变（规模变）。 */
    @GameTest(template = "empty", timeoutTicks = 300)
    public void same_biome_keeps_style_across_tiers(GameTestHelper helper) {
        for (BiomeStyleBucket bucket : new BiomeStyleBucket[] {BiomeStyleBucket.FOREST, BiomeStyleBucket.JUNGLE,
                BiomeStyleBucket.DESERT}) {
            String styleTier1 = bucket.templateFor(1);
            String styleTier4 = bucket.templateFor(4);
            if (styleTier1 == null ? styleTier4 != null : !styleTier1.equals(styleTier4)) {
                helper.fail("[BiomeStyleBucket] " + bucket.id() + " 模板随 tier 变了: " + styleTier1 + " vs " + styleTier4);
            }
            long seedTier1 = BlueprintSeeds.seed(1, 0);
            long seedTier4 = BlueprintSeeds.seed(4, 0);
            if (seedTier1 == seedTier4) {
                helper.fail("[BiomeStyleBucket] " + bucket.id() + " tier1/tier4 种子相同，规模不会变");
            }
            log("same_biome bucket=" + bucket.id() + " template=" + styleTier1
                    + " seed(t1,0)!=seed(t4,0)");
        }
        helper.succeed();
    }

    /** 判据3：不同群系同阶段——同 tier 下相邻桶模板互不相同（有区分度）。 */
    @GameTest(template = "empty", timeoutTicks = 300)
    public void different_biomes_differ_at_same_tier(GameTestHelper helper) {
        String forest = BiomeStyleBucket.FOREST.templateFor(1);
        String jungle = BiomeStyleBucket.JUNGLE.templateFor(1);
        String desert = BiomeStyleBucket.DESERT.templateFor(1);
        if (forest == null || jungle == null || desert == null) {
            helper.fail("[BiomeStyleBucket] 有区分度的桶模板不该为空: " + forest + "/" + jungle + "/" + desert);
        }
        if (forest.equals(jungle) || forest.equals(desert) || jungle.equals(desert)) {
            helper.fail("[BiomeStyleBucket] 不同群系同 tier 模板撞车: " + forest + "/" + jungle + "/" + desert);
        }
        log("different_biomes forest=" + forest + " jungle=" + jungle + " desert=" + desert);
        helper.succeed();
    }

    /** 判据4：有界种子集合与 HOUSE_CAP 对齐，index 取模全覆盖。 */
    @GameTest(template = "empty", timeoutTicks = 300)
    public void bounded_seed_set_matches_house_cap(GameTestHelper helper) {
        int expected = 0;
        for (int tier = 1; tier <= 4; tier++) {
            expected += CityPlots.HOUSE_CAP[tier];
        }
        int actual = BlueprintSeeds.all().size();
        if (actual != expected) {
            helper.fail("[BiomeStyleBucket] 有界种子数=" + actual + " 期望 " + expected);
        }
        for (int tier = 1; tier <= 4; tier++) {
            if (BlueprintSeeds.capForTier(tier) != CityPlots.HOUSE_CAP[tier]) {
                helper.fail("[BiomeStyleBucket] tier" + tier + " cap 漂移: "
                        + BlueprintSeeds.capForTier(tier) + " vs " + CityPlots.HOUSE_CAP[tier]);
            }
        }
        for (BlueprintSeeds.Entry e : BlueprintSeeds.all()) {
            int cap = BlueprintSeeds.capForTier(e.tier());
            if (e.index() < 0 || e.index() >= cap) {
                helper.fail("[BiomeStyleBucket] seed 越界 tier=" + e.tier() + " index=" + e.index());
            }
        }
        log("bounded_seeds=" + actual + " expected=" + expected);
        helper.succeed();
    }
}
