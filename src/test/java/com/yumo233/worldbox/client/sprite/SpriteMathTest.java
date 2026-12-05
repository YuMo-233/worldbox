package com.yumo233.worldbox.client.sprite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.sprite.SpriteMath.CityLod;
import com.yumo233.worldbox.client.sprite.SpriteMath.HousePlacement;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/** 像素精灵纯计算测试：G53 城 LOD、G54 散房、G55 树落点。 */
class SpriteMathTest {

    // ------------------------------------------------------------ G53

    @Test
    void lodThresholdsMatchSpec() {
        // 工单 G53：d = 10 → DOT、20 → PILE、60 → SCATTER（两条边界 12 / 48，单位是艺术像素）
        assertEquals(CityLod.DOT, SpriteMath.cityLod(10.0, null), "10px 应只画一个点");
        assertEquals(CityLod.PILE, SpriteMath.cityLod(20.0, null), "20px 应画小房子堆");
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(60.0, null), "60px 应撒房子");
        // 边界两侧
        assertEquals(CityLod.DOT, SpriteMath.cityLod(11.9, null));
        assertEquals(CityLod.PILE, SpriteMath.cityLod(12.1, null));
        assertEquals(CityLod.PILE, SpriteMath.cityLod(47.9, null));
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(48.1, null));
    }

    @Test
    void lodHysteresisHoldsPreviousInsideBand() {
        // 两条边界各 ±10%：12 → 10.8..13.2，48 → 43.2..52.8，带内保持上次档。
        assertEquals(CityLod.DOT, SpriteMath.cityLod(12.6, CityLod.DOT));
        assertEquals(CityLod.PILE, SpriteMath.cityLod(11.4, CityLod.PILE));
        assertEquals(CityLod.PILE, SpriteMath.cityLod(50.0, CityLod.PILE));
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(45.0, CityLod.SCATTER));
        // 明确越过另一沿才切。
        assertEquals(CityLod.PILE, SpriteMath.cityLod(13.3, CityLod.DOT));
        assertEquals(CityLod.DOT, SpriteMath.cityLod(10.7, CityLod.PILE));
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(53.0, CityLod.PILE));
        assertEquals(CityLod.PILE, SpriteMath.cityLod(43.0, CityLod.SCATTER));
        // 一帧跨两档（俯瞰拉近 / 拉远）也要对
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(60.0, CityLod.DOT));
        assertEquals(CityLod.DOT, SpriteMath.cityLod(5.0, CityLod.SCATTER));
    }

    @Test
    void dotCellsAreStableAndSparserWithStride() {
        assertTrue(SpriteMath.dotCellKeeps(17, 23, 1), "模数 1 = 每格都留");
        boolean first = SpriteMath.dotCellKeeps(17, 23, 4);
        for (int i = 0; i < 10; i++) {
            assertEquals(first, SpriteMath.dotCellKeeps(17, 23, 4), "同一格必须永远同一个结论");
        }
        int kept = 0;
        for (int x = 0; x < 40; x++) {
            for (int z = 0; z < 40; z++) {
                if (SpriteMath.dotCellKeeps(x, z, 4)) {
                    kept++;
                }
            }
        }
        // 1600 格留下约 1/4；二项分布标准差约 17，±100 是很宽的界
        assertTrue(kept > 300 && kept < 500, "1600 格里留下 " + kept + " 格，应在 1/4 附近");
    }


    // ------------------------------------------------------------ G54

    @Test
    void houseScatterIsDeterministicAndCitySpecific() {
        List<HousePlacement> a = SpriteMath.scatterHouses(12, 3, 500, 42);
        List<HousePlacement> b = SpriteMath.scatterHouses(12, 3, 500, 42);
        assertEquals(a, b, "同一 cityId 两次调用必须逐位相同");
        List<HousePlacement> other = SpriteMath.scatterHouses(13, 3, 500, 42);
        assertNotEquals(a, other, "不同 cityId 不能是同一套位置");
        assertFalse(a.isEmpty());
    }

    @Test
    void houseCountCappedAndInsideRadius() {
        for (int tier = 0; tier <= 4; tier++) {
            for (int population : new int[] {0, 120, 800, 100000}) {
                List<HousePlacement> houses = SpriteMath.scatterHouses(5, tier, population, 62);
                assertTrue(houses.size() <= SpriteMath.HOUSE_CAP,
                        "散房超过上限：" + houses.size());
                assertEquals(SpriteMath.houseCount(tier, population), houses.size(),
                        "数量应等于 houseCount");
                double radius = SpriteMath.houseRadius(62);
                for (HousePlacement h : houses) {
                    double d = Math.sqrt(h.dx() * h.dx() + h.dz() * h.dz());
                    assertTrue(d <= radius + 1e-3,
                            "散房出圈：d=" + d + " > " + radius);
                    assertTrue(h.blocks() >= SpriteMath.HOUSE_MIN_BLOCKS
                                    && h.blocks() <= SpriteMath.HOUSE_MAX_BLOCKS,
                            "房子边长应在 " + SpriteMath.HOUSE_MIN_BLOCKS + "~" + SpriteMath.HOUSE_MAX_BLOCKS);
                }
            }
        }
    }

    @Test
    void houseCountGrowsWithTierAndPopulation() {
        assertTrue(SpriteMath.houseCount(2, 300) > SpriteMath.houseCount(1, 300));
        assertTrue(SpriteMath.houseCount(3, 900) > SpriteMath.houseCount(3, 100));
        assertEquals(SpriteMath.HOUSE_CAP, SpriteMath.houseCount(4, 100000), "封顶 48");
    }

    // ------------------------------------------------------------ 相机口径（渲染器的剔除与 LOD 都靠它）

    @Test
    void pixelsPerBlockMatchesPerspectiveProjection() {
        float fovY = (float) Math.toRadians(70);
        float ppb = SpriteMath.pixelsPerBlock(1080f, fovY);
        assertEquals(1080.0 / (2 * Math.tan(fovY / 2)), ppb, 1e-3, "每格像素数");
        // 70° 视场、1080 高：一格在 10 格外约 77 px
        assertEquals(77.1, SpriteMath.projectedDiameterPx(1, 10, ppb), 0.5, "10 格外 1 格的投影");
        // 距离翻倍 → 像素减半
        assertEquals(SpriteMath.projectedDiameterPx(40, 100, ppb) / 2,
                SpriteMath.projectedDiameterPx(40, 200, ppb), 1e-6, "投影直径随距离反比");
        assertEquals(0.0, SpriteMath.projectedDiameterPx(40, 0, ppb) - SpriteMath.projectedDiameterPx(40, 1, ppb),
                1e-6, "距离 0 按 1 处理，不许炸");
    }

    // ------------------------------------------------------------ G55

    @Test
    void treesOnlyOnForestAndDeterministic() {
        int forestTrees = 0;
        int nonForestTrees = 0;
        for (int z = 0; z < 120; z++) {
            for (int x = 0; x < 120; x++) {
                boolean forest = SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, TerrainPalette.FOREST);
                boolean grass = SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, TerrainPalette.GRASS);
                boolean again = SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, TerrainPalette.FOREST);
                assertEquals(forest, again, "同 seed 同结果");
                assertFalse(grass, "非森林格不许长树：" + x + "," + z);
                if (forest) {
                    forestTrees++;
                }
                if (SpriteMath.treeAt(SpriteMath.TREE_SALT, x, z, TerrainPalette.SAND)) {
                    nonForestTrees++;
                }
            }
        }
        assertEquals(0, nonForestTrees, "非森林 0 棵");
        // 120² 个森林格里按 1/6 概率，期望 2400 棵，允许 3σ 波动。
        assertTrue(forestTrees > 2000 && forestTrees < 2800,
                "树密度偏离 1/6：" + forestTrees + "/14400");
    }

    @Test
    void treeSizesStayInRange() {
        Set<Integer> sizes = new HashSet<>();
        for (int x = 0; x < 40; x++) {
            for (int z = 0; z < 40; z++) {
                int blocks = SpriteMath.treeBlocks(SpriteMath.TREE_SALT, x, z);
                sizes.add(blocks);
                assertTrue(blocks >= SpriteMath.TREE_MIN_BLOCKS && blocks <= SpriteMath.TREE_MAX_BLOCKS,
                        "树尺寸越界：" + blocks);
            }
        }
        assertEquals(Set.of(4, 5, 6), sizes, "4/5/6 三档都要出现");
    }

    // ------------------------------------------------------------ 返工：房子的屏幕最小尺寸 + 小房子堆

    /** 真实的「距离 1 格处像素焦距」（480 px 高、70° 垂直视场）。 */
    private static final float PPB = SpriteMath.pixelsPerBlock(480.0f, (float) Math.toRadians(70.0));

    @Test
    void minScreenBlocksKeepsBaseSizeUpClose() {
        // 近距离：屏幕上本来就够大，不许被抬大，也不许比房子的基准尺寸更小。
        assertEquals(4.0f, SpriteMath.minScreenBlocks(1.0, PPB, 24.0f, 4.0f), 1.0E-4f, "1 格处应保持 4 格");
        assertEquals(4.0f, SpriteMath.minScreenBlocks(50.0, PPB, 24.0f, 4.0f), 1.0E-4f,
                "50 格处 4 格宽的房子投 27 px，已经超过 24 px 兜底，不该被抬");
    }

    @Test
    void minScreenBlocksGrowsWithDistanceToTheQuantizedTier() {
        double distance = 830.0;
        float blocks = SpriteMath.minScreenBlocks(distance, PPB, 24.0f, 4.0f);
        double wanted = 24.0 / PPB * distance;
        assertTrue(blocks >= wanted, "返回值必须不小于连续解：" + blocks + " < " + wanted);
        assertTrue(blocks >= 4.0f, "不许比基准小");
        // 是 4 * 1.15^k 的档位，且是「向上取到的第一档」。
        double k = Math.round(Math.log(blocks / 4.0) / Math.log(SpriteMath.ICON_TIER_RATIO));
        assertEquals(blocks, 4.0 * StrictMath.pow(SpriteMath.ICON_TIER_RATIO, k), 1.0E-3, "必须是 1.15 倍档位");
        assertTrue(4.0 * StrictMath.pow(SpriteMath.ICON_TIER_RATIO, k - 1) < wanted,
                "上一档应当还满足不了需求，否则就该停在上一档");
        double onScreen = SpriteMath.projectedDiameterPx(blocks, distance, PPB);
        assertTrue(onScreen >= 24.0 * 0.999, "屏幕上至少 24 px，实际 " + onScreen);
    }

    @Test
    void minScreenBlocksIsQuantizedSoDistanceJitterDoesNotRebuild() {
        double distance = 830.0;
        float center = SpriteMath.minScreenBlocks(distance, PPB, 24.0f, 4.0f);
        // 先在 center 这一档上「记住」它，然后距离抖 ±5%：带内必须原样返回，不许翻档。
        assertEquals(center, SpriteMath.minScreenBlocks(distance * 1.05, PPB, 24.0f, 4.0f, center), 0.0f,
                "距离 +5% 不许跨档（跨档就每帧重建）");
        assertEquals(center, SpriteMath.minScreenBlocks(distance * 0.95, PPB, 24.0f, 4.0f, center), 0.0f,
                "距离 -5% 不许跨档");
        // 跨到下一档才算数：距离翻倍必须真的换了档位。
        assertTrue(SpriteMath.minScreenBlocks(distance * 2.0, PPB, 24.0f, 4.0f, center) > center * 1.15f * 0.99f,
                "距离翻倍应该抬到更高的档位");
        // 反过来也稳：从更高的档位回看，往回 5% 同样不许掉档。
        float far = SpriteMath.minScreenBlocks(distance * 2.0, PPB, 24.0f, 4.0f, center);
        assertEquals(far, SpriteMath.minScreenBlocks(distance * 2.0 * 0.95, PPB, 24.0f, 4.0f, far), 0.0f,
                "从高档位往回抖 5% 也不许掉档");
    }

    @Test
    void pileHouseCountIsThreeToFiveAndDeterministic() {
        Set<Integer> seen = new HashSet<>();
        for (int cityId = 0; cityId < 200; cityId++) {
            int count = SpriteMath.pileHouseCount(cityId);
            seen.add(count);
            assertTrue(count >= SpriteMath.PILE_MIN_HOUSES && count <= SpriteMath.PILE_MAX_HOUSES,
                    "城 " + cityId + " 的小房子堆越界：" + count);
            assertEquals(count, SpriteMath.pileHouseCount(cityId), "同一座城每帧必须一样（不许闪）");
        }
        assertEquals(Set.of(3, 4, 5), seen, "3/4/5 三档都要出现");
    }

    @Test
    void pileHousesSpreadOutSoEachHouseIsCountable() {
        // 24 px 下限 + 800 格机位的实际档位：4 * 1.15^21 ≈ 75.3 格，一座城一堆房子就这么宽
        float houseBlocks = 75.3f;
        double minGap = SpriteMath.pileMinGap(houseBlocks);
        double radius = SpriteMath.pileRadius(40, houseBlocks);
        double outer = radius * 1.15 + 1.0E-3; // 半径各自外抖 ≤12%，外接圆再多一点余量
        for (int cityId = 0; cityId < 50; cityId++) {
            List<HousePlacement> pile = SpriteMath.pileHouses(cityId, 40, houseBlocks);
            assertTrue(pile.size() >= 2, "城 " + cityId + " 的小房子堆只剩 " + pile.size() + " 栋，屏幕上一栋看不出是城");
            assertTrue(pile.size() <= SpriteMath.pileHouseCount(cityId), "不会比 pileHouseCount 多");
            assertEquals(pile, SpriteMath.pileHouses(cityId, 40, houseBlocks), "同一座城同一套位置（不许重撒）");
            for (HousePlacement house : pile) {
                double r = Math.hypot(house.dx(), house.dz());
                assertTrue(r <= outer, "城 " + cityId + " 的房子离城心 " + r + " 格，超出堆半径 " + radius);
            }
            for (int i = 0; i < pile.size(); i++) {
                for (int j = i + 1; j < pile.size(); j++) {
                    double gap = Math.hypot(pile.get(i).dx() - pile.get(j).dx(),
                            pile.get(i).dz() - pile.get(j).dz());
                    assertTrue(gap >= minGap - 1.0E-3,
                            "城 " + cityId + " 的两栋房子中心距只有 " + gap + " 格，屋子会叠成一坨（下限 " + minGap + "）");
                }
            }
        }
    }

    @Test
    void pileGapAndRadiusFollowHouseWidth() {
        // 间距 = 两栋半宽之和 × 1.1：房子多大，缝就多大（写死 2 格会被兜底放大后的房子叠穿）
        assertEquals(4.0 * 1.1, SpriteMath.pileMinGap(4.0f), 1.0E-9, "最小房子 4 格");
        assertEquals(75.3 * 1.1, SpriteMath.pileMinGap(75.3f), 1.0E-3, "俯瞰档位 75.3 格");
        // 近处（房子只有 4 格）半径仍然只跟疆域走，不被间距撑大
        assertEquals(SpriteMath.houseRadius(40), SpriteMath.pileRadius(40, 4.0f), 1.0E-9);
        assertEquals(22.0, SpriteMath.pileRadius(40, 4.0f), 1.0E-9, "疆域 40 → 22 格（跟散房同一口径）");
        // 远处（房子 75.3 格）半径必须让三栋摆成三角：≥ gap / √3
        assertTrue(SpriteMath.pileRadius(40, 75.3f) >= SpriteMath.pileMinGap(75.3f) / Math.sqrt(3.0),
                "堆半径撑不开三栋，一堆必然叠成一团");
    }

    @Test
    void treeExclusionRadiusFollowsHouseFootprintPlusHalfTree() {
        // 近景（房子 4 格宽）：散房半径 22 + 半栋房子 2 + 半棵树 3 = 27
        assertEquals(27.0, SpriteMath.treeExclusionRadius(40, (float) SpriteMath.HOUSE_MIN_BLOCKS), 1.0E-9);
        assertEquals(13.0, SpriteMath.treeExclusionRadius(1, (float) SpriteMath.HOUSE_MIN_BLOCKS), 1.0E-9,
                "小城散房保底 8 + 2 + 3");
        // 俯瞰（房子兜底到 75.3 格宽）：堆半径 49.7 + 半栋房子 37.65 + 半棵树 3 ≈ 90.4
        float overviewHouse = 75.3f;
        double expected = SpriteMath.pileRadius(40, overviewHouse) + overviewHouse / 2.0
                + SpriteMath.TREE_MAX_BLOCKS / 2.0;
        assertEquals(expected, SpriteMath.treeExclusionRadius(40, overviewHouse), 1.0E-9);
        assertTrue(SpriteMath.treeExclusionRadius(40, overviewHouse) > 90.0,
                "俯瞰时禁区必须罩住整堆房子（堆半径 49.7 + 房子半宽 37.6），不然树照旧长在房子中间");
    }
}
