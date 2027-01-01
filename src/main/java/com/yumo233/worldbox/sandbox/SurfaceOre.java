package com.yumo233.worldbox.sandbox;

import net.minecraft.core.BlockPos;
import net.minecraft.tags.BlockTags;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** 棋盘上最高非空气方块可识别的矿石。 */
public enum SurfaceOre {
    COAL, IRON, DIAMOND, COPPER, GOLD, LAPIS, REDSTONE, EMERALD;

    public record Site(int x, int y, int z, SurfaceOre ore) {}

    public static int topY(LevelChunk chunk, int x, int z) {
        return chunk.getHeight(Heightmap.Types.WORLD_SURFACE, x & 15, z & 15);
    }

    /** 直接读地表，普通方块和水盖住的矿石都不计。 */
    public static SurfaceOre at(LevelChunk chunk, int x, int y, int z, BlockPos.MutableBlockPos cursor) {
        if (y < chunk.getMinBuildHeight()) return null;
        return fromBlock(chunk.getBlockState(cursor.set(x, y, z)));
    }

    private static SurfaceOre fromBlock(BlockState block) {
        if (block.is(BlockTags.COAL_ORES)) return COAL;
        if (block.is(BlockTags.IRON_ORES)) return IRON;
        if (block.is(BlockTags.DIAMOND_ORES)) return DIAMOND;
        if (block.is(BlockTags.COPPER_ORES)) return COPPER;
        if (block.is(BlockTags.GOLD_ORES)) return GOLD;
        if (block.is(BlockTags.LAPIS_ORES)) return LAPIS;
        if (block.is(BlockTags.REDSTONE_ORES)) return REDSTONE;
        if (block.is(BlockTags.EMERALD_ORES)) return EMERALD;
        return null;
    }
}
