package com.yumo233.worldbox.gametest;

import java.util.ArrayDeque;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityPlots;
import com.yumo233.worldbox.plan.CityPlan;
import com.yumo233.worldbox.plan.CityPlanner;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.TerrainPalette;

import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;

/**
 * 城市路网规划器（Item 372 P3）的 GameTest：全是纯计算，不碰世界。
 * <ul>
 *   <li>路网连通：从任意路网格 BFS（4 邻）能走到全部路网格；</li>
 *   <li>宅基地不重叠：任意两栋房的占地矩形不相交，且不压路；</li>
 *   <li>临街率 ≥70%：房到最近道路格的曼哈顿距离 ≤2 的比例；</li>
 *   <li>确定性：同输入两次规划的 {@code CityPlan.encode()} 逐字节一致，换 seed 就不同；</li>
 *   <li>建造器真的吃 CityPlan，WFC 补位路径能落下房。</li>
 * </ul>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class CityPlanGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** 平地：把「路网形状」和地形起伏解耦。 */
    private static final CityPlanner.Terrain FLAT = (x, z) -> 100;

    private static CityPlan plan(int tier, int population) {
        return CityPlanner.plan(0x51EDL, 1, 500, 500, tier, population,
                CityPlots.HOUSE_CAP[tier], CityLayout.plannerSpec(tier), FLAT);
    }

    private static long key(int x, int z) {
        return (((long) x) << 32) | (z & 0xffffffffL);
    }

    private static Set<Long> roadSet(CityPlan plan) {
        Set<Long> set = new HashSet<>();
        for (CityPlan.RoadCell c : plan.roads()) {
            set.add(key(c.x(), c.z()));
        }
        return set;
    }

    /** 曼哈顿半径 {@code r} 内有没有道路格。 */
    private static boolean roadWithin(int x, int z, int r, Set<Long> roads) {
        for (int dx = -r; dx <= r; dx++) {
            int rest = r - Math.abs(dx);
            for (int dz = -rest; dz <= rest; dz++) {
                if (roads.contains(key(x + dx, z + dz))) {
                    return true;
                }
            }
        }
        return false;
    }

    /** 路网连通：BFS 从第一条路出发必须走遍所有路网格。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_plan_roads_are_connected(GameTestHelper helper) {
        int[] dx = {1, -1, 0, 0};
        int[] dz = {0, 0, 1, -1};
        for (int tier = 1; tier <= 4; tier++) {
            CityPlan plan = plan(tier, 200);
            Set<Long> roads = roadSet(plan);
            helper.assertTrue(!roads.isEmpty(), "tier" + tier + " 一条路都没规划");
            CityPlan.RoadCell start = plan.roads().get(0);
            Set<Long> seen = new HashSet<>();
            ArrayDeque<int[]> queue = new ArrayDeque<>();
            queue.add(new int[] {start.x(), start.z()});
            seen.add(key(start.x(), start.z()));
            while (!queue.isEmpty()) {
                int[] cur = queue.poll();
                for (int d = 0; d < 4; d++) {
                    int nx = cur[0] + dx[d];
                    int nz = cur[1] + dz[d];
                    long k = key(nx, nz);
                    if (roads.contains(k) && seen.add(k)) {
                        queue.add(new int[] {nx, nz});
                    }
                }
            }
            helper.assertTrue(seen.size() == roads.size(),
                    "tier" + tier + " 路网不连通：从第一格只走到 " + seen.size() + "/" + roads.size());
            LOGGER.info("[worldbox-gametest] 路网连通 tier{}：{}/{} 格", tier, seen.size(), roads.size());
        }
        helper.succeed();
    }

    /** 宅基地：占地两两不相交，也不压到道路格。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_plan_lots_do_not_overlap(GameTestHelper helper) {
        for (int tier = 1; tier <= 4; tier++) {
            CityPlan plan = plan(tier, 200);
            List<CityPlan.Building> bs = plan.buildings();
            helper.assertTrue(bs.size() == CityPlots.HOUSE_CAP[tier],
                    "tier" + tier + " 规划只给了 " + bs.size() + " 栋，应填满 " + CityPlots.HOUSE_CAP[tier]);
            int overlaps = 0;
            for (int i = 0; i < bs.size(); i++) {
                CityPlan.Building a = bs.get(i);
                for (int j = i + 1; j < bs.size(); j++) {
                    CityPlan.Building b = bs.get(j);
                    if (a.minX() <= b.maxX() && b.minX() <= a.maxX()
                            && a.minZ() <= b.maxZ() && b.minZ() <= a.maxZ()) {
                        overlaps++;
                    }
                }
            }
            Set<Long> roads = roadSet(plan);
            int onRoad = 0;
            for (CityPlan.Building b : bs) {
                for (int z = b.minZ(); z <= b.maxZ(); z++) {
                    for (int x = b.minX(); x <= b.maxX(); x++) {
                        if (roads.contains(key(x, z))) {
                            onRoad++;
                        }
                    }
                }
            }
            helper.assertTrue(overlaps == 0, "tier" + tier + " 有 " + overlaps + " 对房屋占地相交");
            helper.assertTrue(onRoad == 0, "tier" + tier + " 有 " + onRoad + " 格房屋压在道路上");
            LOGGER.info("[worldbox-gametest] 宅基地 tier{}：{} 栋，相交 {} 对，压路 {} 格", tier, bs.size(), overlaps, onRoad);
        }
        helper.succeed();
    }

    /**
     * 临街率 ≥70%：这里的「房屋中心」按临街面中心（门格，CityPlan.Building.doorX/doorZ）量，
     * 门格到正对的道路格曼哈顿距离恒为 1。
     * 不按占地几何中心量是因为：占地中心到路的最短曼哈顿距离 = floor(边长/2)+1，
     * tier2 起 HOUSE_MIN 就是 4（距离 3）、tier3/4 是 5（距离 3），几何中心口径永远 ≤2 不可能成立。
     */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_plan_frontage_rate_at_least_70_percent(GameTestHelper helper) {
        for (int tier = 1; tier <= 4; tier++) {
            CityPlan plan = plan(tier, 200);
            Set<Long> roads = roadSet(plan);
            int total = plan.buildings().size();
            int front = 0;
            for (CityPlan.Building b : plan.buildings()) {
                if (roadWithin(b.doorX(), b.doorZ(), 2, roads)) {
                    front++;
                }
            }
            int pct = total == 0 ? 0 : front * 100 / total;
            helper.assertTrue(total > 0, "tier" + tier + " 一栋房都没规划出来");
            helper.assertTrue(pct >= 70, "tier" + tier + " 临街率 " + pct + "% < 70%（" + front + "/" + total + "）");
            LOGGER.info("[worldbox-gametest] 临街率 tier{}：{}/{} = {}%", tier, front, total, pct);
        }
        helper.succeed();
    }

    /** 确定性：同输入两次规划逐字节一致；换 seed 就不一样。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_plan_is_byte_identical_when_replanned(GameTestHelper helper) {
        for (int tier = 1; tier <= 4; tier++) {
            byte[] a = plan(tier, 200).encode();
            byte[] b = plan(tier, 200).encode();
            helper.assertTrue(Arrays.equals(a, b),
                    "tier" + tier + " 两次规划字节不一致（" + a.length + " vs " + b.length + "）");
            byte[] other = CityPlanner.plan(0x52EDL, 1, 500, 500, tier, 200,
                    CityPlots.HOUSE_CAP[tier], CityLayout.plannerSpec(tier), FLAT).encode();
            helper.assertTrue(!Arrays.equals(a, other), "tier" + tier + " 换了 seed 规划还一模一样");
            LOGGER.info("[worldbox-gametest] 确定性 tier{}：encode {} 字节，两次逐字节一致", tier, a.length);
        }
        helper.succeed();
    }

    /** 城墙线：非矩形（顶点 > 4 且带斜边）、tier1..4 围合面积严格递增、tier4 ≥ 2.5×tier1。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_plan_walls_are_curved_and_grow(GameTestHelper helper) {
        double prev = 0;
        double first = 0;
        double last = 0;
        for (int tier = 1; tier <= 4; tier++) {
            CityPlan plan = plan(tier, 200);
            int verts = plan.wallVertices().size();
            helper.assertTrue(verts > 4, "tier" + tier + " 城墙轮廓只有 " + verts + " 个顶点（要 > 4）");
            helper.assertTrue(!plan.wallIsAxisAlignedRectangle(), "tier" + tier + " 城墙轮廓是轴对齐矩形");
            helper.assertTrue(plan.wallLoop().size() > 8,
                    "tier" + tier + " 城墙线只有 " + plan.wallLoop().size() + " 格");
            boolean slanted = false;
            for (int i = 0; i < verts; i++) {
                CityPlan.WallVertex a = plan.wallVertices().get(i);
                CityPlan.WallVertex b = plan.wallVertices().get((i + 1) % verts);
                if (a.x() != b.x() && a.z() != b.z()) {
                    slanted = true;
                    break;
                }
            }
            helper.assertTrue(slanted, "tier" + tier + " 城墙没有斜边（还是方框）");
            double area = plan.wallArea();
            helper.assertTrue(area > prev,
                    "tier" + tier + " 墙内面积 " + String.format("%.1f", area)
                            + " 没比上一级大（" + String.format("%.1f", prev) + "）");
            prev = area;
            if (tier == 1) {
                first = area;
            }
            if (tier == 4) {
                last = area;
            }
            LOGGER.info("[worldbox-gametest] 城墙 tier{}：{} 顶点 {} 格，围合面积 {}",
                    tier, verts, plan.wallLoop().size(), String.format("%.1f", area));
        }
        helper.assertTrue(last >= 2.5 * first,
                "tier4 墙内面积 " + String.format("%.1f", last) + " 不到 tier1（"
                        + String.format("%.1f", first) + "）的 2.5 倍");
        LOGGER.info("[worldbox-gametest] 两级对比：tier1 面积 {}，tier4 面积 {}，倍数 {}",
                String.format("%.1f", first), String.format("%.1f", last),
                String.format("%.2f", last / first));
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200)
    public static void starter_farms_require_water_and_soil(GameTestHelper helper) {
        int size = 256;
        int sea = 66;
        int cityX = 77;
        int cityZ = 128;
        var terrain = new CityLayout.TerrainHeight() {
            @Override
            public int groundY(int x, int z) {
                return x < 64 ? sea - 2 : sea + 3;
            }
        };
        short[] heights = new short[size * size];
        byte[] colors = new byte[size * size];
        for (int z = 0; z < size; z++) {
            for (int x = 0; x < size; x++) {
                int index = z * size + x;
                heights[index] = (short) (terrain.groundY(x, z) - 1);
                colors[index] = (byte) (x < 64 ? TerrainPalette.SEABED : TerrainPalette.GRASS);
            }
        }
        var watered = new SandboxHeightmap(size, sea, heights, colors);
        CityLayout.Plan starving = CityLayout.plan(0x51EDL, 1, cityX, cityZ, 1, 20, 0, size, sea, terrain);
        CityLayout.Plan stocked = CityLayout.plan(0x51EDL, 1, cityX, cityZ, 1, 20, 200, size, sea, terrain);
        int crops = 0;
        for (var field : starving.farmSlots()) {
            helper.assertTrue(field.waterSource().getX() < 64, "灌溉源应落在天然水里");
            for (int x = field.minX() + 1; x < field.maxX(); x++) {
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    var wheat = starving.at(x, field.cropY(), z);
                    if (wheat == null || !wheat.is(Blocks.WHEAT)) continue;
                    helper.assertTrue(wheat.getValue(CropBlock.AGE) == 0, "开田应从麦苗起种");
                    helper.assertTrue(starving.at(x, field.cropY() - 1, z).is(Blocks.FARMLAND), "麦苗应种在耕地");
                    crops++;
                }
            }
        }
        helper.assertTrue(crops == 56 && crops == CityLayout.starterFarmCapacity(0x51EDL, 1, cityX, cityZ, watered),
                "湿润岸边预检与正式布局应同为56株，实际 " + crops);
        helper.assertTrue(starving.fingerprint() == stocked.fingerprint() && starving.blocks().equals(stocked.blocks()),
                "仓库粮食变化不应产生施工差异");
        Arrays.fill(colors, (byte) TerrainPalette.SAND);
        helper.assertTrue(CityLayout.starterFarmCapacity(0x51EDL, 1, cityX, cityZ,
                new SandboxHeightmap(size, sea, heights, colors)) == 0, "有水的纯沙地也不应铺田");
        Arrays.fill(heights, (short) (sea + 2));
        Arrays.fill(colors, (byte) TerrainPalette.GRASS);
        helper.assertTrue(CityLayout.starterFarmCapacity(0x51EDL, 1, cityX, cityZ,
                new SandboxHeightmap(size, sea, heights, colors)) == 0, "无水的好土也不应铺田");
        helper.succeed();
    }

    /** 分区与农田：充足用地时的田块上限为 2/2/4/6，不压路、城墙或住宅。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_plan_farms_follow_tier(GameTestHelper helper) {
        int[] expected = {2, 2, 4, 6};
        int prevHouses = -1;
        for (int tier = 1; tier <= 4; tier++) {
            CityPlan plan = plan(tier, 200);
            int farms = plan.farms().size();
            helper.assertTrue(farms == expected[tier - 1],
                    "tier" + tier + " 农田 " + farms + " 块，应为 " + expected[tier - 1]);
            Set<Long> roads = roadSet(plan);
            Set<Long> wallCells = new HashSet<>();
            for (CityPlan.WallCell c : plan.wallLoop()) {
                wallCells.add(key(c.x(), c.z()));
            }
            for (CityPlan.FarmZone f : plan.farms()) {
                for (int z = f.minZ(); z <= f.maxZ(); z++) {
                    for (int x = f.minX(); x <= f.maxX(); x++) {
                        helper.assertTrue(!roads.contains(key(x, z)), "tier" + tier + " 农田压在道路上");
                        helper.assertTrue(!wallCells.contains(key(x, z)), "tier" + tier + " 农田压在城墙上");
                        for (CityPlan.Building b : plan.buildings()) {
                            helper.assertTrue(!(x >= b.minX() && x <= b.maxX()
                                    && z >= b.minZ() && z <= b.maxZ()),
                                    "tier" + tier + " 农田和房屋重叠");
                        }
                    }
                }
            }
            int farmZones = 0;
            int resZones = 0;
            int plazaZones = 0;
            for (CityPlan.Zone zone : plan.zones()) {
                if (zone.kind() == CityPlan.ZONE_FARM) {
                    farmZones++;
                } else if (zone.kind() == CityPlan.ZONE_RESIDENTIAL) {
                    resZones++;
                } else if (zone.kind() == CityPlan.ZONE_PLAZA) {
                    plazaZones++;
                }
            }
            helper.assertTrue(farmZones == farms, "tier" + tier + " 农田分区 " + farmZones + " 块，应 " + farms);
            helper.assertTrue(resZones == plan.buildings().size(),
                    "tier" + tier + " 住宅分区 " + resZones + " 块，应 " + plan.buildings().size());
            helper.assertTrue(plazaZones == 1, "tier" + tier + " 广场分区应有 1 块");
            helper.assertTrue(plan.buildings().size() > prevHouses,
                    "tier" + tier + " 房屋 " + plan.buildings().size() + " 栋，没比上一级多");
            prevHouses = plan.buildings().size();
            LOGGER.info("[worldbox-gametest] 分区 tier{}：农田 {} 块，住宅 {} 块，分区 {} 条",
                    tier, farms, resZones, plan.zones().size());
        }
        helper.succeed();
    }

    /** 建造器真的照 CityPlan 摆房；WFC 补位在临街位不够时能落下房。 */
    @GameTest(template = "empty", timeoutTicks = 200)
    public static void city_plan_builder_consumes_plan_and_wfc_fills(GameTestHelper helper) {
        CityLayout.Plan built = CityLayout.plan(0x51EDL, 1, 500, 500, 2, 60, 240, 1024, 63, (x, z) -> 100);
        CityPlan plan = built.cityPlan();
        helper.assertTrue(plan != null, "CityLayout.Plan 没带上 CityPlan");
        int limit = Math.min(built.housesRequested(), plan.buildings().size());
        helper.assertTrue(built.housesPlaced() == limit,
                "实盖 " + built.housesPlaced() + " 栋，应等于 min(想填, 规划) = " + limit);
        for (int i = 0; i < built.houses().size(); i++) {
            CityLayout.House h = built.houses().get(i);
            CityPlan.Building b = plan.buildings().get(i);
            helper.assertTrue(h.minX() == b.minX() && h.minZ() == b.minZ() && h.size() == b.size()
                    && h.doorX() == b.doorX() && h.doorZ() == b.doorZ(),
                    "第 " + i + " 栋房和 CityPlan 对不上");
        }
        CityPlan dense = CityPlanner.plan(0x51EDL, 1, 500, 500, 1, 200, 40,
                CityLayout.plannerSpec(1), FLAT);
        helper.assertTrue(dense.wfcBuildings() > 0, "WFC 补位一栋都没落下");
        helper.assertTrue(dense.buildings().size() <= 40,
                "规划出的房数 " + dense.buildings().size() + " 超过了要的 40 栋");
        LOGGER.info("[worldbox-gametest] CityPlan 消费：实盖 {} 栋；WFC 补位：共 {} 栋（其中 WFC {} 栋）",
                built.housesPlaced(), dense.buildings().size(), dense.wfcBuildings());
        helper.succeed();
    }
}