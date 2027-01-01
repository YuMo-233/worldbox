package com.yumo233.worldbox.build;

import java.util.List;
import java.util.Map;

import net.minecraft.SharedConstants;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.Bootstrap;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.fml.loading.LoadingModList;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;

class MineBlueprintTest {
    // 存档中的施工进度是格号。固定已有的 54 个位置及其遍历次序。
    private static final List<BlockPos> SAVED_ORDER = List.of(
            p(-2, 1, -1), p(-2, 2, -1), p(-2, 3, -1), p(-2, 1, 1), p(-2, 2, 1), p(-2, 3, 1),
            p(-2, 1, 0), p(-1, 1, 1),
            p(2, 1, -1), p(2, 2, -1), p(2, 3, -1), p(2, 1, 1), p(2, 2, 1), p(2, 3, 1),
            p(2, 1, 0), p(1, 1, 1),
            p(-1, 3, -1), p(0, 3, -1), p(1, 3, -1), p(-1, 3, 1), p(0, 3, 1), p(1, 3, 1),
            p(-2, 3, -2), p(-2, 4, -1), p(-2, 3, 2), p(-2, 4, 1), p(-2, 4, 0), p(-2, 5, 0),
            p(-1, 3, -2), p(-1, 4, -1), p(-1, 3, 2), p(-1, 4, 1), p(-1, 4, 0), p(-1, 5, 0),
            p(0, 3, -2), p(0, 4, -1), p(0, 3, 2), p(0, 4, 1), p(0, 4, 0), p(0, 5, 0),
            p(1, 3, -2), p(1, 4, -1), p(1, 3, 2), p(1, 4, 1), p(1, 4, 0), p(1, 5, 0),
            p(2, 3, -2), p(2, 4, -1), p(2, 3, 2), p(2, 4, 1), p(2, 4, 0), p(2, 5, 0),
            p(-1, 2, -1), p(1, 2, -1));
    private static final List<Direction> ENTRANCES = List.of(
            Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST);

    @BeforeAll
    static void bootstrapBlocks() {
        if (LoadingModList.get() == null) {
            LoadingModList.of(List.of(), List.of(), List.of(), List.of(), Map.of());
        }
        SharedConstants.tryDetectVersion();
        Bootstrap.bootStrap();
    }

    @Test
    void allTurnsPreserveSavedOrderWithoutOverlappingParts() {
        var base = p(71, 64, -23);
        var source = MineBlueprint.blocks(0, 0, 0, 0);
        for (int turn = 0; turn < ENTRANCES.size(); turn++) {
            var entrance = ENTRANCES.get(turn);
            var actual = blueprint(base, turn);
            var expectedOrder = SAVED_ORDER.stream().map(pos -> transform(base, entrance, pos)).toList();
            assertEquals(54, actual.size(), "朝向 " + entrance);
            assertEquals(expectedOrder, List.copyOf(actual.keySet()), "朝向 " + entrance + " 的存档格号");
            assertEquals(source.values().stream().map(BlockState::getBlock).toList(),
                    actual.values().stream().map(BlockState::getBlock).toList(), "旋转后格号对应的材料");
            assertEquals(List.copyOf(actual.entrySet()), List.copyOf(blueprint(base, turn).entrySet()));
            var eave = actual.get(base.relative(entrance, 2).above(3));
            assertEquals(Blocks.SPRUCE_STAIRS, eave.getBlock());
            assertEquals(entrance.getOpposite(), eave.getValue(StairBlock.FACING));
            var beam = actual.get(base.relative(entrance).above(3));
            assertEquals(entrance.getClockWise().getAxis(), beam.getValue(RotatedPillarBlock.AXIS));
        }
    }

    @Test
    void eachEntranceHasAContinuousTwoBlockHighPassage() {
        var base = p(71, 64, -23);
        for (int turn = 0; turn < ENTRANCES.size(); turn++) {
            var entrance = ENTRANCES.get(turn);
            var actual = blueprint(base, turn);
            for (int step = -3; step <= 3; step++) {
                var ground = base.relative(entrance, step);
                assertFalse(actual.containsKey(ground.above()), "入口脚位被堵住 " + ground.above());
                assertFalse(actual.containsKey(ground.above(2)), "入口头部被堵住 " + ground.above(2));
            }
        }
    }

    private static Map<BlockPos, BlockState> blueprint(BlockPos base, int turn) {
        return MineBlueprint.blocks(base.getX(), base.getY(), base.getZ(), turn);
    }

    private static BlockPos transform(BlockPos base, Direction entrance, BlockPos local) {
        return base.relative(entrance, -local.getZ())
                .relative(entrance.getClockWise(), local.getX()).above(local.getY());
    }

    private static BlockPos p(int x, int y, int z) {
        return new BlockPos(x, y, z);
    }
}
