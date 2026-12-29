package com.yumo233.worldbox.worldgen;

import java.util.Map;
import java.util.stream.Stream;

import com.mojang.serialization.Codec;
import com.mojang.serialization.MapCodec;
import com.mojang.serialization.codecs.RecordCodecBuilder;

import com.yumo233.worldbox.sandbox.SandboxParams;
import net.minecraft.core.Holder;
import net.minecraft.core.HolderGetter;
import net.minecraft.core.registries.Registries;
import net.minecraft.resources.RegistryOps;
import net.minecraft.resources.ResourceKey;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.BiomeSource;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.biome.Climate;

/** 把棋盘群系映射成真正写入原版区块调色板的注册表群系。 */
final class SandboxBoardBiomeSource extends BiomeSource {
    static final MapCodec<SandboxBoardBiomeSource> CODEC = RecordCodecBuilder.mapCodec(instance -> instance.group(
            Codec.LONG.fieldOf("seed").forGetter(source -> source.terrain.seed()),
            Codec.intRange(SandboxParams.MIN_SIZE, SandboxParams.MAX_SIZE).fieldOf("size")
                    .forGetter(source -> source.terrain.size()),
            RegistryOps.retrieveGetter(Registries.BIOME)
    ).apply(instance, (seed, size, biomes) -> new SandboxBoardBiomeSource(new SandboxBoardTerrain(seed, size), biomes)));

    private static final Map<SandboxBoardTerrain.Biome, ResourceKey<Biome>> KEYS = Map.of(
            SandboxBoardTerrain.Biome.PLAINS, Biomes.PLAINS,
            SandboxBoardTerrain.Biome.FOREST, Biomes.FOREST,
            SandboxBoardTerrain.Biome.DESERT, Biomes.DESERT,
            SandboxBoardTerrain.Biome.TAIGA, Biomes.TAIGA,
            SandboxBoardTerrain.Biome.SAVANNA, Biomes.SAVANNA,
            SandboxBoardTerrain.Biome.MEADOW, Biomes.MEADOW,
            SandboxBoardTerrain.Biome.RIVER, Biomes.RIVER);

    private final SandboxBoardTerrain terrain;
    private final Map<SandboxBoardTerrain.Biome, Holder<Biome>> biomes;

    SandboxBoardBiomeSource(SandboxBoardTerrain terrain, HolderGetter<Biome> registry) {
        this.terrain = terrain;
        var resolved = new java.util.EnumMap<SandboxBoardTerrain.Biome, Holder<Biome>>(SandboxBoardTerrain.Biome.class);
        KEYS.forEach((kind, key) -> resolved.put(kind, registry.getOrThrow(key)));
        this.biomes = Map.copyOf(resolved);
    }

    SandboxBoardTerrain terrain() {
        return terrain;
    }

    @Override
    protected MapCodec<SandboxBoardBiomeSource> codec() {
        return CODEC;
    }

    @Override
    protected Stream<Holder<Biome>> collectPossibleBiomes() {
        return Stream.of(SandboxBoardTerrain.Biome.values()).map(biomes::get);
    }

    @Override
    public Holder<Biome> getNoiseBiome(int quartX, int quartY, int quartZ, Climate.Sampler sampler) {
        return biomeAtQuart(quartX, quartZ);
    }

    Holder<Biome> biomeAtQuart(int quartX, int quartZ) {
        return biomes.get(terrain.biomeAtQuart(quartX, quartZ));
    }
}
