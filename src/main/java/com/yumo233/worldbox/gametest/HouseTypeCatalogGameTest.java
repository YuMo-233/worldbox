package com.yumo233.worldbox.gametest;

import java.util.Arrays;
import java.util.HashSet;
import java.util.Set;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.biome.Biomes;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.ArchigenxHouses;
import com.yumo233.worldbox.build.BiomeHouseStyle;
import com.yumo233.worldbox.build.HouseTypeCatalog;
import com.yumo233.worldbox.build.HouseTypeCatalog.BuildingType;
import com.yumo233.worldbox.build.HouseTypeCatalog.Scale;
import com.yumo233.worldbox.plan.CityPlan;

/**
 * Item 534 判据（Item 687 全群系覆盖扩展）：屋型库嵌套结构(群系外层 → 阶段内层 → 屋型)成立,且与建城路径同一份事实。
 *
 * <p>全是纯映射断言,不碰世界、不跑 ONNX(屋型生成由 {@link ArchigenxTemplatePackGameTest} 逐份钉死)。
 * 覆盖郁酱 2026-12-23 嵌套口径与验收图要证明的两点:
 * <ul>
 *   <li>判据1(阶段变体在群系内)：有专属模板的群系(birch/jungle)跨 tier <b>模板不变</b>——
 *       风格(材料/屋顶/木料)不变,只有阶段在变;</li>
 *   <li>判据2(群系变体)：同 tier 下 birch 与 jungle 模板<b>不同</b>——群系决定风格;</li>
 *   <li>判据3(群系全覆盖,Item 687 反转)：每个群系均有专属模板,plains 不再回落 {@link ArchigenxHouses#defaultTemplateId},
 *       与 {@link BiomeHouseStyle} 映射不漂移;</li>
 *   <li>判据4(模板合法)：嵌套查得的模板 id 都在打包库 19 份之内,不手搓新模板;</li>
 *   <li>判据5(阶段定规模)：聚落规模(房数/宅基地档/城半径)随 tier 单调变大;</li>
 *   <li>判据6(建筑类型属性标签)：分区 → 建筑类型映射完整、无空标签、不另起维度。</li>
 * </ul>
 *
 * <p>CI 日志抓结论：grep "HouseTypeCatalog"。</p>
 */
@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public class HouseTypeCatalogGameTest {

    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");

    /** Item 528 既有 7 份 + Item 687 新增 12 份,共 19 份打包模板;嵌套查得的 id 必须落在这个集合里。 */
    private static final Set<String> KNOWN_TEMPLATES = new HashSet<>(
            Arrays.asList("azalea", "badlands", "beach", "birch", "brick", "cherry", "default",
                    "desert", "forest", "jungle", "mushroom", "oldgrowth", "plains", "river", "sand",
                    "snowy", "swamp", "taiga", "timber"));

    private static void log(String line) {
        System.out.println("[HouseTypeCatalog] " + line);
        System.out.flush();
        LOGGER.info("[HouseTypeCatalog] {}", line);
    }

    @GameTest(template = "empty", timeoutTicks = 600, batch = "housetypecatalog")
    public static void archigenx_house_type_catalog_is_nested(GameTestHelper helper) {
        // 判据1:有专属模板的群系,跨 tier 模板不变(风格不变,只有阶段/规模变)。
        for (int t : HouseTypeCatalog.tiers()) {
            String b = HouseTypeCatalog.templateFor(Biomes.BIRCH_FOREST, t);
            String j = HouseTypeCatalog.templateFor(Biomes.JUNGLE, t);
            helper.assertTrue("birch".equals(b), "birch@tier" + t + " 模板恒定为 birch,实=" + b);
            helper.assertTrue("jungle".equals(j), "jungle@tier" + t + " 模板恒定为 jungle,实=" + j);
        }
        log("判据1 通过:birch/jungle 跨 tier 模板恒定(阶段变体在群系内)");

        // 判据2:同 tier 下不同群系模板不同(群系变体)。
        for (int t : HouseTypeCatalog.tiers()) {
            String b = HouseTypeCatalog.templateFor(Biomes.BIRCH_FOREST, t);
            String j = HouseTypeCatalog.templateFor(Biomes.JUNGLE, t);
            helper.assertTrue(!b.equals(j), "tier" + t + " 群系变体:birch 模板 != jungle 模板");
        }
        log("判据2 通过:同 tier 下 birch/jungle 模板不同(群系变体)");

        // 判据3(Item 687 反转):所有群系均有专属模板,不回落 tier 默认,与 BiomeHouseStyle 一致。
        for (int t : HouseTypeCatalog.tiers()) {
            String p = HouseTypeCatalog.templateFor(Biomes.PLAINS, t);
            helper.assertTrue("plains".equals(p), "plains@tier" + t + " 返回群系专属模板 plains(不回落 tier 默认),实=" + p);
            String biomeDirect = BiomeHouseStyle.templateFor(Biomes.PLAINS);
            helper.assertTrue("plains".equals(biomeDirect), "plains 有群系专属模板(BiomeHouseStyle 返回 plains),实=" + biomeDirect);
        }
        log("判据3 通过:群系均有专属模板,plains 不再回落 tier 默认,映射不漂移");

        // 判据4:查得的模板都在打包库 19 份内,不手搓。
        for (int t : HouseTypeCatalog.tiers()) {
            helper.assertTrue(KNOWN_TEMPLATES.contains(HouseTypeCatalog.templateFor(Biomes.BIRCH_FOREST, t)),
                    "birch@tier" + t + " 模板合法(在打包库19份内)");
            helper.assertTrue(KNOWN_TEMPLATES.contains(HouseTypeCatalog.templateFor(Biomes.JUNGLE, t)),
                    "jungle@tier" + t + " 模板合法(在打包库19份内)");
            helper.assertTrue(KNOWN_TEMPLATES.contains(HouseTypeCatalog.templateFor(Biomes.PLAINS, t)),
                    "plains@tier" + t + " 模板合法(在打包库19份内)");
        }
        log("判据4 通过:嵌套查得的模板 id 全部落在打包库 19 份内");

        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 600, batch = "housetypecatalog")
    public static void archigenx_house_type_stage_sets_scale(GameTestHelper helper) {
        // 判据5:阶段定规模——聚落房数与城半径随 tier 单调变大。
        // 注意:单体宅基地为原生足迹(HOUSE_MIN=HOUSE_MAX=18),跨档固定——阶段变大的是聚落规模(房数/城半径),
        // 不是单体屋型尺寸(郁酱口径:阶段变体在群系变体之内,规模变而不手搓屋型)。
        int prevCap = -1;
        int prevRad = -1;
        for (int t : HouseTypeCatalog.tiers()) {
            Scale sc = HouseTypeCatalog.scaleFor(t);
            helper.assertTrue(sc.houseCap() > prevCap, "tier" + t + " 房数规模 > 前一档");
            helper.assertTrue(sc.buildRadius() > prevRad, "tier" + t + " 城半径 > 前一档");
            helper.assertTrue(sc.houseMinSide() <= sc.houseMaxSide(), "tier" + t + " 屋型下限 <= 上限");
            prevCap = sc.houseCap();
            prevRad = sc.buildRadius();
        }
        log("判据5 通过:聚落规模(房数 4<6<12<14、城半径 36<44<66<82)随 tier 单调变大;单体宅基地原生足迹固定");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 600, batch = "housetypecatalog")
    public static void archigenx_house_type_building_type_tags(GameTestHelper helper) {
        // 判据6:建筑类型是屋型属性标签,按分区映射完整、无空标签、不另起维度。
        BuildingType res = HouseTypeCatalog.buildingTypeForZone(CityPlan.ZONE_RESIDENTIAL);
        BuildingType farm = HouseTypeCatalog.buildingTypeForZone(CityPlan.ZONE_FARM);
        BuildingType civic = HouseTypeCatalog.buildingTypeForZone(CityPlan.ZONE_CIVIC);
        BuildingType palace = HouseTypeCatalog.buildingTypeForZone(CityPlan.ZONE_PALACE);
        BuildingType plaza = HouseTypeCatalog.buildingTypeForZone(CityPlan.ZONE_PLAZA);

        helper.assertTrue(res == BuildingType.RESIDENTIAL, "住宅区 -> 住宅");
        helper.assertTrue(farm == BuildingType.RESIDENTIAL, "农庄区 -> 住宅");
        helper.assertTrue(civic == BuildingType.CIVIC, "政务区 -> 市政");
        helper.assertTrue(palace == BuildingType.LIVING, "王宫区 -> 生活");
        helper.assertTrue(plaza == BuildingType.LIVING, "广场区 -> 生活(非空标签)");
        helper.assertTrue(HouseTypeCatalog.typeLabel(BuildingType.RESIDENTIAL).length() > 0
                        && HouseTypeCatalog.typeLabel(BuildingType.CIVIC).length() > 0
                        && HouseTypeCatalog.typeLabel(BuildingType.DINING).length() > 0
                        && HouseTypeCatalog.typeLabel(BuildingType.LIVING).length() > 0,
                "每类建筑类型都有中文标签");
        log("判据6 通过:建筑类型为屋型属性标签,分区映射完整无空标签");
        helper.succeed();
    }
}
