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
 * <h2>Item 534 返工：建筑类型升级为几何维度（仍然全部由 AI 引擎生成）</h2>
 *
 * <p><b>返工根因(郁酱 2026-12-24 原话)</b>：「不是说好的不重合吗？我怎么感觉你这画面中的建筑全是同一个户型呢」。
 * 旧实现里 {@link BuildingType} 只是标签——AI 引擎按 {@code (tier,index)} 出户型，类型不参与生成，
 * 于是一城之内不同类型建筑的几何完全一样。本条作废：类型现在<b>真的</b>参与生成。</p>
 *
 * <p><b>为什么只能这样参与</b>：ArchiGenX 的 {@code Generator} 只有三个可调量——
 * {@code blueprint(long seed)}（户型/房间布局）、{@code BuildingTemplate}（材料/屋顶/立面宽高）、
 * {@code Params(seed, cell, facadeWidth)}（立面宽度）；没有任何「建筑类型/房间数/足迹」参数，
 * 也不允许手搓模板（郁酱原话「不要让工人自己手搓任何建筑文件」）。所以类型的几何区分 =
 * 把这三样<b>已有的</b> AI 参数按类型配档（见 {@link GenerativeProfile}），由 {@code ArchigenxHouses}
 * 真正喂给引擎。没有新增任何建筑文件。</p>
 */
public final class HouseTypeCatalog {

    private HouseTypeCatalog() {}

    /**
     * 建筑类型 —— 屋型的属性标签(郁酱:「建筑类型作为屋型的属性标签,不另起独立维度」)。
     *
     * <p>Item 534 返工：类型已进入几何——每种类型在 {@link #profileFor} 里带一套 AI 生成参数
 * （模板/种子盐/立面宽度取序），由 {@code ArchigenxHouses} 真正喂给 AI 引擎。分区语义（{@code buildingTypeForZone}）
 * 仍保留用于标签/装饰，但几何不再只靠它。</p>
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

    /** 立面宽度取序：同一模板的宽度候选里怎么挑（Generator 的 facadeWidth 入参）。 */
    public enum FacadeWidthRank {
        /** 沿用旧的按 (tier,cityId,index) 哈希挑选——住宅档保持 Item 448 的既有行为。 */
        HASHED,
        /** 取最窄的候选（不抢街面）。 */
        NARROW,
        /** 取中间的候选。 */
        MEDIUM,
        /** 取最宽的候选（市政要横展面）。 */
        WIDE
    }

    /**
     * 建筑类型的 AI 生成参数档 —— 这是「类型参与几何」的唯一通道。
     *
     * @param type         类型
     * @param templateId   该类型固定的 ArchiGenX 模板 id（{@code null} = 沿用群系/阶段模板，即住宅）
     * @param altTemplateId 与住宅档模板撞车时的备选（不新增模板，只是换用既有 7 份里的另一份）
     * @param seedSalt     种子盐（Item 687 起仅保留取值，退出种子派生路径，见 {@link BlueprintSeeds#seedFull}；原语义见 {@link BlueprintSeeds#seedFor}）
     * @param facadeRank   立面宽度取序
     */
    public record GenerativeProfile(BuildingType type, String templateId, String altTemplateId,
                                    int seedSalt, FacadeWidthRank facadeRank) {}

    /** 四种类型的 AI 参数档（模板取自既有 7 份：brick 5×11 最高、azalea 5×7、sand 4×7、timber 4×5）。 */
    private static final GenerativeProfile[] PROFILES = {
        // 住宅：群系/阶段模板（Item 528 口径不变），基准种子，HASHED 立面
        new GenerativeProfile(BuildingType.RESIDENTIAL, null, null, 0, FacadeWidthRank.HASHED),
        // 市政：brick（5×11，最高的地标体量），种子 +3，最宽立面
        new GenerativeProfile(BuildingType.CIVIC, "brick", "azalea", 3, FacadeWidthRank.WIDE),
        // 餐饮：sand（4×7，中等体量），种子 +2，最宽立面
        new GenerativeProfile(BuildingType.DINING, "sand", "jungle", 2, FacadeWidthRank.WIDE),
        // 生活：timber（4×5，基础小体量），种子 +1，中间立面
        new GenerativeProfile(BuildingType.LIVING, "timber", "birch", 1, FacadeWidthRank.MEDIUM),
    };

    /** 取某类型的 AI 参数档；{@code null} 按住宅处理。 */
    public static GenerativeProfile profileFor(BuildingType type) {
        BuildingType t = type == null ? BuildingType.RESIDENTIAL : type;
        for (GenerativeProfile p : PROFILES) {
            if (p.type() == t) {
                return p;
            }
        }
        return PROFILES[0];
    }

    /**
     * 种子盐（给 {@link BlueprintSeeds#seedFor}）。
     *
     * <p>Item 687 起种子派生改走 {@link BlueprintSeeds#seedFull}（用 typeOrdinal 参与，不经盐平移），
     * 此盐值退出种子派生路径、仅保留取值以维持 {@code ArchigenxHouseGameTest} 对「非住宅类型盐≠住宅盐」
     * 的既有断言。取值与语义（住宅0/市政3/餐饮2/生活1）一字未改，不删不改松。</p>
     */
    public static int seedSalt(BuildingType type) {
        return profileFor(type).seedSalt();
    }

    /** 该类型的模板 id；{@code null} 表示沿用群系/阶段模板（住宅）。 */
    public static String typeTemplateId(BuildingType type) {
        return profileFor(type).templateId();
    }

    /**
     * 本次盖房实际用的模板：类型档有固定模板就用它（市政/餐饮/生活），
     * 住宅（{@code null}）走既有「群系模板优先，否则 tier 默认」的 {@link #templateFor(ResourceKey, int)}。
     * <p>若类型档模板与住宅档模板撞车（tier1 住宅=timber、tier3 住宅=brick），退到该类型的备选模板，
     * 保证同城里不同类型之间外观可辨——不新增模板、不手搓 JSON。</p>
     */
    public static String templateFor(BuildingType type, String fallbackTemplateId) {
        GenerativeProfile p = profileFor(type);
        String tid = p.templateId();
        if (tid == null) {
            return fallbackTemplateId;
        }
        if (fallbackTemplateId != null && tid.equals(fallbackTemplateId)) {
            tid = p.altTemplateId();
        }
        return tid;
    }

    /**
     * 宅基地序号 → 建筑类型（建城路径的唯一事实源，纯函数、可断言）。
     *
     * <p>每座城固定给靠前的几个宅基地派非住宅类型：1=市政(地标)、2/3=餐饮、4/5=生活，其余全是住宅。
     * 首栋宅基地(0)保持住宅群系/阶段模板：云端近景的木料判据要拍第一栋房，
     * 换成市政砖楼会让丛林城的近景木料占比塌掉。前 6 块已含 4 种类型（一眼看出不同户型的最小证据）；
     * tier4 14 块里住宅仍占多数，城的面貌不被奇观建筑占满。</p>
     */
    public static BuildingType buildingTypeForPlot(int index) {
        if (index == 0) {
            return BuildingType.RESIDENTIAL;
        }
        if (index == 1) {
            return BuildingType.CIVIC;
        }
        if (index <= 3) {
            return BuildingType.DINING;
        }
        if (index <= 5) {
            return BuildingType.LIVING;
        }
        return BuildingType.RESIDENTIAL;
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
