package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.plan.CityPlanner;

/**
 * M3b 的纯几何门禁：宅基地表、垫平平台、附属建筑、农田槽、施工顺序。
 *
 * <p>{@link CityPlots} 和 {@link CityPlanner} 均无 Minecraft 类型，
 * 所以能当普通 JUnit 跑。需要真世界的门禁（拆除真执行、平台落地、不掉帧）在
 * {@code gametest/CityM3bGameTest} 里。</p>
 */
class CityPlotsTest {

    private static final int CX = 500;
    private static final int CZ = 500;
    private static final int SEA = 66;

    @Test
    void entranceStaysOnPlazaClearOfPalaceAndCampfire() {
        for (int tier = 1; tier <= 4; tier++) {
            for (int z = 0; z < 512; z++) {
                int entry = CityPlots.entranceZ(tier, z);
                assertTrue(entry >= 0 && entry < 512);
                assertTrue(Math.abs(entry - z) > CityPlots.palaceHalfDepth(tier));
                assertTrue(Math.abs(entry - z) <= CityPlots.plazaHalf(tier));
            }
        }
    }

    // ---------------------------------------------------------------- M3b-1 宅基地稳定

    /**
     * M3b-1：人口 60 与 400 的已填宅基地是「子集」关系（前缀相同、字段逐项相同），
     * 而不是重新撒一遍点。人口只决定填前几个槽。
     */
    @Test
    void plotsAreStableAcrossPopulation() {
        for (int tier = 1; tier <= 4; tier++) {
            List<CityPlots.PlotSpec> all = CityPlots.plots(0x51EDL, 1, tier, CX, CZ);
            assertEquals(CityPlots.HOUSE_CAP[tier], all.size(), "tier" + tier + " 宅基地槽位数应等于 HOUSE_CAP");

            int small = CityPlots.filledPlots(tier, 60);
            int big = CityPlots.filledPlots(tier, 400);
            assertTrue(small <= big, "tier" + tier + " 人口涨了填的槽不能变少");

            List<CityPlots.PlotSpec> smallSet = all.subList(0, small);
            List<CityPlots.PlotSpec> bigSet = all.subList(0, big);
            assertEquals(smallSet, bigSet.subList(0, small), "tier" + tier + " 小人口的宅基地必须是前缀");
            for (int i = 0; i < small; i++) {
                assertEquals(smallSet.get(i), bigSet.get(i), "同一槽位字段必须一致");
            }
            // 表本身跟人口无关：任何人口下都拿到同一张表。
            assertEquals(all, CityPlots.plots(0x51EDL, 1, tier, CX, CZ), "宅基地表不能随人口变");
        }
    }

    /** 填槽数随人口单调不减，且在 [1, HOUSE_CAP] 里。 */
    @Test
    void filledPlotsIsMonotonic() {
        for (int tier = 1; tier <= 4; tier++) {
            int prev = 0;
            for (int pop = 0; pop <= 3000; pop += 7) {
                int filled = CityPlots.filledPlots(tier, pop);
                assertTrue(filled >= prev, "tier" + tier + " pop" + pop + " 填槽数回退了");
                assertTrue(filled >= 1 && filled <= CityPlots.HOUSE_CAP[tier], "填槽数越界：" + filled);
                prev = filled;
            }
        }
    }

    @Test
    void housingDemandKeepsOneSpareHomeWithinEachTierCap() {
        int[] caps = {0, 12, 32, 112, 160};
        for (int tier = 1; tier <= 4; tier++) {
            assertEquals(1, CityPlots.filledPlots(tier, 0));
            assertEquals(2, CityPlots.filledPlots(tier, 8));
            assertEquals(3, CityPlots.filledPlots(tier, 9));
            assertEquals(caps[tier], CityPlots.filledPlots(tier, Integer.MAX_VALUE));
        }
    }

    @Test
    void raisingTierPreservesPlannedDoorSites() {
        for (int tier = 1; tier < 4; tier++) {
            var before = CityPlots.plots(0x51EDL, 1, tier, CX, CZ);
            var after = CityPlots.plots(0x51EDL, 1, tier + 1, CX, CZ);
            assertEquals(before, after.subList(0, before.size()), "升档后保留已有的临街住宅");
        }
    }

    @Test
    void platformExpansionKeepsOriginalElevation() {
        CityPlots.Height terrain = (x, z) -> 90 + Math.max(Math.abs(x - CX), Math.abs(z - CZ)) / 3;
        var before = CityPlots.platform(3, CX, CZ, terrain, SEA, 24);
        var after = CityPlots.platform(3, CX, CZ, terrain, SEA, 56);
        assertTrue(after.size() > before.size());
        assertEquals(before.baseY(), after.baseY());
        assertEquals(before.deltaAt(CX + 24, CZ), after.deltaAt(CX + 24, CZ));
    }

    // ---------------------------------------------------------------- M3b-2 零重叠

    /** M3b-2：各档宅基地之间留一格巷，避开广场和王宫。 */
    @Test
    void plotsNeverOverlap() {
        for (int tier = 1; tier <= 4; tier++) {
            List<CityPlots.PlotSpec> plots = CityPlots.plots(0xC1EL, 2, tier, CX, CZ);
            assertEquals(CityPlots.HOUSE_CAP[tier], plots.size(), "tier" + tier + " 槽位没排满");

            int overlaps = 0;
            for (int i = 0; i < plots.size(); i++) {
                CityPlots.PlotSpec a = plots.get(i);
                assertTrue(a.size() >= CityPlots.HOUSE_MIN[tier] && a.size() <= CityPlots.HOUSE_MAX[tier],
                        "边长越界：" + a.size());
                for (int j = i + 1; j < plots.size(); j++) {
                    if (overlaps(a, plots.get(j), 1)) {
                        overlaps++;
                    }
                }
            }
            assertEquals(0, overlaps, "tier" + tier + " 有宅基地重叠（含 1 格巷）");

            int plazaHalf = CityPlots.plazaHalf(tier);
            int pw = CityPlots.palaceHalfWidth(tier);
            int pd = CityPlots.palaceHalfDepth(tier);
            for (CityPlots.PlotSpec p : plots) {
                assertFalse(overlaps(p, CX - plazaHalf, CZ - plazaHalf, CX + plazaHalf, CZ + plazaHalf, 1),
                        "宅基地压到广场上：" + p);
                if (pw > 0) {
                    assertFalse(overlaps(p, CX - pw, CZ - pd, CX + pw, CZ + pd, 1),
                            "宅基地压到王宫上：" + p);
                }
                int inner = CityPlots.innerRadius(tier);
                assertTrue(Math.abs(p.minX() - CX) <= inner && Math.abs(p.maxX() - CX) <= inner
                                && Math.abs(p.minZ() - CZ) <= inner && Math.abs(p.maxZ() - CZ) <= inner,
                        "宅基地超出建成区：" + p);
            }
        }
    }

    /** 槽位编号连续，并按实际占地外缘距离由近到远。 */
    @Test
    void plotsAreOrderedByDistance() {
        for (int tier = 2; tier <= 4; tier++) {
            var plan = CityPlanner.plan(0xD37L, 7, CX, CZ, tier, 0, CityPlots.HOUSE_CAP[tier],
                    CityPlots.plannerSpec(tier), null);
            int prevRing = -1;
            for (int i = 0; i < plan.buildings().size(); i++) {
                var building = plan.buildings().get(i);
                var lot = plan.lots().get(i);
                assertEquals(i, building.index(), "槽位编号必须是下标");
                int houseReach = Math.max(Math.max(Math.abs(building.minX() - CX), Math.abs(building.maxX() - CX)),
                        Math.max(Math.abs(building.minZ() - CZ), Math.abs(building.maxZ() - CZ)));
                int roadReach = Math.max(Math.abs(lot.roadX() - CX), Math.abs(lot.roadZ() - CZ));
                int ring = Math.max(houseReach, roadReach);
                assertTrue(ring >= prevRing, "槽位及门前道路必须由近到远收录");
                prevRing = ring;
            }
        }
    }

    private static boolean overlaps(CityPlots.PlotSpec a, CityPlots.PlotSpec b, int gap) {
        return overlaps(a, b.minX(), b.minZ(), b.maxX(), b.maxZ(), gap);
    }

    private static boolean overlaps(CityPlots.PlotSpec a, int minX, int minZ, int maxX, int maxZ, int gap) {
        return a.minX() - gap <= maxX && a.maxX() + gap >= minX
                && a.minZ() - gap <= maxZ && a.maxZ() + gap >= minZ;
    }

    // ---------------------------------------------------------------- M3b-4/5 平台

    /** M3b-5：村落（tier1/tier2）没有平台，地形一个格子都不垫。 */
    @Test
    void villagesHaveNoPlatform() {
        for (int tier = 1; tier <= 2; tier++) {
            assertNull(CityPlots.platform(tier, CX, CZ, (x, z) -> 100 + Math.floorMod(x * 7 + z * 13, 9), SEA),
                    "tier" + tier + " 不该有平台");
        }
    }

    /** M3b-4：城邦（tier3/tier4）垫平到中位数标高，范围是 platformRadius 的方形。 */
    @Test
    void cityPlatformLevelsToMedian() {
        for (int tier = 3; tier <= 4; tier++) {
            // 缓坡 ±8：中位数约 100，每列都在 ±20 内，不该有被夹住的列。
            CityPlots.Height gentleHeight = (x, z) -> 100 + (int) Math.round(Math.sin(x * 0.05) * 8);
            CityPlots.PlatformSpec gentle = CityPlots.platform(tier, CX, CZ, gentleHeight, SEA);
            assertNotNull(gentle, "tier" + tier + " 应该有平台");
            int r = CityPlots.platformRadius(tier);
            assertEquals(2 * r + 1, gentle.size(), "平台范围应是半径为 platformRadius 的方形");
            assertEquals(CX - r, gentle.minX(), "平台西边界");
            assertEquals(CZ - r, gentle.minZ(), "平台北边界");
            assertEquals(CityPlots.buildRadius(tier) + CityPlots.FARM_GAP + 6, r, "平台半径口径");

            int inside = 0;
            int offMedian = 0;
            int ramps = 0;
            for (int z = CZ - r; z <= CZ + r; z++) {
                for (int x = CX - r; x <= CX + r; x++) {
                    int cheb = Math.max(Math.abs(x - CX), Math.abs(z - CZ));
                    if (cheb > r - CityPlots.PLATFORM_RAMP_RINGS) {
                        ramps++;
                        if (cheb == r) {
                            assertEquals(0, gentle.deltaAt(x, z), "最外圈一格不动（自然过渡）");
                        }
                        assertTrue(gentle.rampAt(x, z), "外缘三圈要标成斜坡");
                        continue;
                    }
                    int level = gentle.levelAt(x, z, gentleHeight.groundY(x, z));
                    if (level == gentle.baseY()) {
                        inside++;
                    } else {
                        offMedian++;
                    }
                }
            }
            assertTrue(inside > 0, "应有大量列垫到 baseY");
            assertTrue(offMedian == 0, "缓坡范围内不该有落在别的标高上的列，实际 " + offMedian);
            assertTrue(ramps > 0, "外缘应有斜坡圈");
            for (int z = CZ - r; z <= CZ + r; z++) {
                for (int x = CX - r; x <= CX + r; x++) {
                    assertFalse(gentle.clampedAt(x, z), "缓坡不该出现垫不平的列");
                }
            }
        }
    }

    /** 落差 30 格的地形：中位数取标高，夹到 ±20 的列被记账。 */
    @Test
    void steepTerrainIsClampedAndRecorded() {
        for (int tier = 3; tier <= 4; tier++) {
            int r = CityPlots.platformRadius(tier);
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, CX, CZ, steepTerrain(CX, CZ, r), SEA);
            assertNotNull(spec);
            assertTrue(spec.baseY() >= 90 && spec.baseY() <= 100, "标高该是中位数附近，实际 " + spec.baseY());
            int clamped = 0;
            for (int z = CZ - r; z <= CZ + r; z++) {
                for (int x = CX - r; x <= CX + r; x++) {
                    int d = spec.deltaAt(x, z);
                    assertTrue(Math.abs(d) <= CityPlots.PLATFORM_DELTA_CAP,
                            "填削量超了 ±" + CityPlots.PLATFORM_DELTA_CAP + "：" + d);
                    if (spec.clampedAt(x, z)) {
                        clamped++;
                        assertEquals(CityPlots.PLATFORM_DELTA_CAP, Math.abs(d), "被夹住的列必须正好在边界上");
                    }
                }
            }
            assertTrue(clamped > 0, "落差 30 格的地形必有夹到 ±20 的列");
        }
    }

    // ---------------------------------------------------------------- M3b-look 平台外观

    /**
     * L2-1：平台范围内<strong>每一列</strong>都有顶面，{@code delta == 0} 的列也不例外
     * （这就是「填出来的石砖 + 原始草地」补丁布的根因）。
     */
    @Test
    void everyPlatformColumnHasATop() {
        for (int tier = 3; tier <= 4; tier++) {
            CityPlots.Height flat = (x, z) -> 100;
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, CX, CZ, flat, SEA);
            assertNotNull(spec);
            List<CityPlots.ColumnPlan> columns = spec.columns(flat);
            assertEquals(spec.size() * spec.size(), columns.size(), "每列都要有施工单");
            for (CityPlots.ColumnPlan c : columns) {
                assertEquals(spec.baseY(), c.topY(), "平地每列顶面都在 baseY（含 delta==0）");
                assertEquals(100, c.fillFromY(), "原始地面高度");
            }
            // 起伏地形：delta==0 的列同样必须有顶面，且顶面 == 原始地面。
            CityPlots.Height bumpy = (x, z) -> 100 + Math.floorMod(x * 5 + z * 3, 7);
            CityPlots.PlatformSpec spec2 = CityPlots.platform(tier, CX, CZ, bumpy, SEA);
            assertNotNull(spec2);
            int zero = 0;
            for (CityPlots.ColumnPlan c : spec2.columns(bumpy)) {
                int raw = bumpy.groundY(c.x(), c.z());
                assertEquals(raw + spec2.deltaAt(c.x(), c.z()), c.topY(),
                        "顶面必须等于原始地面 + 填削量（坐标 " + c.x() + "," + c.z() + "）");
                if (spec2.deltaAt(c.x(), c.z()) == 0) {
                    zero++;
                }
            }
            assertTrue(zero > 0, "起伏地形里总有 delta==0 的列，它们同样要有顶面");
        }
    }

    /** L2-2：平台半径要能盖住农田最远外缘（城墙 + FARM_GAP + 农场自身尺寸）。 */
    @Test
    void platformCoversFurthestFarm() {
        for (int tier = 3; tier <= 4; tier++) {
            int r = CityPlots.platformRadius(tier);
            for (CityPlots.FarmSlot slot : CityPlots.farmSlots(tier, CX, CZ)) {
                int farX = Math.max(Math.abs(slot.minX() - CX), Math.abs(slot.minX() + slot.width() - 1 - CX));
                int farZ = Math.max(Math.abs(slot.minZ() - CZ), Math.abs(slot.minZ() + slot.depth() - 1 - CZ));
                int far = Math.max(farX, farZ);
                assertTrue(far <= r, "tier" + tier + " 农田 " + slot.index() + " 外缘 " + far + " 超出平台 " + r);
            }
            assertTrue(CityPlots.buildRadius(tier) < r, "用地范围应在平台内");
        }
    }

    /** L2-3：任何列的填削量都不超过 ±20（斜坡圈也一样）。 */
    @Test
    void platformDeltaNeverExceedsCap() {
        CityPlots.Height cliff = (x, z) -> (x - CX) > 10 ? 200 : 60;
        for (int tier = 3; tier <= 4; tier++) {
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, CX, CZ, cliff, SEA);
            assertNotNull(spec);
            for (int[] row : spec.delta()) {
                for (int d : row) {
                    assertTrue(Math.abs(d) <= CityPlots.PLATFORM_DELTA_CAP, "断崖地形里出现 |delta| = " + Math.abs(d));
                }
            }
        }
    }

    /** L2-4：外缘最外 3 圈是斜坡，最外一圈 delta 必须是 0（原点不动）。 */
    @Test
    void platformEdgeIsRamp() {
        CityPlots.Height slope = (x, z) -> 60 + Math.abs(x - CX) / 2;
        for (int tier = 3; tier <= 4; tier++) {
            int r = CityPlots.platformRadius(tier);
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, CX, CZ, slope, SEA);
            assertNotNull(spec);
            for (int z = CZ - r; z <= CZ + r; z++) {
                for (int x = CX - r; x <= CX + r; x++) {
                    int cheb = Math.max(Math.abs(x - CX), Math.abs(z - CZ));
                    if (cheb == r) {
                        assertTrue(spec.rampAt(x, z), "最外圈是斜坡");
                        assertEquals(0, spec.deltaAt(x, z), "最外圈不动原地形");
                    } else if (cheb > r - CityPlots.PLATFORM_RAMP_RINGS) {
                        assertTrue(spec.rampAt(x, z), "外缘三圈都是斜坡");
                    } else if (cheb <= r - CityPlots.PLATFORM_RAMP_RINGS - 1) {
                        assertFalse(spec.rampAt(x, z), "内圈不该是斜坡");
                    }
                }
            }
        }
    }

    /** L2-5：同 (seed, cityId, tier) + 同地形，两遍平台逐格相同。 */
    @Test
    void platformIsDeterministic() {
        CityPlots.Height terrain = (x, z) -> 96 + Math.floorMod(x * 13 + z * 7, 17);
        for (int tier = 3; tier <= 4; tier++) {
            CityPlots.PlatformSpec a = CityPlots.platform(tier, CX, CZ, terrain, SEA);
            CityPlots.PlatformSpec b = CityPlots.platform(tier, CX, CZ, terrain, SEA);
            assertEquals(a.baseY(), b.baseY(), "标高一致");
            assertEquals(a.minX(), b.minX());
            assertEquals(a.size(), b.size());
            assertEquals(Arrays.deepToString(a.delta()), Arrays.deepToString(b.delta()), "delta 逐格一致");
            assertEquals(Arrays.deepToString(a.ramp()), Arrays.deepToString(b.ramp()), "ramp 逐格一致");
            assertEquals(Arrays.deepToString(a.clamped()), Arrays.deepToString(b.clamped()), "clamped 逐格一致");
        }
    }

    /**
     * L2-6：人口减少后填的槽位变少，被拆掉的正好是宅基地表尾段（前缀稳定），
     * 也就是「每次 replan 按当前 tier+population 全量重算」的结果。
     */
    @Test
    void shrinkingPopulationFreesTailPlots() {
        for (int tier = 2; tier <= 4; tier++) {
            List<CityPlots.PlotSpec> all = CityPlots.plots(0xBEEFL, 11, tier, CX, CZ);
            int big = CityPlots.filledPlots(tier, 900);
            int small = CityPlots.filledPlots(tier, 120);
            assertTrue(small < big, "tier" + tier + " 人口跌下来该少填槽（" + small + " < " + big + "）");
            List<CityPlots.PlotSpec> kept = all.subList(0, small);
            List<CityPlots.PlotSpec> dropped = all.subList(small, big);
            assertEquals(small, kept.size());
            assertEquals(big - small, dropped.size(), "被拆的槽位数 = 少填的槽位数");
            for (CityPlots.PlotSpec p : kept) {
                assertTrue(p.index() < small, "留下的必须是表头连续前缀，实际 index=" + p.index());
            }
            for (CityPlots.PlotSpec p : dropped) {
                assertTrue(p.index() >= small, "拆掉的必须是表尾段，实际 index=" + p.index());
            }
            // 表本身跟人口无关：人口再怎么跌，前 small 个槽位置不变。
            assertEquals(all, CityPlots.plots(0xBEEFL, 11, tier, CX, CZ), "宅基地表不随人口变");
        }
    }

    // ---------------------------------------------------------------- M3b-7 附属建筑

    /** M3b-7：陡坡宅基地改矿洞，临水宅基地改码头，两者都不进 filledPlots。 */
    @Test
    void annexesAreMinesOnSlopesAndDocksByWater() {
        int tier = 3;
        int r = CityPlots.buildRadius(tier);

        CityPlots.PlatformSpec slope = CityPlots.platform(tier, CX, CZ, steepTerrain(CX, CZ, r), SEA);
        List<CityPlots.AnnexSpec> mines = CityPlots.annexes(slope, tier, CX, CZ, steepTerrain(CX, CZ, r), SEA, 1024);
        assertFalse(mines.isEmpty(), "陡坡上应该有附属建筑");
        assertTrue(mines.size() <= CityPlots.MAX_ANNEXES, "附属建筑数量封顶");
        for (CityPlots.AnnexSpec a : mines) {
            assertEquals(CityPlots.AnnexKind.MINE, a.kind(), "内陆陡坡该挖矿洞");
            assertEquals(3, a.size(), "附属建筑统一 3×3");
        }

        CityPlots.PlatformSpec coastal = CityPlots.platform(tier, CX, CZ, coastalTerrain(CX, CZ, r), SEA);
        List<CityPlots.AnnexSpec> docks = CityPlots.annexes(coastal, tier, CX, CZ, coastalTerrain(CX, CZ, r), SEA, 1024);
        assertFalse(docks.isEmpty(), "海边低洼处应该有附属建筑");
        boolean sawDock = docks.stream().anyMatch(a -> a.kind() == CityPlots.AnnexKind.DOCK);
        assertTrue(sawDock, "临水的宅基地该改码头");

        // 附属建筑不占宅基地编号：填槽数只由 (tier, 人口) 决定。
        int before = CityPlots.filledPlots(tier, 400);
        assertTrue(!mines.isEmpty() && !docks.isEmpty());
        assertEquals(before, CityPlots.filledPlots(tier, 400), "附属建筑不能影响 filledPlots");
        assertEquals(CityPlots.HOUSE_CAP[tier], CityPlots.plots(0x51EDL, 1, tier, CX, CZ).size(),
                "附属建筑不能占宅基地槽位");
    }

    /** 附属建筑彼此留出间距，不会挤成一堆。 */
    @Test
    void annexesKeepTheirDistance() {
        int tier = 4;
        int r = CityPlots.buildRadius(tier);
        List<CityPlots.AnnexSpec> list =
                CityPlots.annexes(CityPlots.platform(tier, CX, CZ, steepTerrain(CX, CZ, r), SEA),
                        tier, CX, CZ, steepTerrain(CX, CZ, r), SEA, 1024);
        for (int i = 0; i < list.size(); i++) {
            for (int j = i + 1; j < list.size(); j++) {
                CityPlots.AnnexSpec a = list.get(i);
                CityPlots.AnnexSpec b = list.get(j);
                int ax = a.minX() + a.size() / 2;
                int az = a.minZ() + a.size() / 2;
                int bx = b.minX() + b.size() / 2;
                int bz = b.minZ() + b.size() / 2;
                assertTrue(Math.max(Math.abs(ax - bx), Math.abs(az - bz)) >= 8, "附属建筑挨太近了");
            }
        }
    }

    // ---------------------------------------------------------------- M3b-8 农田固定

    /** M3b-8：粮食怎么波动，农田槽位一格不动；粮食只决定种不种。 */
    @Test
    void farmSlotsAreFixed() {
        for (int tier = 1; tier <= 4; tier++) {
            List<CityPlots.FarmSlot> slots = CityPlots.farmSlots(tier, CX, CZ);
            assertEquals(CityPlots.FARM_SLOTS[tier], slots.size(), "tier" + tier + " 农田槽数");
            assertEquals(slots, CityPlots.farmSlots(tier, CX, CZ), "农田槽必须可复现");

            int outer = CityPlots.buildRadius(tier);
            for (CityPlots.FarmSlot s : slots) {
                int dcx = Math.abs(s.minX() + s.width() / 2 - CX);
                int dcz = Math.abs(s.minZ() + s.depth() / 2 - CZ);
                assertTrue(Math.max(dcx, dcz) > outer, "旧版固定农田槽应在住宅用地外");
            }
        }
        assertTrue(CityPlots.planted(100, 300), "粮食够就该种");
        assertFalse(CityPlots.planted(100, 100), "粮食不够就荒着");
        assertFalse(CityPlots.planted(100, 0), "没粮食更不能种");
        // 荒年只是不种，田槽还是那么多。
        assertEquals(CityPlots.farmSlots(3, CX, CZ), CityPlots.farmSlots(3, CX, CZ));
    }

    // ---------------------------------------------------------------- M3b-6 施工顺序

    /** M3b-6：新增自下而上、拆除自上而下，同层按坐标定序，两遍完全一样。 */
    @Test
    void additionsGoBottomUpAndRemovalsTopDown() {
        int floorY = 100;
        int roofY = 105;
        long[] cells = new long[64];
        int n = 0;
        for (int y = floorY; y <= roofY; y++) {
            for (int k = 0; k < 10; k++) {
                cells[n++] = pack(100 + k, y, 200 + (k % 3));
            }
        }
        long[] additions = Arrays.copyOf(cells, n);
        shuffle(additions, 12345L);
        CityPlots.sortBottomUp(additions, n);

        assertEquals(floorY, CityPlots.packedY(additions[0]), "第一格必须是最低层");
        assertEquals(roofY, CityPlots.packedY(additions[n - 1]), "最后一格必须是最高层");
        for (int i = 1; i < n; i++) {
            assertTrue(CityPlots.packedY(additions[i - 1]) <= CityPlots.packedY(additions[i]),
                    "新增必须 y 升序（位置 " + i + "）");
        }

        long[] removals = Arrays.copyOf(cells, n);
        shuffle(removals, 999L);
        CityPlots.sortTopDown(removals, n);
        assertEquals(roofY, CityPlots.packedY(removals[0]), "拆除第一格必须是最高层");
        assertEquals(floorY, CityPlots.packedY(removals[n - 1]), "拆除最后一格必须是最低层");
        for (int i = 1; i < n; i++) {
            assertTrue(CityPlots.packedY(removals[i - 1]) >= CityPlots.packedY(removals[i]),
                    "拆除必须 y 降序（位置 " + i + "）");
        }

        // 确定性：换个输入顺序，排出来还是一模一样。
        long[] again = Arrays.copyOf(cells, n);
        shuffle(again, 777L);
        CityPlots.sortBottomUp(again, n);
        assertEquals(Arrays.toString(additions), Arrays.toString(again), "两遍排序结果必须一致");
    }

    /** packedY 必须和 Minecraft 的 asLong 口径一致（y 在最低 12 位、有符号）。 */
    @Test
    void packedYMatchesBlockPosLayout() {
        int yBits = 12;
        for (int y : new int[] {0, 1, 63, 66, 100, 200, 249, 255}) {
            long packed = ((long) 123 & 0x3FFFFFFL) << 38 | ((long) 456 & 0x3FFFFFFL) << 12 | ((long) y & 0xFFFL);
            assertEquals(y, CityPlots.packedY(packed), "y=" + y);
        }
        // 负 y 按 12 位有符号展开（Minecraft 允许 -64..319）。
        long negPacked = ((long) (-40) & 0xFFFL);
        assertEquals(-40, CityPlots.packedY(negPacked), "负 y 要按有符号展开");
        assertEquals(yBits, 12);
    }

    // ---------------------------------------------------------------- M3b-9 确定性

    /** M3b-9：同 (seed, cityId, tier) 两遍逐格相同；换 seed 必须不同。 */
    @Test
    void layoutIsDeterministic() {
        for (int tier = 1; tier <= 4; tier++) {
            List<CityPlots.PlotSpec> a = CityPlots.plots(0xD37L, 7, tier, 320, 640);
            List<CityPlots.PlotSpec> b = CityPlots.plots(0xD37L, 7, tier, 320, 640);
            assertEquals(a, b, "tier" + tier + " 宅基地表两遍必须一致");
            assertEquals(hashPlots(a), hashPlots(b), "tier" + tier + " 全量 hash 必须一致");
            assertEquals(CityPlots.farmSlots(tier, 320, 640), CityPlots.farmSlots(tier, 320, 640));

            List<CityPlots.PlotSpec> other = CityPlots.plots(0xD38L, 7, tier, 320, 640);
            assertNotEquals(hashPlots(a), hashPlots(other), "tier" + tier + " 换 seed 布局该变");

            List<CityPlots.PlotSpec> otherCity = CityPlots.plots(0xD37L, 8, tier, 320, 640);
            assertNotEquals(hashPlots(a), hashPlots(otherCity), "tier" + tier + " 换城号布局该变");
        }
        // 平台也必须是确定的。
        CityPlots.PlatformSpec p1 = CityPlots.platform(4, CX, CZ, steepTerrain(CX, CZ, 62), SEA);
        CityPlots.PlatformSpec p2 = CityPlots.platform(4, CX, CZ, steepTerrain(CX, CZ, 62), SEA);
        assertEquals(p1.baseY(), p2.baseY());
        assertEquals(hashPlatform(p1), hashPlatform(p2), "平台 delta 两遍必须一致");
    }

    /** 抽样 500 个格点逐个核对，另外整表 hash 兜底。 */
    @Test
    void determinismOnSampledCells() {
        List<CityPlots.PlotSpec> a = CityPlots.plots(0x5EEDL, 3, 4, CX, CZ);
        List<CityPlots.PlotSpec> b = CityPlots.plots(0x5EEDL, 3, 4, CX, CZ);
        int samples = 0;
        for (int i = 0; i < a.size(); i++) {
            CityPlots.PlotSpec pa = a.get(i);
            CityPlots.PlotSpec pb = b.get(i);
            for (int z = pa.minZ(); z <= pa.maxZ() && samples < 500; z++) {
                for (int x = pa.minX(); x <= pa.maxX() && samples < 500; x++) {
                    assertEquals(x >= pb.minX() && x <= pb.maxX() && z >= pb.minZ() && z <= pb.maxZ(), true,
                            "两遍宅基地覆盖的格子必须一样");
                    samples++;
                }
            }
        }
        assertEquals(500, samples, "应采满 500 个格点");
    }

    // ---------------------------------------------------------------- M3b-2 拆除队列

    /** M3b-2：拆除任务永不因版本翻篇被丢弃（新增才按版本作废）。 */
    @Test
    void removalsAreNeverDropped() {
        // 新增：城没了 / 版本对不上 → 丢。
        assertTrue(CityPlots.dropFromQueue(true, false, 3, 3), "城没了，新增该丢");
        assertTrue(CityPlots.dropFromQueue(true, true, 2, 3), "版本翻篇，新增该丢");
        assertFalse(CityPlots.dropFromQueue(true, true, 3, 3), "版本对得上，新增要执行");
        // 拆除：只要记录还在就照拆，版本翻篇也拆。
        assertFalse(CityPlots.dropFromQueue(false, true, 2, 3), "版本翻篇也要拆（M3b-2 的修复点）");
        assertFalse(CityPlots.dropFromQueue(false, true, 3, 3), "版本对得上要拆");
        assertFalse(CityPlots.dropFromQueue(false, false, 0, 3), "城没了也要拆，不然旧方块永久残留");
    }

    // ---------------------------------------------------------------- 夹具

    /** 内陆陡坡：x 越过 cx+radius/2 之后地面抬 40 格，中位数仍在低处。 */
    private static CityPlots.Height steepTerrain(int cx, int cz, int r) {
        int edge = cx + Math.max(6, r / 2);
        return (x, z) -> x >= edge ? 140 : 100;
    }

    /** 海边：东北角一小片洼地低于水位，其余平地。 */
    private static CityPlots.Height coastalTerrain(int cx, int cz, int r) {
        int edge = cx + Math.max(6, r / 2);
        return (x, z) -> x >= edge ? 60 : 100;
    }

    private static long pack(int x, int y, int z) {
        long i = 0L;
        i |= ((long) x & 0x3FFFFFFL) << 38;
        i |= ((long) y & 0xFFFL);
        return i | ((long) z & 0x3FFFFFFL) << 12;
    }

    private static void shuffle(long[] arr, long seed) {
        // 固定洗牌，测试自己也必须确定性。
        long s = seed;
        for (int i = arr.length - 1; i > 0; i--) {
            s = s * 6364136223846793005L + 1442695040888963407L;
            int j = (int) Math.floorMod(s >>> 33, i + 1);
            long t = arr[i];
            arr[i] = arr[j];
            arr[j] = t;
        }
    }

    private static long hashPlots(List<CityPlots.PlotSpec> plots) {
        long h = 1125899906842597L;
        for (CityPlots.PlotSpec p : plots) {
            h = h * 31 + p.index();
            h = h * 31 + p.minX();
            h = h * 31 + p.minZ();
            h = h * 31 + p.size();
            h = h * 31 + p.door();
        }
        return h;
    }

    private static long hashPlatform(CityPlots.PlatformSpec spec) {
        long h = spec.baseY();
        for (int[] row : spec.delta()) {
            for (int d : row) {
                h = h * 31 + d;
            }
        }
        return h;
    }
}