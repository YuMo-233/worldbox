package com.yumo233.worldbox.build;

import java.util.List;

import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;

import com.yumo233.worldbox.plan.CityPlan;

/**
 * Item 534：屋型库的<b>显式嵌套目录</b> —— 群系(外层) → 阶段/等级(内层) → 屋型。
 *
 * <p><b>郁酱口径(2026-12-23 原话)</b>：「群系和阶段是嵌套关系——群系是外层维度,阶段(等级)是群系内部的
 * 变体。同一个群系,升多少级都还是那个群系的建筑风格,只是规模/等级变。等级的变体是在群系的变体之内的。」</p>
 *
 * <p><b>为什么是「目录」而不是「新模板」</b>：本目录不定义任何屋型/建筑文件。屋型(户型+方块几何)一律由
 * ArchiGenX 模组自带的 AI 引擎 {@code Generator.blueprint(houseSeed(tier,cityId,index))} 实时 ONNX 推理
 * 生成(郁酱:「不要让工人自己手搓任何建筑文件,用模组自带的 AI 工具去做」)；模板(材料/屋顶/装饰风格)沿用
 * Item 528 既有 7 份(azalea/birch/brick/default/jungle/sand/timber),不手搓。本目录只做一件事：把运行时
 * 那条「群系定风格、阶段定规模」的嵌套查找<b>显式化 + 可断言</b>，供 GameTest 钉死、供视觉场景/命令查询。</p>
 *
 * <h2>嵌套结构(与建城路径同一份事实)</h2>
 * <ul>
 *   <li><b>外层 群系</b> → {@link BiomeHouseStyle#templateFor(ResourceKey)}：有专属模板的群系
 *       (白桦林/老白桦林=birch,丛林/稀疏丛林/竹林=jungle)定「风格/材料/屋顶/木料族」；其余群系返回 {@code null}
 *       回落到 tier 默认模板。</li>
 *   <li><b>内层 阶段(tier 1..4)</b> → {@link ArchigenxHouses#defaultTemplateId(int)} +
 *       {@code houseSeed(tier,cityId,index)} + {@code facadeWidthFor} + {@link CityPlots#HOUSE_CAP}：
 *       定「规模/等级」——聚落房数、城半径（单体宅基地为原生足迹 18×18，跨档固定）。同群系跨 tier，<b>风格不变、规模变</b>，
 *       正是「阶段变体在群系变体之内」。</li>
 * </ul>
 *
 * <p><b>技术边界(如实记录)</b>：AI 引擎按 {@code (tier,index)} 产户型、不分建筑类型；且房屋按
 * {@code Generator.plan} 的<b>原生足迹</b>落房(ArchigenxHouses,Item 448：不再整栋等比缩放)。因此对
 * <b>有专属模板的群系(birch/jungle)</b>，阶段变体体现为<b>聚落规模</b>(房数 4→6→12→14、城半径变大)，
 * 单体屋型尺寸锁定在该模板原生足迹；单体尺寸随阶段变化只发生在「无专属模板、走 tier 默认模板」的路径
 * (此时模板本身随 tier 换,风格也随之变)。本目录忠实反映该事实，不为制造「尺寸也变」而手搓任何模板/屋型。</p>
 *
 * <p>建筑类型(住宅/市政/餐饮/生活)是屋型的<b>属性标签</b>(见 {@link BuildingType})，按城市分区
 * {@link CityPlan#ZONE_*} 归类，<b>不另起独立维度、不手搓独立建筑</b>。住宅由 AI 屋型生成；
 * 市政/生活类在分区层用既有 CityMaterial 调色板建造，餐饮/招牌走分区装饰。</p>
 */
public final class HouseTypeCatalog {

    private HouseTypeCatalog() {}

    /**
     * 建筑类型 —— 屋型的属性标签(郁酱:「建筑类型作为屋型的属性标签,不另起独立维度」)。
     *
     * <p>AI 引擎按 {@code (tier,index)} 产户型、本身不分类型；类型是分区语义的归类，不是几何维度。</p>
     */
    public enum BuildingType {
        /** 住宅：AI 屋型(Generator.blueprint)逐栋生成的民居。 */
        RESIDENTIAL("住宅"),
        /** 市政/市政厅：城级政务建筑,分区层建造。 */
        CIVIC("市政"),
        /** 餐饮/酒馆：带招牌、檐篷等分区装饰的营业建筑。 */
        DINING("餐饮"),
        /** 生活/市集·作坊：粮仓、市集、作坊等生活配套。 */
        LIVING("生活");

        private final String label;

        BuildingType(String label) {
            this.label = label;
        }

        /** 中文标签,供日志/图说可读。 */
        public String label() {
            return label;
        }
    }

    /** 目录里的一个屋型格：(群系外层 key, 阶段内层 key, 选用模板 id, 建筑类型标签)。 */
    public record Cell(String biomeKey, int tier, String templateId, BuildingType buildingType) {}

    /**
     * 嵌套查找：群系 → 阶段 → 模板 id。
     *
     * <p>完全等价于建城路径 {@code houseTemplateId()}：群系有专属模板则用它(定风格,跨 tier 不变)，
     * 否则回落 {@link ArchigenxHouses#defaultTemplateId(int)}(定规模,随 tier 变)。纯函数,不碰世界状态,
     * GameTest 可直接断言「同群系跨 tier 模板一致 / 不同群系模板不同」。</p>
     *
     * @param biomeKey 群系 key,可为 {@code null}(无群系上下文 → 走 tier 默认模板)
     * @param tier     城市阶段 1..4(越界按 {@link CityLayout#clampTier(int)} 夹取)
     */
    public static String templateFor(ResourceKey<Biome> biomeKey, int tier) {
        String biomeTemplate = BiomeHouseStyle.templateFor(biomeKey);
        if (biomeTemplate != null) {
            return biomeTemplate;
        }
        return ArchigenxHouses.defaultTemplateId(tier);
    }

    /**
     * 城市分区 → 建筑类型标签(属性归类,不是几何维度)。
     *
     * <p>映射与城市分区规划的分区职责一致：住宅/农庄区 → 住宅；政务区 → 市政；
     * 王宫区 → 生活(城主府邸,非普通民居)；其余(广场/粮仓/农田)按就近语义归入生活配套。
     * 未知分区回落到生活,避免空标签。</p>
     */
    public static BuildingType buildingTypeForZone(int zoneKind) {
        switch (zoneKind) {
            case CityPlan.ZONE_RESIDENTIAL:
            case CityPlan.ZONE_FARM:
                return BuildingType.RESIDENTIAL;
            case CityPlan.ZONE_CIVIC:
                return BuildingType.CIVIC;
            case CityPlan.ZONE_PALACE:
                return BuildingType.LIVING;
            default:
                return BuildingType.LIVING;
        }
    }

    /** 建筑类型 → 中文标签(供图说/日志)。 */
    public static String typeLabel(BuildingType type) {
        return type == null ? "" : type.label();
    }

    /**
     * 阶段规模描述符：该 tier 的<b>聚落规模</b>(不是单体屋型尺寸)。委托既有
     * {@link CityPlots} 常量,不另立数值,避免与建城路径漂移。
     *
     * @param tier 城市阶段 1..4
     */
    public record Scale(int houseCap, int houseMinSide, int houseMaxSide, int buildRadius) {}

    /** 取某阶段的聚落规模档(委托 CityPlots/CityLayout 既有常量)。 */
    public static Scale scaleFor(int tier) {
        int t = CityLayout.clampTier(tier);
        return new Scale(CityPlots.HOUSE_CAP[t],
                CityLayout.houseMinSide(t),
                CityLayout.houseMaxSide(t),
                CityLayout.buildRadius(t));
    }

    /** 目录覆盖的全部阶段(1..4),按升序。 */
    public static List<Integer> tiers() {
        return List.of(1, 2, 3, 4);
    }

    /** 有专属群系模板的群系 key(birch/jungle);无专属模板的群系返回 {@code null}。 */
    public static String biomeTemplate(ResourceKey<Biome> biomeKey) {
        return BiomeHouseStyle.templateFor(biomeKey);
    }
}
