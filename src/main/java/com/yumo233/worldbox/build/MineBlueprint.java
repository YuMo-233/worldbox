package com.yumo233.worldbox.build;

import java.util.Collections;
import java.util.LinkedHashMap;
import java.util.Map;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.RotatedPillarBlock;
import net.minecraft.world.level.block.StairBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.BlockStateProperties;
import net.minecraft.world.level.block.Rotation;

/** 矿脉旁的装运棚。施工顺序也是旧档续建的格号，新增部件需兼容已付工序。 */
public final class MineBlueprint {
    private MineBlueprint() {}

    public static Map<BlockPos, BlockState> blocks(int baseX, int baseY, int baseZ, int turn) {
        var result = new LinkedHashMap<BlockPos, BlockState>();
        var rotation = switch (turn) {
            case 0 -> Rotation.NONE;
            case 1 -> Rotation.CLOCKWISE_90;
            case 2 -> Rotation.CLOCKWISE_180;
            case 3 -> Rotation.COUNTERCLOCKWISE_90;
            default -> throw new IllegalArgumentException("矿棚朝向无效");
        };
        class Frame {
            void put(int x, int y, int z, BlockState state) {
                var pos = new BlockPos(x, y, z).rotate(rotation).offset(baseX, baseY, baseZ);
                if (result.putIfAbsent(pos, state.rotate(rotation)) != null) throw new IllegalStateException("矿棚构件重叠");
            }
        }
        var frame = new Frame();
        var post = Blocks.STRIPPED_DARK_OAK_LOG.defaultBlockState();
        var beam = post.setValue(RotatedPillarBlock.AXIS, Direction.Axis.X);
        for (int side : new int[]{-1, 1}) {
            for (int z : new int[]{-1, 1}) {
                frame.put(side * 2, 1, z, Blocks.COBBLESTONE.defaultBlockState());
                frame.put(side * 2, 2, z, post);
                frame.put(side * 2, 3, z, post);
            }
            // 低矮卸货台分置两侧，中间保留沿中线贯通的净通道。
            frame.put(side * 2, 1, 0, Blocks.SPRUCE_SLAB.defaultBlockState());
            frame.put(side, 1, 1, Blocks.SPRUCE_PLANKS.defaultBlockState());
        }
        for (int z : new int[]{-1, 1}) {
            for (int x = -1; x <= 1; x++) frame.put(x, 3, z, beam);
        }
        for (int x = -2; x <= 2; x++) {
            for (int end : new int[]{-1, 1}) {
                frame.put(x, 3, 2 * end, Blocks.SPRUCE_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING, end < 0 ? Direction.SOUTH : Direction.NORTH));
                frame.put(x, 4, end, Blocks.DARK_OAK_STAIRS.defaultBlockState()
                        .setValue(StairBlock.FACING, end < 0 ? Direction.SOUTH : Direction.NORTH));
            }
            frame.put(x, 4, 0, Blocks.DARK_OAK_PLANKS.defaultBlockState());
            frame.put(x, 5, 0, Blocks.SPRUCE_SLAB.defaultBlockState());
        }
        frame.put(-1, 2, -1, Blocks.LANTERN.defaultBlockState().setValue(BlockStateProperties.HANGING, true));
        frame.put(1, 2, -1, Blocks.CHAIN.defaultBlockState());
        return Collections.unmodifiableMap(result);
    }
}
