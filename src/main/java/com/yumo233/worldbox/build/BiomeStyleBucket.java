package com.yumo233.worldbox.build;

import java.util.Set;

/**
 * Item 530：群系风格桶。郁酱口径「群系是外层维度，阶段(tier)是群系内部的变体」。
 *
 * <p>每个桶由一组群系标签命中（{@link #classify} 按优先级取第一个命中的桶），描述该群系的
 * <b>建筑风格</b>：材料语汇、屋顶形式。阶段(tier)只改规模（户型 seed 池 + 宅基地），不改桶选定的
 * 风格——所以同一群系升多少级还是那个群系的风格，只是规模变。
 *
 * <p><b>模板钉定口径（不手搓新模板）</b>：现有模板族里真正具群系区分度的只有三个——
 * birch（森林/528）、jungle（丛林/528）、sand（干旱/沙漠）。所以只有 FOREST/JUNGLE/
 * DESERT/SAVANNA/BADLANDS 这几个桶钉定模板；其余桶（雪原/山地/平原/沼泽/海洋等）
 * templateFor 返回 null，回退 {@code ArchigenxHouses.defaultTemplateId(tier)} 的 tier 默认模板，
 * 规模仍由 tier 的户型 seed 池决定。要做更多群系专属风格，需新增模板资产（另开工单，不手搓）。
 */
public enum BiomeStyleBucket {

    // 优先级从上到下，第一个命中的桶生效。templateId 为 null 表示走 tier 默认模板。
    OCEAN("洋流海岸", null, "coastal_plank", "hip"),
    BEACH("海滩", null, "coastal_sand", "flat"),
    RIVER("河岸", null, "riverwood", "gable"),
    SNOWY("寒带雪原", null, "cold_wood", "gable"),
    COLD("寒带", null, "cold_wood", "gable"),
    TAIGA("针叶林", null, "conifer", "gable"),
    JUNGLE("丛林", BiomeHouseStyle.JUNGLE, "jungle_wood", "hip"),
    FOREST("森林", BiomeHouseStyle.BIRCH, "birch_wood", "hip"),
    SAVANNA("稀树草原", "sand", "dry_wood", "flat"),
    BADLANDS("劣地", "sand", "arid_clay", "flat"),
    DESERT("沙漠", "sand", "arid_sand", "flat"),
    MOUNTAIN("山地", null, "stone", "steep"),
    HILL("丘陵", null, "stone", "steep"),
    SWAMP("沼泽", null, "wet_wood", "gable"),
    MUSHROOM("菌沼", null, "fungal", "hip"),
    PLAINS("平原", null, "temperate", "gable"),
    TEMPERATE("温带", null, "temperate", "gable"),
    DEFAULT("兜底", null, "mixed", "gable");

    private final String displayName;
    private final String templateId;
    private final String materialFamily;
    private final String roofForm;

    BiomeStyleBucket(String displayName, String templateId, String materialFamily, String roofForm) {
        this.displayName = displayName;
        this.templateId = templateId;
        this.materialFamily = materialFamily;
        this.roofForm = roofForm;
    }

    /** 稳定短 id（小写枚举名），日志/门禁用。 */
    public String id() {
        return name().toLowerCase(java.util.Locale.ROOT);
    }

    public String displayName() {
        return displayName;
    }

    /** 该桶钉定的模板 id；null 表示走 tier 默认模板。 */
    public String templateId() {
        return templateId;
    }

    /** 该桶在指定 tier 下实际使用的模板 id（null → 调用方回退 tier 默认）。 */
    public String templateFor(int tier) {
        return templateId;
    }

    public String materialFamily() {
        return materialFamily;
    }

    public String roofForm() {
        return roofForm;
    }

    /** 标签组合 → 桶。按枚举声明顺序（优先级）取第一个命中的桶；全不命中走 DEFAULT。 */
    public static BiomeStyleBucket classify(Set<BiomeTagProfile.Tag> tags) {
        if (tags == null || tags.isEmpty()) {
            return DEFAULT;
        }
        for (BiomeStyleBucket bucket : values()) {
            if (matches(bucket, tags)) {
                return bucket;
            }
        }
        return DEFAULT;
    }

    private static boolean matches(BiomeStyleBucket bucket, Set<BiomeTagProfile.Tag> tags) {
        return switch (bucket) {
            case OCEAN -> tags.contains(BiomeTagProfile.Tag.OCEAN) || tags.contains(BiomeTagProfile.Tag.DEEP_OCEAN);
            case BEACH -> tags.contains(BiomeTagProfile.Tag.BEACH) || tags.contains(BiomeTagProfile.Tag.SHALLOW_OCEAN);
            case RIVER -> tags.contains(BiomeTagProfile.Tag.RIVER);
            case SNOWY -> tags.contains(BiomeTagProfile.Tag.SNOWY);
            case COLD -> tags.contains(BiomeTagProfile.Tag.COLD);
            case TAIGA -> tags.contains(BiomeTagProfile.Tag.TAIGA);
            case JUNGLE -> tags.contains(BiomeTagProfile.Tag.JUNGLE);
            case FOREST -> tags.contains(BiomeTagProfile.Tag.FOREST);
            case SAVANNA -> tags.contains(BiomeTagProfile.Tag.SAVANNA);
            case BADLANDS -> tags.contains(BiomeTagProfile.Tag.BADLANDS);
            case DESERT -> tags.contains(BiomeTagProfile.Tag.DESERT) || tags.contains(BiomeTagProfile.Tag.SANDY);
            case MOUNTAIN -> tags.contains(BiomeTagProfile.Tag.MOUNTAIN);
            case HILL -> tags.contains(BiomeTagProfile.Tag.HILL);
            case SWAMP -> tags.contains(BiomeTagProfile.Tag.SWAMP);
            case MUSHROOM -> tags.contains(BiomeTagProfile.Tag.MUSHROOM);
            case PLAINS -> tags.contains(BiomeTagProfile.Tag.PLAINS);
            case TEMPERATE -> tags.contains(BiomeTagProfile.Tag.TEMPERATE);
            case DEFAULT -> false;
        };
    }
}