package com.yumo233.worldbox.worldgen;

import com.mojang.serialization.Lifecycle;
import net.minecraft.SharedConstants;
import net.minecraft.core.MappedRegistry;
import net.minecraft.core.RegistrationInfo;
import net.minecraft.core.registries.Registries;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.LevelHeightAccessor;
import net.minecraft.world.level.biome.Biome;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.chunk.ProtoChunk;
import net.minecraft.world.level.chunk.UpgradeData;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.data.registries.VanillaRegistries;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class TerrainFillTest {
    @Test void matchesVanillaColumnsAcrossSections() {
        if (net.neoforged.fml.loading.LoadingModList.get() == null) {
            net.neoforged.fml.loading.LoadingModList.of(java.util.List.of(), java.util.List.of(),
                    java.util.List.of(), java.util.List.of(), java.util.Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
        var biomes = new MappedRegistry<Biome>(Registries.BIOME, Lifecycle.stable());
        biomes.register(Biomes.PLAINS, VanillaRegistries.createLookup()
                .lookupOrThrow(Registries.BIOME).getOrThrow(Biomes.PLAINS).value(), RegistrationInfo.BUILT_IN);
        var pos = new ChunkPos(-2, 3);
        var height = LevelHeightAccessor.create(-64, 384);
        var expected = new ProtoChunk(pos, UpgradeData.EMPTY, height, biomes, null);
        var actual = new ProtoChunk(pos, UpgradeData.EMPTY, height, biomes, null);
        expected.setPersistedStatus(ChunkStatus.BIOMES);
        actual.setPersistedStatus(ChunkStatus.BIOMES);
        var cursor = new BlockPos.MutableBlockPos();
        try (var fill = new SandboxChunkGenerator.TerrainFill(actual)) {
            for (int x = -32; x < -16; x++) for (int z = 48; z < 64; z++) {
                int top = x == -32 ? -64 : z + (x & 15);
                for (int y = -64; y <= Math.max(65, top); y++) {
                    var state = (y == -64 ? Blocks.BEDROCK : y <= top ? Blocks.STONE : Blocks.WATER).defaultBlockState();
                    expected.setBlockState(cursor.set(x, y, z), state, false);
                    fill.put(x, y, z, state);
                }
            }
        }
        for (int x = -32; x < -16; x++) for (int z = 48; z < 64; z++) {
            for (int y = -64; y <= 80; y++) {
                assertSame(expected.getBlockState(cursor.set(x, y, z)), actual.getBlockState(cursor));
            }
            for (var type : ChunkStatus.BIOMES.heightmapsAfter()) {
                assertTrue(actual.hasPrimedHeightmap(type));
                assertEquals(expected.getHeight(type, x, z), actual.getHeight(type, x, z));
            }
        }
    }
}
