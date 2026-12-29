package com.yumo233.worldbox.worldgen;

import java.util.HashSet;
import java.util.List;
import java.util.Set;
import java.util.TreeSet;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderSet;
import net.minecraft.world.level.WorldGenLevel;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.FeatureSorter;
import net.minecraft.world.level.chunk.ChunkAccess;
import net.minecraft.world.level.levelgen.GenerationStep;
import net.minecraft.world.level.levelgen.LegacyRandomSource;
import net.minecraft.world.level.levelgen.WorldgenRandom;
import net.minecraft.world.level.levelgen.placement.PlacedFeature;
import net.neoforged.neoforge.common.util.Lazy;

/** 棋盘已经定好水域和地表，只运行原版矿物、草木两步。 */
final class SandboxBoardDecoration {
    private static final List<GenerationStep.Decoration> STEPS = List.of(
            GenerationStep.Decoration.UNDERGROUND_ORES, GenerationStep.Decoration.VEGETAL_DECORATION);

    private final SandboxBoardBiomeSource source;
    private final Lazy<List<FeatureSorter.StepFeatureData>> features;

    SandboxBoardDecoration(SandboxBoardBiomeSource source) {
        this.source = source;
        features = Lazy.of(() -> FeatureSorter.buildFeaturesPerStep(source.collectPossibleBiomes().toList(),
                biome -> biome.value().getGenerationSettings().features(), true));
    }

    void apply(WorldGenLevel level, ChunkAccess chunk, SandboxChunkGenerator generator) {
        int quartX = chunk.getPos().x * 4;
        int quartZ = chunk.getPos().z * 4;
        Set<Holder<Biome>> nearby = new HashSet<>();
        // BiomeManager 会偏移边缘的群系采样，取区块内外各一格 quart。
        for (int z = quartZ - 1; z <= quartZ + 4; z++) {
            for (int x = quartX - 1; x <= quartX + 4; x++) {
                nearby.add(source.biomeAtQuart(x, z));
            }
        }
        BlockPos origin = new BlockPos(chunk.getPos().getMinBlockX(), level.getMinBuildHeight(), chunk.getPos().getMinBlockZ());
        WorldgenRandom random = new WorldgenRandom(new LegacyRandomSource(0L));
        long decorationSeed = random.setDecorationSeed(level.getSeed(), origin.getX(), origin.getZ());
        List<FeatureSorter.StepFeatureData> sorted = features.get();
        try {
            for (var step : STEPS) {
                int ordinal = step.ordinal();
                if (ordinal >= sorted.size()) {
                    continue;
                }
                FeatureSorter.StepFeatureData data = sorted.get(ordinal);
                Set<Integer> indices = new TreeSet<>();
                for (Holder<Biome> biome : nearby) {
                    List<HolderSet<PlacedFeature>> placed = generator.getBiomeGenerationSettings(biome).features();
                    if (ordinal < placed.size()) {
                        for (Holder<PlacedFeature> feature : placed.get(ordinal)) {
                            indices.add(data.indexMapping().applyAsInt(feature.value()));
                        }
                    }
                }
                for (int index : indices) {
                    PlacedFeature feature = data.features().get(index);
                    random.setFeatureSeed(decorationSeed, index, ordinal);
                    level.setCurrentlyGenerating(feature::toString);
                    feature.placeWithBiomeCheck(level, generator, random, origin);
                }
            }
        } finally {
            level.setCurrentlyGenerating(null);
        }
    }

    void invalidate() {
        features.invalidate();
    }
}
