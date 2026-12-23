package com.yumo233.worldbox.build;

import net.minecraft.core.Holder;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;

/**
 * Item 528：群系 → 房屋模板 / 木料族的映射。
 *
 * <p>郁酱原话：「材料和群系挂钩：白桦林用白桦木、丛林用丛林木」。本类把群系（沙盒世界能采到的
 * birch_forest / old_growth_birch_forest / jungle / sparse_jungle / bamboo_jungle）映射到 worldbox 侧新增
 * 的专属模板 id（{@link #BIRCH} / {@link #JUNGLE}，见 docs/archigenx-template-schema.md 与
 * docs/reports/item-528-archigenx-research.md）；其余群系返回 {@code null}，调用方走 tier 默认模板。</p>
 *
 * <p>模板 id 同时是木料族开关：{@link #overridesWood(String)} 为 true 时
 * {@link CityMaterial#paletteForHouse(String, int)} 会把房屋调色板的木料族覆盖成本群系木种。</p>
 */
public final class BiomeHouseStyle {

    /** 白桦林群系专属模板 id（birch.json）。 */
    public static final String BIRCH = "birch";

    /** 丛林群系专属模板 id（jungle.json）。 */
    public static final String JUNGLE = "jungle";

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
        return null;
    }

    /** 模板 id 是否需要覆盖木料族（群系专属模板才需要）。 */
    public static boolean overridesWood(String templateId) {
        return BIRCH.equals(templateId) || JUNGLE.equals(templateId);
    }
}
