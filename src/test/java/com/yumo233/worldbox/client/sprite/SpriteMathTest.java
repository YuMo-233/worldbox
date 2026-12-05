package com.yumo233.worldbox.client.sprite;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.sprite.SpriteMath.CityIcon;
import com.yumo233.worldbox.client.sprite.SpriteMath.CityLod;
import com.yumo233.worldbox.client.sprite.SpriteMath.HousePlacement;
import com.yumo233.worldbox.sandbox.TerrainPalette;

/** 像素精灵纯计算测试：G53 城 LOD、G54 散房、G55 树落点。 */
class SpriteMathTest {

    // ------------------------------------------------------------ G53

    @Test
    void lodThresholdsMatchSpec() {
        assertEquals(CityLod.ICON, SpriteMath.cityLod(43.0, null), "43px 应画城图标");
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(53.0, null), "53px 应撒房子");
        assertEquals(CityLod.ICON, SpriteMath.cityLod(47.9, null));
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(48.1, null));
    }

    @Test
    void lodHysteresisHoldsPreviousInsideBand() {
        // 48±10% = 43.2..52.8：带内保持上次。
        assertEquals(CityLod.ICON, SpriteMath.cityLod(50.0, CityLod.ICON));
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(45.0, CityLod.SCATTER));
        // 明确越过另一沿才切。
        assertEquals(CityLod.SCATTER, SpriteMath.cityLod(53.0, CityLod.ICON));
        assertEquals(CityLod.ICON, SpriteMath.cityLod(43.0, CityLod.SCATTER));
    }

    @Test
    void capitalAndHighTierUseCastle() {
        assertEquals(CityIcon.CASTLE, SpriteMath.cityIcon(7, 7, 1), "首都用城堡");
        assertEquals(CityIcon.CASTLE, SpriteMath.cityIcon(9, 7, 3), "tier3 用城堡");
        assertEquals(CityIcon.HOUSE, SpriteMath.cityIcon(9, 7, 2), "非首都 tier2 用房子");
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

    @Test
    void overviewSwitchesOnCameraHeight() {
        assertTrue(SpriteMath.isOverview(200, 100), "高出地表 100 格算俯瞰");
        assertFalse(SpriteMath.isOverview(110, 100), "只高 10 格算近景");
        assertTrue(SpriteMath.isOverview(60, -1), "没有高度图按俯瞰处理（全画不吃亏）");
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
}
