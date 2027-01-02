package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.BlockGetter;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.entity.BlockEntity;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.material.FluidState;
import net.neoforged.fml.loading.LoadingModList;

class FishingShoreTest {
    private static final BlockPos SHALLOWS = new BlockPos(20, 64, 20);
    private static final BlockPos BANK = SHALLOWS.west().above();
    private static final BlockPos POOL = SHALLOWS.east();

    @BeforeAll
    static void loadBlocks() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void permitsAOneBlockStepIntoShallowsBesideDeepWater() {
        var terrain = shore();
        terrain.put(POOL.below(), Blocks.WATER);
        assertTrue(valid(terrain));
        assertFalse(FishingShore.valid(terrain, BANK.above(), SHALLOWS, pos -> true));
        assertFalse(FishingShore.valid(terrain, BANK.south(), SHALLOWS, pos -> true));
    }

    @Test
    void rejectsDeepWaterAndWaterloggedCollision() {
        var terrain = shore();
        terrain.put(SHALLOWS.below(), Blocks.WATER);
        assertFalse(valid(terrain));
        terrain.put(SHALLOWS.below(), Blocks.STONE);
        terrain.put(SHALLOWS.above(), Blocks.WATER);
        assertFalse(valid(terrain));
        terrain.put(SHALLOWS.above(), Blocks.AIR);
        terrain.blocks.put(SHALLOWS, Blocks.OAK_STAIRS.defaultBlockState().setValue(BlockStateProperties.WATERLOGGED, true));
        assertFalse(valid(terrain));
    }

    @Test
    void rejectsLoneWaterAndWaterOutsideAllowedBoundary() {
        var terrain = shore();
        assertFalse(FishingShore.valid(terrain, BANK, SHALLOWS, pos -> !pos.equals(POOL)));
        terrain.put(POOL, Blocks.AIR);
        terrain.put(POOL.south(), Blocks.WATER);
        assertFalse(valid(terrain));
    }

    @Test
    void rejectsAnOverhangThatBlocksTheStepBackToBank() {
        var terrain = shore();
        terrain.put(SHALLOWS.above(2), Blocks.STONE);
        assertFalse(valid(terrain));
        terrain.put(SHALLOWS.above(2), Blocks.AIR);
        terrain.put(BANK, Blocks.STONE);
        assertFalse(valid(terrain));
    }

    private static boolean valid(TestTerrain terrain) {
        return FishingShore.valid(terrain, BANK, SHALLOWS, pos -> true);
    }

    private static TestTerrain shore() {
        var terrain = new TestTerrain();
        terrain.put(BANK.below(), Blocks.STONE);
        terrain.put(SHALLOWS.below(), Blocks.STONE);
        terrain.put(SHALLOWS, Blocks.WATER);
        terrain.put(POOL, Blocks.WATER);
        return terrain;
    }

    private static final class TestTerrain implements BlockGetter {
        private final Map<BlockPos, BlockState> blocks = new HashMap<>();

        void put(BlockPos pos, Block block) { blocks.put(pos, block.defaultBlockState()); }
        @Override public BlockState getBlockState(BlockPos pos) { return blocks.getOrDefault(pos, Blocks.AIR.defaultBlockState()); }
        @Override public BlockEntity getBlockEntity(BlockPos pos) { return null; }
        @Override public FluidState getFluidState(BlockPos pos) { return getBlockState(pos).getFluidState(); }
        @Override public int getHeight() { return 384; }
        @Override public int getMinBuildHeight() { return -64; }
    }
}
