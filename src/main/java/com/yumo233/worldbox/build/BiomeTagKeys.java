package com.yumo233.worldbox.build;

import net.minecraft.core.registries.Registries;
import net.minecraft.resources.ResourceLocation;
import net.minecraft.tags.TagKey;
import net.minecraft.world.level.biome.Biome;

/**
 * Item 530：群系标签维度（MC 群系标签，{@code c:} 命名空间）。
 *
 * <p>实测 1.21.1 NeoForge 合并 jar 里群系标签**全部**落在 {@code data/c/tags/worldgen/biome/}，
 * 共 80 个，{@code data/minecraft/tags/worldgen/biome/} 为空。所以运行时统一查 {@code c:} 命名空间：
 * 这既覆盖原版全部维度，也让模组往同名/同类 {@code c:} 标签里加群系时自动纳入分桶，
 * 不用逐个群系适配（郁酱口径）。</p>
 *
 * <p>维度取值（来自锁件 jar 实测，不是凭印象）：</p>
 * <ul>
 * <li>温度：{@link #IS_COLD} / {@link #IS_TEMPERATE} / {@link #IS_HOT}；</li>
 * <li>湿度：{@link #IS_WET} / {@link #IS_DRY}；</li>
 * <li>雪被：{@link #IS_SNOWY}；</li>
 * <li>地形：{@link #IS_MOUNTAIN} / {@link #IS_OCEAN} / {@link #IS_DEEP_OCEAN} / {@link #IS_RIVER} / {@link #IS_BEACH}；</li>
 * <li>植被：{@link #IS_FOREST} / {@link #IS_JUNGLE} / {@link #IS_TAIGA} / {@link #IS_SAVANNA} /
 * {@link #IS_BADLANDS} / {@link #IS_MUSHROOM}；</li>
 * <li>世界：{@link #IS_OVERWORLD} / {@link #IS_NETHER} / {@link #IS_END}。</li>
 * </ul>
 *
 * <p>纯键、不查世界状态；查询动作在 {@link BiomeTagProfile}，本类只提供标签常量。</p>
 */
public final class BiomeTagKeys {

    private BiomeTagKeys() {}

    private static TagKey<Biome> c(String path) {
        return TagKey.create(Registries.BIOME, ResourceLocation.fromNamespaceAndPath("c", path));
    }

    // ---- 温度 ----
    /** 冷：含雪原、冻原、针叶林、寒海等。 */
    public static final TagKey<Biome> IS_COLD = c("is_cold");
    /** 温带：平原、森林、桦林、沼泽等主流气候。 */
    public static final TagKey<Biome> IS_TEMPERATE = c("is_temperate");
    /** 热：丛林、沙漠、草原、恶地等。 */
    public static final TagKey<Biome> IS_HOT = c("is_hot");

    // ---- 湿度 ----
    /** 湿：沼泽、丛林、海滩、洞穴等。 */
    public static final TagKey<Biome> IS_WET = c("is_wet");
    /** 干：沙漠、恶地、草原等。 */
    public static final TagKey<Biome> IS_DRY = c("is_dry");

    // ---- 雪被 ----
    /** 雪：雪原、冰刺、雪坡等。 */
    public static final TagKey<Biome> IS_SNOWY = c("is_snowy");

    // ---- 地形 ----
    /** 山：高山、雪坡、岩石峰等。 */
    public static final TagKey<Biome> IS_MOUNTAIN = c("is_mountain");
    /** 海：含浅海/深海。 */
    public static final TagKey<Biome> IS_OCEAN = c("is_ocean");
    /** 深海。 */
    public static final TagKey<Biome> IS_DEEP_OCEAN = c("is_deep_ocean");
    /** 河。 */
    public static final TagKey<Biome> IS_RIVER = c("is_river");
    /** 海滩。 */
    public static final TagKey<Biome> IS_BEACH = c("is_beach");

    // ---- 植被 ----
    /** 林。 */
    public static final TagKey<Biome> IS_FOREST = c("is_forest");
    /** 丛林。 */
    public static final TagKey<Biome> IS_JUNGLE = c("is_jungle");
    /** 针叶林。 */
    public static final TagKey<Biome> IS_TAIGA = c("is_taiga");
    /** 稀树草原。 */
    public static final TagKey<Biome> IS_SAVANNA = c("is_savanna");
    /** 恶地。 */
    public static final TagKey<Biome> IS_BADLANDS = c("is_badlands");
    /** 蘑菇岛。 */
    public static final TagKey<Biome> IS_MUSHROOM = c("is_mushroom");

    // ---- 世界 ----
    /** 主世界。 */
    public static final TagKey<Biome> IS_OVERWORLD = c("is_overworld");
    /** 下界。 */
    public static final TagKey<Biome> IS_NETHER = c("is_nether");
    /** 末地。 */
    public static final TagKey<Biome> IS_END = c("is_end");
}