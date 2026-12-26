package com.yumo233.worldbox.build;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

/**
 * Item 687：群系 → 房屋模板 / 木料族的映射（全群系覆盖）。
 *
 * <p><b>郁酱口径（Item 687 原话）</b>：「所有群系都要有专属模板/风格，不许回落 tier 默认凑数」。
 * 本类把世界能生成的每个群系都映射到 worldbox 侧的专属模板 id；群系组（group）是烘焙库的
 * 外层维度（见 {@link BlueprintSeeds#seedFull}），组 id 与模板 id 一一对应（default 组除外，
 * 它对应 tier 默认模板 timber/default/brick/azalea 随 tier 换）。</p>
 *
 * <p>模板 id 同时是木料族开关：{@link #overridesWood(String)} 为 true 时
 * {@link CityMaterial#paletteForHouse(String, int)} 会把房屋调色板的木料族覆盖成本群系木种。</p>
 */
public final class BiomeHouseStyle {

    /** 白桦林群系专属模板 id（birch.json）。 */
    public static final String BIRCH = "birch";
    /** 丛林群系专属模板 id（jungle.json）。 */
    public static final String JUNGLE = "jungle";
    /** 平原群系专属模板 id（plains.json，Item 687 新增）。 */
    public static final String PLAINS = "plains";
    /** 森林群系专属模板 id（forest.json，Item 687 新增）。 */
    public static final String FOREST = "forest";
    /** 沙漠群系专属模板 id（desert.json，Item 687 新增）。 */
    public static final String DESERT = "desert";
    /** 针叶林群系专属模板 id（taiga.json，Item 687 新增）。 */
    public static final String TAIGA = "taiga";
    /** 雪原群系专属模板 id（snowy.json，Item 687 新增）。 */
    public static final String SNOWY = "snowy";
    /** 沼泽群系专属模板 id（swamp.json，Item 687 新增）。 */
    public static final String SWAMP = "swamp";
    /** 樱花林群系专属模板 id（cherry.json，Item 687 新增）。 */
    public static final String CHERRY = "cherry";
    /** 恶地群系专属模板 id（badlands.json，Item 687 新增）。 */
    public static final String BADLANDS = "badlands";
    /** 原始森林（巨树）群系专属模板 id（oldgrowth.json，Item 687 新增）。 */
    public static final String OLDGROWTH = "oldgrowth";
    /** 蘑菇岛群系专属模板 id（mushroom.json，Item 687 新增）。 */
    public static final String MUSHROOM = "mushroom";

    /** Item 687：海滩/沙滩（与 tier 调色板共用，风格差异由模板材料体现）。 */
    public static final String BEACH = "beach";
    /** Item 687：河流（风格差异由模板材料体现）。 */
    public static final String RIVER = "river";

    private BiomeHouseStyle() {}

    /**
     * 群系 → 专属模板 id；无专属模板的群系返回 {@code null}（走 tier 默认模板）。
     *
     * <p>纯函数、不碰世界状态，GameTest 可直接断言映射表。</p>
     */
    public static String templateFor(Holder<Biome> biome) {
        return biome == null ? null : templateFor(biome.unwrapKey().orElse(null));
    }

    /**
     * 群系 key → 专属模板 id。与 {@link #templateFor(Holder)} 共用同一张映射表，方便不持有世界状态的地方
     * （GameTest、命令）直接用 {@link Biomes} 常量断言。
     */
    public static String templateFor(ResourceKey<Biome> biomeKey) {
        if (biomeKey == null) {
            return null;
        }
        if (Biomes.BIRCH_FOREST.equals(biomeKey) || Biomes.OLD_GROWTH_BIRCH_FOREST.equals(biomeKey)) {
            return BIRCH;
        }
        if (Biomes.JUNGLE.equals(biomeKey) || Biomes.SPARSE_JUNGLE.equals(biomeKey)
                || Biomes.BAMBOO_JUNGLE.equals(biomeKey)) {
            return JUNGLE;
        }
        if (Biomes.PLAINS.equals(biomeKey) || Biomes.SUNFLOWER_PLAINS.equals(biomeKey)
                || Biomes.MEADOW.equals(biomeKey)) {
            return PLAINS;
        }
        if (Biomes.FOREST.equals(biomeKey) || Biomes.FLOWER_FOREST.equals(biomeKey)) {
            return FOREST;
        }
        if (Biomes.DESERT.equals(biomeKey)) {
            return DESERT;
        }
        if (Biomes.TAIGA.equals(biomeKey) || Biomes.OLD_GROWTH_PINE_TAIGA.equals(biomeKey)
                || Biomes.OLD_GROWTH_SPRUCE_TAIGA.equals(biomeKey)
                || Biomes.SNOWY_TAIGA.equals(biomeKey)) {
            return TAIGA;
        }
        if (Biomes.SNOWY_PLAINS.equals(biomeKey) || Biomes.ICE_SPIKES.equals(biomeKey)
                || Biomes.SNOWY_SLOPES.equals(biomeKey) || Biomes.SNOWY_BEACH.equals(biomeKey)
                || Biomes.FROZEN_PEAKS.equals(biomeKey) || Biomes.JAGGED_PEAKS.equals(biomeKey)
                || Biomes.STONY_PEAKS.equals(biomeKey) || Biomes.GROVE.equals(biomeKey)
                || Biomes.FROZEN_RIVER.equals(biomeKey)) {
            return SNOWY;
        }
        if (Biomes.SWAMP.equals(biomeKey) || Biomes.MANGROVE_SWAMP.equals(biomeKey)) {
            return SWAMP;
        }
        if (Biomes.CHERRY_GROVE.equals(biomeKey)) {
            return CHERRY;
        }
        if (Biomes.BADLANDS.equals(biomeKey) || Biomes.ERODED_BADLANDS.equals(biomeKey)
                || Biomes.WOODED_BADLANDS.equals(biomeKey) || Biomes.SAVANNA.equals(biomeKey)
                || Biomes.SAVANNA_PLATEAU.equals(biomeKey) || Biomes.WINDSWEPT_SAVANNA.equals(biomeKey)) {
            return BADLANDS;
        }
        if (Biomes.MUSHROOM_FIELDS.equals(biomeKey)) {
            return MUSHROOM;
        }
        if (Biomes.BEACH.equals(biomeKey)) {
            return BEACH;
        }
        if (Biomes.RIVER.equals(biomeKey)) {
            return RIVER;
        }
        return null;
    }

    /** 模板 id 是否需要覆盖木料族（群系专属模板才需要）。 */
    public static boolean overridesWood(String templateId) {
        return BIRCH.equals(templateId) || JUNGLE.equals(templateId) || PLAINS.equals(templateId)
                || FOREST.equals(templateId) || DESERT.equals(templateId) || TAIGA.equals(templateId)
                || SNOWY.equals(templateId) || SWAMP.equals(templateId) || CHERRY.equals(templateId)
                || BADLANDS.equals(templateId) || OLDGROWTH.equals(templateId) || MUSHROOM.equals(templateId)
                || BEACH.equals(templateId) || RIVER.equals(templateId);
    }

    /**
     * Item 687：模板 id → 烘焙群系组 id（{@link BlueprintSeeds#seedFull} 的第一维）。
     * default 组固定为 0（连续性：group=0 住宅 seed 与旧公式逐位一致），群系专属组从 1 开始；
     * tier 默认模板（timber/default/brick/azalea/sand 及 null）都归 default 组 0。
     * 组号必须与 {@link BlueprintSeeds#GROUP_COUNT} 一致，全矩阵烘焙与运行时两侧共用本映射。
     */
    public static int groupForTemplate(String templateId) {
        if (BIRCH.equals(templateId)) {
            return 1;
        }
        if (JUNGLE.equals(templateId)) {
            return 2;
        }
        if (PLAINS.equals(templateId)) {
            return 3;
        }
        if (FOREST.equals(templateId)) {
            return 4;
        }
        if (DESERT.equals(templateId)) {
            return 5;
        }
        if (TAIGA.equals(templateId)) {
            return 6;
        }
        if (SNOWY.equals(templateId)) {
            return 7;
        }
        if (SWAMP.equals(templateId)) {
            return 8;
        }
        if (CHERRY.equals(templateId)) {
            return 9;
        }
        if (BADLANDS.equals(templateId)) {
            return 10;
        }
        if (OLDGROWTH.equals(templateId)) {
            return 11;
        }
        if (MUSHROOM.equals(templateId)) {
            return 12;
        }
        if (BEACH.equals(templateId)) {
            return 13;
        }
        if (RIVER.equals(templateId)) {
            return 14;
        }
        return 0;
    }
}
