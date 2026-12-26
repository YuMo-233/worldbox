package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.ArchigenxHouses;
import com.yumo233.worldbox.build.BiomeHouseStyle;
import com.yumo233.worldbox.build.BlueprintSeeds;
import com.yumo233.worldbox.build.CityMaterial;
import com.yumo233.worldbox.build.HouseTypeCatalog;

/**
 * Item 442 P2：ArchiGenX 房屋生成接入 worldbox 建筑管线的语义判据。
 *
 * <p>模板同 {@link ArchigenxOnnxProbeGameTest}（{@code @PrefixGameTestTemplate(false)}），
 * 但探针只证「能不能跑」，本用例按字面量断语义结果：</p>
 * <ul>
 * <li>判据1：同 tier 两栋（不同 seed）的方块位置集合必须不同（每栋不同）；</li>
 * <li>判据2：tier3 与 tier4 房屋的材料集合必须不同（区域材料因地制宜）；</li>
 * <li>判据3：房屋全部落在宅基地内、且在地坪之上（不越雕塑列/不越界）；</li>
 * <li>判据4：真跑链路产出非空、且至少有一块高于地坪（墙/顶真生成）。</li>
 * </ul>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class ArchigenxHouseGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    private static void log(String line) {
        System.out.println("[ArchigenxHouse] " + line);
        System.out.flush();
        LOGGER.info("[ArchigenxHouse] {}", line);
    }

    /** 用 sink 收集 (x,y,z) -> BlockState，返回生成方块数。 */
    private static int collect(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                              int index, Map<Long, BlockState> out) {
        return collect(x0, z0, size, floorY, tier, layoutSeed, cityId, index, null, out);
    }

    /** Item 528：可指定模板 id（null = 走该 tier 默认模板）。 */
    private static int collect(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                              int index, String templateId, Map<Long, BlockState> out) {
        ArchigenxHouses.BlockSink sink = (x, y, z, st) -> {
            if (st != null) {
                // 记相对宅基地原点的坐标：同 tier 不同 seed 的几何对比不受落点影响。
                out.put(BlockPos.asLong(x - x0, y - floorY, z - z0), st);
            }
        };
        BlockState floor = Blocks.OAK_PLANKS.defaultBlockState();
        return ArchigenxHouses.place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, templateId, floor, sink);
    }

    /** Item 534：同 collect，但指定建筑类型（走 ArchigenxHouses 的类型档解析）。 */
    private static int collectType(int x0, int z0, int floorY, int tier, long layoutSeed, int cityId,
                                   int index, HouseTypeCatalog.BuildingType type, Map<Long, BlockState> out) {
        ArchigenxHouses.BlockSink sink = (x, y, z, st) -> {
            if (st != null) {
                out.put(BlockPos.asLong(x - x0, y - floorY, z - z0), st);
            }
        };
        BlockState floor = Blocks.OAK_PLANKS.defaultBlockState();
        return ArchigenxHouses.place(x0, z0, 18, floorY, tier, layoutSeed, cityId, index, type, null, floor, sink);
    }

    /** Item 540：带临街朝向的收集，用于「门口朝路」判据。 */
    private static int collectFacing(int x0, int z0, int size, int floorY, int tier, long layoutSeed, int cityId,
                                     int index, String templateId, int facing, Map<Long, BlockState> out) {
        ArchigenxHouses.BlockSink sink = (x, y, z, st) -> {
            if (st != null) {
                out.put(BlockPos.asLong(x - x0, y - floorY, z - z0), st);
            }
        };
        BlockState floor = Blocks.OAK_PLANKS.defaultBlockState();
        return ArchigenxHouses.place(x0, z0, size, floorY, tier, layoutSeed, cityId, index, templateId, facing, floor, sink);
    }

    /** Item 534：主体三轴占用盒（含高度）。 */
    private static int[] box3(Map<Long, BlockState> m) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        int minY = Integer.MAX_VALUE, maxY = Integer.MIN_VALUE;
        for (long key : m.keySet()) {
            BlockPos p = BlockPos.of(key);
            if (p.getY() <= 0) {
                continue;
            }
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
            minY = Math.min(minY, p.getY());
            maxY = Math.max(maxY, p.getY());
        }
        if (minX > maxX) {
            return new int[] {0, 0, 0};
        }
        return new int[] {maxX - minX + 1, maxZ - minZ + 1, maxY - minY + 1};
    }

    /** 方块集合指纹（排序后拼接），用于「不同类型必须几何不同」的硬判据。 */
    private static String sig(Map<Long, BlockState> m) {
        StringBuilder sb = new StringBuilder();
        java.util.List<Long> keys = new java.util.ArrayList<>(m.keySet());
        java.util.Collections.sort(keys);
        for (long k : keys) {
            sb.append(k).append(":").append(m.get(k)).append(";");
        }
        return sb.toString();
    }

    /**
     * Item 534 返工硬判据：建筑类型真进了几何。同一 (tier=2, cityId, 房位) 下四种类型各落一栋——
     * 它们必须<b>方块集合、主体占地三轴、材料集合</b>两两不同，且市政体量（砖 5×11）高于住宅
     * （default 3×4）。判据只加不松：不删任何既有断言。
     * Item 530 修正：种子只由 (tier,index) 决定，四类型在同房位共用同一户型种子，几何区分由
     * 模板 + 立面宽度承担；种子盐断言替换为「同 tier 每栋 seed 唯一」判据（更严）。
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxhouse")
    public static void archigenx_building_types_differ_by_form(GameTestHelper helper) {
        // tier2 住宅档模板=default(3×4)，与市政 brick(5×11)/餐饮 sand(4×7)/生活 timber(4×5) 全不同，
        // 四种类型天然可辨；tier1/tier3 有模板撞车时 HouseTypeCatalog 会退到备选模板。
        HouseTypeCatalog.BuildingType[] types = {
                HouseTypeCatalog.BuildingType.RESIDENTIAL,
                HouseTypeCatalog.BuildingType.CIVIC,
                HouseTypeCatalog.BuildingType.DINING,
                HouseTypeCatalog.BuildingType.LIVING};
        String[] names = {"住宅", "市政", "餐饮", "生活"};
        java.util.List<Map<Long, BlockState>> maps = new java.util.ArrayList<>();
        int[] spots = {0, 40, 80, 120};
        for (int i = 0; i < types.length; i++) {
            Map<Long, BlockState> m = new LinkedHashMap<>();
            collectType(spots[i], 0, 100, 2, 0x534L, 9, 6, types[i], m);
            helper.assertTrue(!m.isEmpty(), names[i] + "应真产出方块");
            helper.assertTrue(m.size() > 10, names[i] + "户型应成规模：实际" + m.size());
            maps.add(m);
        }
        // 目录层：类型 → AI 参数档彼此必须不同（几何维度的唯一来源）。
        String tRes = HouseTypeCatalog.templateFor(types[0], null);
        String tCiv = HouseTypeCatalog.templateFor(types[1], tRes);
        String tDin = HouseTypeCatalog.templateFor(types[2], tRes);
        String tLiv = HouseTypeCatalog.templateFor(types[3], tRes);
        helper.assertTrue(!tCiv.equals(tRes), "市政模板必须异于住宅档：" + tCiv + " vs " + tRes);
        helper.assertTrue(!tDin.equals(tRes), "餐饮模板必须异于住宅档：" + tDin + " vs " + tRes);
        helper.assertTrue(!tLiv.equals(tRes), "生活模板必须异于住宅档：" + tLiv + " vs " + tRes);
        helper.assertTrue(!tCiv.equals(tLiv), "市政与生活模板必须不同");
        // Item 530：类型不进种子，但同 tier 每栋 seed 必唯一——类型楼不得复用住宅房位 seed。
        int cap2 = BlueprintSeeds.capForTier(2);
        Set<Long> seeds2 = new HashSet<>();
        for (int ix = 0; ix < cap2; ix++) {
            seeds2.add(BlueprintSeeds.seedFull(0, 2, HouseTypeCatalog.buildingTypeForPlot(ix).ordinal(), ix));
        }
        helper.assertTrue(seeds2.size() == cap2, "tier2 每栋 seed 必唯一：实际" + seeds2.size() + "/" + cap2);
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(0) == HouseTypeCatalog.BuildingType.RESIDENTIAL,
                "宅基地 0 → 住宅（云端近景拍首栋房，木料判据认群系模板）");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(1) == HouseTypeCatalog.BuildingType.CIVIC,
                "宅基地 1 → 市政");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(2) == HouseTypeCatalog.BuildingType.DINING,
                "宅基地 2 → 餐饮");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(4) == HouseTypeCatalog.BuildingType.LIVING,
                "宅基地 4 → 生活");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(9) == HouseTypeCatalog.BuildingType.RESIDENTIAL,
                "宅基地 9 → 住宅");
        // 前 6 块宅基地必须凑齐 4 种类型（最小可辨证据）。
        java.util.Set<HouseTypeCatalog.BuildingType> firstSix = new java.util.HashSet<>();
        for (int i = 0; i <= 5; i++) {
            firstSix.add(HouseTypeCatalog.buildingTypeForPlot(i));
        }
        helper.assertTrue(firstSix.size() == 4, "前 6 块宅基地应覆盖 4 种类型：实际" + firstSix.size());
        // 两两不同：方块集合。
        for (int i = 0; i < maps.size(); i++) {
            for (int j = i + 1; j < maps.size(); j++) {
                helper.assertTrue(!sig(maps.get(i)).equals(sig(maps.get(j))),
                        names[i] + "与" + names[j] + "的方块集合必须不同");
            }
        }
        // 两两不同：主体三轴占用盒（宽,深,高）。
        int[][] boxes = new int[4][];
        for (int i = 0; i < maps.size(); i++) {
            boxes[i] = box3(maps.get(i));
        }
        for (int i = 0; i < boxes.length; i++) {
            for (int j = i + 1; j < boxes.length; j++) {
                helper.assertTrue(boxes[i][0] != boxes[j][0] || boxes[i][1] != boxes[j][1]
                        || boxes[i][2] != boxes[j][2], names[i] + "与" + names[j] + "的占地三轴必须不同");
            }
        }
        // 材料集合不同（模板不同 ⇒ 木料语汇/屋顶材质不同）。
        java.util.Set<BlockState> mats = new java.util.HashSet<>();
        for (int i = 0; i < maps.size(); i++) {
            mats.clear();
            mats.addAll(maps.get(i).values());
            helper.assertTrue(mats.size() > 3, names[i] + "材料集合应成规模：实际" + mats.size());
            for (int j = i + 1; j < maps.size(); j++) {
                java.util.Set<BlockState> other = new java.util.HashSet<>(maps.get(j).values());
                helper.assertTrue(!mats.equals(other), names[i] + "与" + names[j] + "的材料集合必须不同");
            }
        }
        // 体量关系：模板高度决定层数（brick 11 > sand 7 > timber 5 > default 4）。
        helper.assertTrue(boxes[1][2] > boxes[0][2], "市政高度(" + boxes[1][2] + ")应高于住宅(" + boxes[0][2] + ")");
        helper.assertTrue(boxes[2][2] > boxes[0][2], "餐饮高度(" + boxes[2][2] + ")应高于住宅(" + boxes[0][2] + ")");
        helper.assertTrue(boxes[3][2] > boxes[0][2], "生活高度(" + boxes[3][2] + ")应高于住宅(" + boxes[0][2] + ")");
        helper.succeed();
    }

    /** Item 534：类型档 → 模板 的目录断言（纯函数，不落世界）。 */
    @GameTest(template = "empty", timeoutTicks = 600, batch = "archigenxhouse")
    public static void house_type_catalog_profiles_are_distinct(GameTestHelper helper) {
        String tRes = HouseTypeCatalog.templateFor(HouseTypeCatalog.BuildingType.RESIDENTIAL, null);
        String tCiv = HouseTypeCatalog.templateFor(HouseTypeCatalog.BuildingType.CIVIC, tRes);
        String tDin = HouseTypeCatalog.templateFor(HouseTypeCatalog.BuildingType.DINING, tRes);
        String tLiv = HouseTypeCatalog.templateFor(HouseTypeCatalog.BuildingType.LIVING, tRes);
        // 四个类型四套 AI 参数档（模板 + 立面取序），这是「类型参与几何」的唯一通道；
        // Item 530 起种子只由 (tier,index) 决定，类型不进种子。
        helper.assertTrue(!tCiv.equals(tRes), "市政模板异于住宅档");
        helper.assertTrue(!tDin.equals(tRes), "餐饮模板异于住宅档");
        helper.assertTrue(!tLiv.equals(tRes), "生活模板异于住宅档");
        helper.assertTrue(!tCiv.equals(tDin) && !tCiv.equals(tLiv) && !tDin.equals(tLiv),
                "三种非住宅模板彼此不同");
        // Item 530：每栋 seed 唯一——同 tier 全部房位（含市政/餐饮/生活类型楼）的种子两两不同；
        // 类型不再进种子（旧的盐平移会与住宅房位撞车），类型楼的几何区分由模板 + 立面宽度承担。
        for (int tier = 1; tier <= 4; tier++) {
            int cap = BlueprintSeeds.capForTier(tier);
            Set<Long> seeds = new HashSet<>();
            for (int ix = 0; ix < cap; ix++) {
                seeds.add(BlueprintSeeds.seedFull(0, tier, HouseTypeCatalog.buildingTypeForPlot(ix).ordinal(), ix));
            }
            helper.assertTrue(seeds.size() == cap, "tier" + tier + " 每栋 seed 必唯一：实际" + seeds.size() + "/" + cap);
        }
        helper.assertTrue(HouseTypeCatalog.profileFor(HouseTypeCatalog.BuildingType.CIVIC).facadeRank()
                != HouseTypeCatalog.profileFor(HouseTypeCatalog.BuildingType.LIVING).facadeRank(),
                "市政与生活的立面取序不同");
        // tier1 住宅档=timber，与生活档撞车 → 应退到备选模板（不新增模板、不手搓 JSON）。
        helper.assertTrue("birch".equals(HouseTypeCatalog.templateFor(HouseTypeCatalog.BuildingType.LIVING, "timber")),
                "tier1 生活档应退到备选 birch");
        // tier3 住宅档=brick，与市政撞车 → 应退到备选 azalea。
        helper.assertTrue("azalea".equals(HouseTypeCatalog.templateFor(HouseTypeCatalog.BuildingType.CIVIC, "brick")),
                "tier3 市政档应退到备选 azalea");
        // 类型 → 宅基地的映射：每城最靠前的几块宅基地被派给非住宅类型，其余全住宅。
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(0) == HouseTypeCatalog.BuildingType.RESIDENTIAL, "0=住宅");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(1) == HouseTypeCatalog.BuildingType.CIVIC, "1=市政");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(2) == HouseTypeCatalog.BuildingType.DINING, "2=餐饮");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(3) == HouseTypeCatalog.BuildingType.DINING, "3=餐饮");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(4) == HouseTypeCatalog.BuildingType.LIVING, "4=生活");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(5) == HouseTypeCatalog.BuildingType.LIVING, "5=生活");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(6) == HouseTypeCatalog.BuildingType.RESIDENTIAL, "6=住宅");
        helper.assertTrue(HouseTypeCatalog.buildingTypeForPlot(20) == HouseTypeCatalog.BuildingType.RESIDENTIAL, "20=住宅");
        helper.succeed();
    }

    /** 占地（相对宅基地原点、房屋主体部分的 bbox 宽×深，不含地基平面 y=0）。 */
    private static int[] bbox(Map<Long, BlockState> m) {
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (long key : m.keySet()) {
            BlockPos p = BlockPos.of(key);
            if (p.getY() <= 0) {
                continue; // 地基平面是整块 18×18，不随 seed/facadeWidth 变，排除后才是房屋主体占地
            }
            minX = Math.min(minX, p.getX());
            maxX = Math.max(maxX, p.getX());
            minZ = Math.min(minZ, p.getZ());
            maxZ = Math.max(maxZ, p.getZ());
        }
        if (minX > maxX) {
            return new int[] {0, 0};
        }
        return new int[] {maxX - minX + 1, maxZ - minZ + 1};
    }

    /**
     * Item 442 P2 语义判据：每栋不同 / 区域材料因地制宜 / 落位合法 / 真跑产出。
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxhouse")
    public static void archigenx_house_semantics(GameTestHelper helper) {
        final int floorY = 100;

        // 判据4：tier3 第一栋真跑产出非空。尺寸 18 是 Item 448 返工后的宅基地（原生房 1:1 落房）。
        Map<Long, BlockState> a = new LinkedHashMap<>();
        int nA = collect(64, 64, 18, floorY, 3, 0x1234L, 1, 0, a);
        helper.assertTrue(nA > 0, "tier3 第一栋应真产出方块（生成失败=硬依赖回退，CI 必红）");
        helper.assertTrue(!a.isEmpty(), "tier3 第一栋账本应非空");

        // 判据3：全部落在宅基地 [x0,x0+size) × [z0,z0+size) × y>=floorY，且至少一块高于地坪。
        // 原生落房后尺寸参数是宅基地边长（18），房屋不再等比缩放，判据口径不变。
        boolean above = false;
        for (long key : a.keySet()) {
            BlockPos p = BlockPos.of(key);
            helper.assertTrue(p.getX() >= 0 && p.getX() < 18, "房屋越出宅基地 x: " + p);
            helper.assertTrue(p.getZ() >= 0 && p.getZ() < 18, "房屋越出宅基地 z: " + p);
            helper.assertTrue(p.getY() >= 0, "房屋方块低于地坪: " + p);
            if (p.getY() > 0) {
                above = true;
            }
        }
        // 原生足迹万一超出宅基地（防御路径）：收缩后仍不得越界。
        Map<Long, BlockState> shrunk = new LinkedHashMap<>();
        collect(100, 100, 5, floorY, 4, 0x5555L, 1, 0, shrunk);
        for (long key : shrunk.keySet()) {
            BlockPos p = BlockPos.of(key);
            helper.assertTrue(p.getX() >= 0 && p.getX() < 5, "收缩房越出宅基地 x: " + p);
            helper.assertTrue(p.getZ() >= 0 && p.getZ() < 5, "收缩房越出宅基地 z: " + p);
        }
        helper.assertTrue(above, "tier3 房屋应至少有一块高于地坪（墙/顶真生成）");

        // 判据1：同 tier 第二栋（不同 seed）的方块位置集合必须不同。
        Map<Long, BlockState> b = new LinkedHashMap<>();
        int nB = collect(80, 80, 18, floorY, 3, 0x1234L, 1, 1, b);
        helper.assertTrue(nB > 0, "tier3 第二栋应真产出方块");
        Set<Long> pa = a.keySet();
        Set<Long> pb = b.keySet();
        helper.assertTrue(!pa.equals(pb), "同 tier 两栋房的方块位置集合应不同（每栋不同）");
        // 判据1b（Item 448 随机房屋）：同 tier 同群系两栋的占地也要不同，不只位置错位。
        int[] boxA = bbox(a);
        int[] boxB = bbox(b);
        helper.assertTrue(boxA[0] != boxB[0] || boxA[1] != boxB[1],
                "同 tier 两栋房的占地应不同，实测 " + boxA[0] + "x" + boxA[1] + " vs " + boxB[0] + "x" + boxB[1]);

        // 判据2：tier3 与 tier4 房屋的材料集合必须不同（区域材料因地制宜）。
        Map<Long, BlockState> t3 = new LinkedHashMap<>();
        Map<Long, BlockState> t4 = new LinkedHashMap<>();
        collect(96, 96, 18, floorY, 3, 0x1234L, 1, 0, t3);
        collect(96, 96, 18, floorY, 4, 0x1234L, 1, 0, t4);
        Set<BlockState> m3 = new HashSet<>(t3.values());
        Set<BlockState> m4 = new HashSet<>(t4.values());
        helper.assertTrue(!m3.equals(m4), "tier3 与 tier4 房屋的材料集合应不同（区域材料因地制宜）");

        log("PASS tier3 栋A " + nA + " 块 / 栋B " + nB + " 块；tier3 材料 " + m3.size() + " 种，tier4 材料 " + m4.size() + " 种");
        helper.succeed();
    }

    /**
     * Item 448 随机房屋：同 tier、同群系（同一模板）的多栋，seed 按 (tier, index) 区分，
     * facadeWidth 按 (cityId, index) 区分，
     * 断言「每栋方块集合不同」且「占地不同」——不是把同一份几何平移到另一个宅基地。
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxhouse")
    public static void archigenx_houses_are_randomized(GameTestHelper helper) {
        final int floorY = 100;
        List<Map<Long, BlockState>> houses = new ArrayList<>();
        for (int i = 0; i < 4; i++) {
            Map<Long, BlockState> m = new LinkedHashMap<>();
            collect(60 + i * 40, 60 + i * 40, 18, floorY, 4, 0x1234L, 2, i, m);
            helper.assertTrue(!m.isEmpty(), "tier4 第 " + i + " 栋应真产出方块");
            houses.add(m);
        }
        for (int i = 0; i < houses.size(); i++) {
            for (int j = i + 1; j < houses.size(); j++) {
                helper.assertTrue(!houses.get(i).keySet().equals(houses.get(j).keySet()),
                        "同 tier 同群系第 " + i + " 栋与第 " + j + " 栋的方块集合应不同（每栋不同）");
            }
        }
        // 占地不同：四栋的 bbox 不全都相同；且同一模板下相邻两栋的占地必须不同。
        int[] box0 = bbox(houses.get(0));
        int[] box1 = bbox(houses.get(1));
        helper.assertTrue(box0[0] != box1[0] || box0[1] != box1[1],
                "同 tier 同群系相邻两栋的占地应不同，实测 " + box0[0] + "x" + box0[1] + " vs " + box1[0] + "x" + box1[1]);
        Set<String> shapes = new LinkedHashSet<>();
        for (Map<Long, BlockState> m : houses) {
            int[] box = bbox(m);
            shapes.add(box[0] + "x" + box[1]);
        }
        helper.assertTrue(shapes.size() > 1, "同 tier 同群系四栋的占地不应全部相同，实测 " + shapes);
        log("PASS 随机房屋：tier4 四栋方块集合两两不同，占地形态 " + shapes.size() + " 种");
        helper.succeed();
    }

    /**
     * Item 528：群系模板的木料族判据。
     *
     * <p>前段断言调色板本身（纯函数，不依赖生成）：白桦模板的墙/地板/柱/门/栅栏必须是白桦族，
     * 丛林模板必须是丛林族，且非群系模板不覆盖木料。后段断言真跑出来的房屋：白桦房只含白桦木、
     * 不含丛林木，丛林房反之。这两段就是视觉验收「近景能看出白桦林是白桦木、丛林是丛林木」的
     * 代码侧依据（图由云端 visual 工作流拍，郁酱亲看）。</p>
     */
    @GameTest(template = "empty", timeoutTicks = 3600, batch = "archigenxhouse")
    public static void archigenx_biome_house_semantics(GameTestHelper helper) {
        final int floorY = 140;

        // 判据5a：群系模板调色板的木料族。
        CityMaterial.Palette birch = CityMaterial.paletteForHouse(BiomeHouseStyle.BIRCH, 3);
        CityMaterial.Palette jungle = CityMaterial.paletteForHouse(BiomeHouseStyle.JUNGLE, 3);
        helper.assertTrue(birch.wall().is(Blocks.BIRCH_PLANKS), "白桦模板墙面应为白桦木板，实=" + birch.wall());
        helper.assertTrue(birch.floorA().is(Blocks.BIRCH_PLANKS), "白桦模板地板应为白桦木板，实=" + birch.floorA());
        helper.assertTrue(birch.post().is(Blocks.BIRCH_LOG), "白桦模板柱子应为白桦原木，实=" + birch.post());
        helper.assertTrue(birch.door().is(Blocks.BIRCH_DOOR), "白桦模板门应为白桦木门，实=" + birch.door());
        helper.assertTrue(birch.fence().is(Blocks.BIRCH_FENCE), "白桦模板栅栏应为白桦木栅栏，实=" + birch.fence());
        helper.assertTrue(jungle.wall().is(Blocks.JUNGLE_PLANKS), "丛林模板墙面应为丛林木板，实=" + jungle.wall());
        helper.assertTrue(jungle.post().is(Blocks.JUNGLE_LOG), "丛林模板柱子应为丛林原木，实=" + jungle.post());
        helper.assertTrue(jungle.door().is(Blocks.JUNGLE_DOOR), "丛林模板门应为丛林木门，实=" + jungle.door());
        helper.assertTrue(!birch.wall().is(Blocks.JUNGLE_PLANKS), "白桦调色板不该混入丛林木");
        // 非群系模板（null）不覆盖木料：材质仍等于 of(tier)。
        helper.assertTrue(CityMaterial.paletteForHouse(null, 3).wall().equals(CityMaterial.of(3).wall()),
                "null 模板应原样返回 tier 调色板，实=" + CityMaterial.paletteForHouse(null, 3).wall()
                        + "，期望=" + CityMaterial.of(3).wall());
        helper.assertTrue(!BiomeHouseStyle.overridesWood("timber"), "timber 不该被当成群系木料模板");

        // 判据5b：真跑两栋群系模板房屋，木料族不串。
        Map<Long, BlockState> b = new LinkedHashMap<>();
        Map<Long, BlockState> j = new LinkedHashMap<>();
        int nBirch = collect(112, 112, 6, floorY, 3, 0x5280L, 1, 0, BiomeHouseStyle.BIRCH, b);
        int nJungle = collect(144, 112, 6, floorY, 3, 0x5280L, 1, 0, BiomeHouseStyle.JUNGLE, j);
        helper.assertTrue(nBirch > 0, "白桦群系模板应真产出方块（生成失败=硬依赖回退，CI 必红）");
        helper.assertTrue(nJungle > 0, "丛林群系模板应真产出方块（生成失败=硬依赖回退，CI 必红）");

        Set<Block> birchBlocks = new HashSet<>();
        for (BlockState st : b.values()) {
            birchBlocks.add(st.getBlock());
        }
        Set<Block> jungleBlocks = new HashSet<>();
        for (BlockState st : j.values()) {
            jungleBlocks.add(st.getBlock());
        }
        helper.assertTrue(birchBlocks.contains(Blocks.BIRCH_PLANKS),
                "白桦房应含白桦木板（墙/地板/顶），实=" + birchBlocks);
        helper.assertTrue(!birchBlocks.contains(Blocks.JUNGLE_PLANKS)
                && !birchBlocks.contains(Blocks.JUNGLE_LOG), "白桦房不该混入丛林木，实=" + birchBlocks);
        helper.assertTrue(jungleBlocks.contains(Blocks.JUNGLE_PLANKS),
                "丛林房应含丛林木板（墙/地板/顶），实=" + jungleBlocks);
        helper.assertTrue(!jungleBlocks.contains(Blocks.BIRCH_PLANKS)
                && !jungleBlocks.contains(Blocks.BIRCH_LOG), "丛林房不该混入白桦木，实=" + jungleBlocks);

        log("PASS 群系模板 白桦房 " + nBirch + " 块（材料 " + birchBlocks.size() + " 种）/ 丛林房 "
                + nJungle + " 块（材料 " + jungleBlocks.size() + " 种）");
        helper.succeed();
    }

    /**
     * Item 540：门口必须朝临街道路。对每个 tier × 每个临街朝向摆一栋房，断言门块在
     * 「该朝向侧」的房屋主体半区，且门的 FACING 轴与道路轴一致（不背对、不侧对）。
     */
    @GameTest(template = "empty", timeoutTicks = 7200, batch = "archigenxhouse")
    public static void archigenx_door_faces_road(GameTestHelper helper) {
        final int floorY = 100;
        int checked = 0;
        for (int tier = 1; tier <= 4; tier++) {
            for (int facing = 0; facing < 4; facing++) {
                Map<Long, BlockState> m = new LinkedHashMap<>();
                collectFacing(200 + tier * 40, 200 + facing * 40, 18, floorY, tier, 0x5400L + tier, 7, 0, null, facing, m);
                helper.assertTrue(!m.isEmpty(), "tier" + tier + " facing=" + facing + " 应真产出方块");
                int minX = Integer.MAX_VALUE, maxX = Integer.MIN_VALUE;
                int minZ = Integer.MAX_VALUE, maxZ = Integer.MIN_VALUE;
                for (long key : m.keySet()) {
                    BlockPos p = BlockPos.of(key);
                    if (p.getY() <= 0) {
                        continue;
                    }
                    minX = Math.min(minX, p.getX()); maxX = Math.max(maxX, p.getX());
                    minZ = Math.min(minZ, p.getZ()); maxZ = Math.max(maxZ, p.getZ());
                }
                int cx = (minX + maxX) / 2;
                int cz = (minZ + maxZ) / 2;
                List<int[]> doors = new ArrayList<>(); // [x, z, axis]
                for (Map.Entry<Long, BlockState> e : m.entrySet()) {
                    BlockState st = e.getValue();
                    if (!(st.getBlock() instanceof DoorBlock)) {
                        continue;
                    }
                    BlockPos p = BlockPos.of(e.getKey());
                    Direction df = st.getValue(DoorBlock.FACING);
                    int axis = (df == Direction.NORTH || df == Direction.SOUTH) ? 0 : 1;
                    doors.add(new int[]{p.getX(), p.getZ(), axis});
                }
                // 部分模板（如砖房）入口用楼梯而非门方块，不能要求一定有 DoorBlock；仅作诊断记录。
                // Item 540：主入口门 = 生成器 entranceIndex 那块门（orientTo 就是把它转到朝路）。
                // 不再用「离临街墙最近的门」猜——多门房屋会误选内部门，造成假红/假绿。
                StringBuilder all = new StringBuilder();
                for (int[] d : doors) {
                    if (all.length() > 0) {
                        all.append(' ');
                    }
                    all.append(d[0]).append(',').append(d[1]).append(':').append(d[2]);
                }
                int[] ep = ArchigenxHouses.entranceDoorWorldPos(200 + tier * 40, 200 + facing * 40, 18, floorY,
                        tier, 0x5400L + tier, 7, 0, null, facing);
                helper.assertTrue(ep != null, "tier" + tier + " facing=" + facing + " 应能定位主入口门口方块；门共 "
                        + doors.size() + " 块=[" + all + "]");
                // m 用「相对宅基地坐标」作键（collectFacing：x-x0, y-floorY, z-z0），ep 是绝对坐标，先换算。
                int rx = ep[0] - (200 + tier * 40);
                int ry = ep[1] - floorY;
                int rz = ep[2] - (200 + facing * 40);
                BlockState est = m.get(BlockPos.asLong(rx, ry, rz));
                helper.assertTrue(est != null, "tier" + tier + " facing=" + facing + " 入口门应已放置 @(" + ep[0] + ","
                        + ep[1] + "," + ep[2] + ")；门共 " + doors.size() + " 块=[" + all + "]");
                if (est.getBlock() instanceof DoorBlock) {
                    Direction eDir = est.getValue(DoorBlock.FACING);
                    Direction roadDir = switch (facing) {
                        case 0 -> Direction.NORTH;
                        case 1 -> Direction.EAST;
                        case 2 -> Direction.SOUTH;
                        default -> Direction.WEST;
                    };
                    // 门 FACING 是「朝外」法向（模板门廊在 FACING 侧），主门应正对街道。
                    helper.assertTrue(eDir == roadDir,
                            "tier" + tier + " facing=" + facing + " 主门应正对街道 " + roadDir + "，实=" + eDir
                                    + " @(" + ep[0] + "," + ep[1] + "," + ep[2] + ")；门共 " + doors.size()
                                    + " 块=[" + all + "]；bbox=[" + minX + "," + maxX + "," + minZ + "," + maxZ + "]");
                }
                boolean onRoadSide = switch (facing) {
                    case 0 -> rz <= cz;
                    case 1 -> rx >= cx;
                    case 2 -> rz >= cz;
                    default -> rx <= cx;
                };
                helper.assertTrue(onRoadSide, "tier" + tier + " facing=" + facing + " 主门应落在临街半区（门 @("
                        + ep[0] + "," + ep[1] + "," + ep[2] + "）；bbox=[" + minX + "," + maxX + "," + minZ + ","
                        + maxZ + "] cx=" + cx + ",cz=" + cz + "）");
                checked++;
            }
        }
        log("PASS 门朝路：tier1-4 × facing 0-3 共 " + checked + " 栋，门块在临街侧且门朝向轴与道路轴一致");
        helper.succeed();
    }
}
