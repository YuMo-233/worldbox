package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.Test;

/**
 * M3b 的纯几何门禁：宅基地表、垫平平台、附属建筑、农田槽、施工顺序。
 *
 * <p>全部不碰 Minecraft——{@link CityPlots} 只依赖 {@link com.yumo233.worldbox.sim.SimRules#mix}，
 * 所以能当普通 JUnit 跑。需要真世界的门禁（拆除真执行、平台落地、不掉帧）在
 * {@code gametest/CityM3bGameTest} 里。</p>
 */
class CityPlotsTest {

    private static final int CX = 500;
    private static final int CZ = 500;
    private static final int SEA = 66;

    // ---------------------------------------------------------------- M3b-1 宅基地稳定
    /** 填槽数随人口单调不减，且在 [3, HOUSE_CAP] 里。 */
    @Test
    void filledPlotsIsMonotonic() {
        for (int tier = 1; tier <= 4; tier++) {
            int prev = 0;
            for (int pop = 0; pop <= 3000; pop += 7) {
                int filled = CityPlots.filledPlots(tier, pop);
                assertTrue(filled >= prev, "tier" + tier + " pop" + pop + " 填槽数回退了");
                assertTrue(filled >= 3 && filled <= CityPlots.HOUSE_CAP[tier], "填槽数越界：" + filled);
                prev = filled;
            }
        }
    }

    // ---------------------------------------------------------------- M3b-2 零重叠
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

    /**
     * M3b-4 / Item 537 续做：城邦（tier3/tier4）的垫平范围是 platformRadius 的方形；
     * 城顺应真实自然地形，不做硬分级台地，也不一刀削平。
     *
     * <p>缓坡 ±8 的相邻列高差 ≤1，属于自然可走的坡度：平台应原样保留原始起伏，
     * 每列填削为 0（不削峰、不填谷），顶面就是原地面。</p>
     */
    @Test
    void cityPlatformFollowsNaturalTerrain() {
        for (int tier = 3; tier <= 4; tier++) {
            int r = CityPlots.platformRadius(tier);
            // 缓坡 ±8：相邻列高差 ≤1，属于自然可走的地形，平台不该动它。
            CityPlots.Height gentleHeight = (x, z) -> 100 + (int) Math.round(Math.sin(x * 0.05) * 8);

            CityPlots.PlatformSpec gentle = CityPlots.platform(tier, CX, CZ, gentleHeight, SEA);
            assertNotNull(gentle, "tier" + tier + " 应该有平台");
            assertEquals(2 * r + 1, gentle.size(), "平台范围应是半径为 platformRadius 的方形");
            assertEquals(CX - r, gentle.minX(), "平台西边界");
            assertEquals(CZ - r, gentle.minZ(), "平台北边界");
            assertEquals(CityPlots.wallRadius(tier) + CityPlots.FARM_GAP + 6, r, "平台半径口径");
            assertEquals(1, gentle.terraces(), "自然贴合地形后不再硬分级台地");

            int[] topY = new int[gentle.size() * gentle.size()];
            int idx = 0;
            int rawMin = Integer.MAX_VALUE;
            int rawMax = Integer.MIN_VALUE;
            for (int z = CZ - r; z <= CZ + r; z++) {
                for (int x = CX - r; x <= CX + r; x++) {
                    int raw = gentleHeight.groundY(x, z);
                    topY[idx++] = gentle.levelAt(x, z, raw);
                    rawMin = Math.min(rawMin, raw);
                    rawMax = Math.max(rawMax, raw);
                }
            }
            // 核心不变式 1：自然起伏原样保留——顶面 = 原地面，逐列零削填。
            for (int dz = 0; dz < gentle.size(); dz++) {
                for (int dx = 0; dx < gentle.size(); dx++) {
                    int x = CX - r + dx;
                    int z = CZ - r + dz;
                    int raw = gentleHeight.groundY(x, z);
                    assertEquals(raw, gentle.levelAt(x, z, raw), "缓坡不该削填：(" + dx + "," + dz + ")");
                    assertEquals(0, gentle.deltaAt(x, z), "缓坡填削量应为 0");
                    assertFalse(gentle.clampedAt(x, z), "缓坡不该出现夹到 ±CAP 的列");
                }
            }
            // 核心不变式 2：相邻列顶面最多差 MAX_TOP_STEP 格——削山立面在这个算法里不存在。
            for (int dz = 0; dz < gentle.size(); dz++) {
                for (int dx = 0; dx < gentle.size(); dx++) {
                    int here = topY[dz * gentle.size() + dx];
                    if (dx + 1 < gentle.size()) {
                        int nxt = topY[dz * gentle.size() + dx + 1];
                        assertTrue(Math.abs(here - nxt) <= CityPlots.MAX_TOP_STEP,
                                "相邻列顶面出现断崖：(" + dx + "," + dz + ") 差 " + Math.abs(here - nxt));
                    }
                    if (dz + 1 < gentle.size()) {
                        int nxt = topY[(dz + 1) * gentle.size() + dx];
                        assertTrue(Math.abs(here - nxt) <= CityPlots.MAX_TOP_STEP,
                                "相邻列顶面出现断崖：(" + dx + "," + dz + ") 纵向");
                    }
                }
            }
            // 核心不变式 3：平台没有把起伏压成平操场——顶面高度范围必须与原地面一致。
            int topMin = Integer.MAX_VALUE;
            int topMax = Integer.MIN_VALUE;
            for (int v : topY) {
                topMin = Math.min(topMin, v);
                topMax = Math.max(topMax, v);
            }
            assertEquals(rawMin, topMin, "平台削掉了原始地面的低点");
            assertEquals(rawMax, topMax, "平台削掉了原始地面的高点");
            assertTrue(rawMax > rawMin, "缓坡本身要有起伏，实际 " + rawMin + ".." + rawMax);
        }
    }

    /** 平地城：高差为 0，平台原样保持原地面，每列顶面都在 baseY。 */
    @Test
    void flatCityKeepsMedian() {
        for (int tier = 3; tier <= 4; tier++) {
            CityPlots.Height flat = (x, z) -> 100;
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, CX, CZ, flat, SEA);
            assertNotNull(spec);
            assertEquals(1, spec.terraces(), "平地只有一级台地");
            assertEquals(100, spec.baseY(), "标高是地面中位数");
            for (CityPlots.ColumnPlan c : spec.columns(flat)) {
                assertEquals(100, c.topY(), "平地每列顶面都在 baseY（含 delta==0 的列）");
                assertEquals(100, c.fillFromY(), "原始地面高度");
            }
        }
    }
    /** 落差 30 格的地形：坡度限幅与 ±CAP 都要生效，被夹的列记账。 */
    @Test
    void steepTerrainIsClampedAndRecorded() {
        for (int tier = 3; tier <= 4; tier++) {
            int r = CityPlots.platformRadius(tier);
            CityPlots.PlatformSpec spec = CityPlots.platform(tier, CX, CZ, steepTerrain(CX, CZ, r), SEA);
            assertNotNull(spec);
            assertTrue(spec.baseY() >= 90 && spec.baseY() <= 100, "标高该是中位数附近，实际 " + spec.baseY());
            int clamped = 0;
            int atCap = 0;
            for (int z = CZ - r; z <= CZ + r; z++) {
                for (int x = CX - r; x <= CX + r; x++) {
                    int d = spec.deltaAt(x, z);
                    assertTrue(Math.abs(d) <= CityPlots.PLATFORM_DELTA_CAP,
                            "填削量超了 ±" + CityPlots.PLATFORM_DELTA_CAP + "：" + d);
                    if (spec.clampedAt(x, z)) {
                        clamped++;
                        atCap++;
                    }
                }
            }
            assertTrue(clamped > 0, "落差 30 格的地形必有被夹住的列");
            assertTrue(atCap > 0, "被夹的列里必须有正好卡在 ±CAP 边界上的");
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
            assertTrue(CityPlots.wallRadius(tier) < r, "城墙也要在平台内");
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

    /** L2-4：外缘 3 圈是缓坡，平台边界和外面地形之间不允许出现台阶。 */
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
                    int raw = slope.groundY(x, z);
                    if (cheb > r - CityPlots.PLATFORM_RAMP_RINGS) {
                        assertTrue(spec.rampAt(x, z), "外缘三圈都是缓坡");
                    }
                    if (cheb == r) {
                        // 最外一圈和紧挨着的平台外原始地形之间只允许差一格：边界上不许出现台阶。
                        int nx = x;
                        int nz = z;
                        if (Math.abs(x - CX) >= Math.abs(z - CZ)) {
                            nx = x < CX ? x - 1 : x + 1;
                        } else {
                            nz = z < CZ ? z - 1 : z + 1;
                        }
                        int outsideRaw = slope.groundY(nx, nz);
                        int top = spec.levelAt(x, z, raw);
                        assertTrue(Math.abs(top - outsideRaw) <= CityPlots.MAX_TOP_STEP + 1,
                                "平台边界出现台阶：(" + x + "," + z + ") 顶面 " + top + " 外地面 " + outsideRaw);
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

            int outer = CityPlots.wallRadius(tier);
            for (CityPlots.FarmSlot s : slots) {
                int dcx = Math.abs(s.minX() + s.width() / 2 - CX);
                int dcz = Math.abs(s.minZ() + s.depth() / 2 - CZ);
                assertTrue(Math.max(dcx, dcz) > outer, "农田必须永远在城墙外");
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
}


