package com.yumo233.worldbox.build;

import net.minecraft.core.QuartPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.biome.Biomes;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SlabBlock;
import net.minecraft.world.level.block.state.BlockState;

import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

/** 一栋住宅只取一次原始群系。禁止在推理线程访问维度。 */
public enum HouseFinish {
    WARM, FOREST, DRY;

    static HouseFinish of(SandboxBoardTerrain.Biome biome) {
        return switch (biome) {
            case FOREST, TAIGA -> FOREST;
            case DESERT, SAVANNA -> DRY;
            case PLAINS, MEADOW, RIVER -> WARM;
        };
    }

    static HouseFinish sample(ServerLevel level, int x, int top, int z) {
        var chunks = level.getChunkSource();
        var gen = chunks.getGenerator();
        int qx = QuartPos.fromBlock(x), qz = QuartPos.fromBlock(z);
        if (gen instanceof SandboxChunkGenerator board && board.boardTerrain() != null) {
            return of(board.boardTerrain().biomeAtQuart(qx, qz));
        }
        var sampler = SandboxChunkGenerator.randomStateFor(level, chunks.randomState()).sampler();
        var biome = gen.getBiomeSource().getNoiseBiome(qx, QuartPos.fromBlock(top), qz, sampler);
        if (biome.is(Biomes.FOREST) || biome.is(Biomes.TAIGA)) return FOREST;
        if (biome.is(Biomes.DESERT) || biome.is(Biomes.SAVANNA)) return DRY;
        return WARM;
    }

    BlockState apply(BlockState source, int tier, boolean roof) {
        Block block = source.getBlock();
        // M5 不接受半砖。自动脊盖单独收成实脊，山墙、坡阶和倒檐不走此分支。
        if (roof && block instanceof SlabBlock) {
            return CityMaterial.of(tier).roofFull();
        }
        if (tier == 1 && source.is(Blocks.STRIPPED_OAK_LOG)) {
            block = switch (this) {
                case FOREST -> Blocks.OAK_LOG;
                case DRY -> Blocks.BONE_BLOCK;
                case WARM -> block;
            };
        } else if (this == FOREST) {
            if (source.is(Blocks.STRIPPED_OAK_LOG) || source.is(Blocks.QUARTZ_PILLAR)) block = Blocks.OAK_LOG;
            if (source.is(Blocks.WHITE_WOOL)) block = Blocks.OAK_PLANKS;
            if (tier == 3 && source.is(Blocks.CHISELED_STONE_BRICKS)) block = Blocks.OAK_LOG;
            if (source.is(Blocks.SMOOTH_STONE)) block = Blocks.STONE_BRICKS;
        } else if (this == DRY) {
            if (tier == 2 && source.is(Blocks.OAK_LOG)) block = Blocks.STRIPPED_OAK_LOG;
            if (tier >= 3 && source.is(Blocks.STONE_BRICKS)) block = Blocks.SMOOTH_STONE;
            if (roof && source.is(Blocks.STONE_BRICK_STAIRS)) block = Blocks.OAK_STAIRS;
        }
        return block == source.getBlock() ? source : block.withPropertiesOf(source);
    }
}
