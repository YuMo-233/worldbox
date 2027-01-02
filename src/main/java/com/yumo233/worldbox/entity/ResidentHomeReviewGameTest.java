package com.yumo233.worldbox.entity;

import java.util.HashMap;

import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;
import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_family")
@PrefixGameTestTemplate(false)
public final class ResidentHomeReviewGameTest {
    @GameTest(template = "empty", batch = "living_home_review")
    public static void indoor_target_tracks_access_and_both_door_halves(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = new BlockPos(256 + 40, 158, 256 + 25);
        level.getChunk(origin.getX() >> 4, origin.getZ() >> 4);
        var saved = new HashMap<BlockPos, BlockState>();
        var body = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        try {
            for (int z = -3; z <= 6; z++) {
                for (int x = 0; x <= 6; x++) {
                    for (int y = 0; y <= 3; y++) {
                        BlockPos pos = origin.offset(x, y, z);
                        saved.put(pos, level.getBlockState(pos));
                        boolean wall = z >= 0 && (z == 0 || z == 3 || z == 6 || x == 0 || x == 6);
                        var block = y == 0 || z >= 0 && (y == 3 || wall) ? Blocks.STONE : Blocks.AIR;
                        level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
                    }
                }
            }
            var house = new CityLayout.House(0, origin.getX(), origin.getZ(), 7, origin.getY(),
                    origin.getX() + 3, origin.getZ(), Direction.NORTH);
            var outside = origin.offset(3, 1, -2);
            var address = new ResidentRoutine.Address(house,
                    new SimControl.Point(outside.getX() + 0.5, outside.getZ() + 0.5));
            var door = address.door();
            var bottom = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, Direction.NORTH);
            var top = bottom.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER);
            level.setBlock(door, bottom, Block.UPDATE_CLIENTS);
            level.setBlock(door.above(), top, Block.UPDATE_CLIENTS);
            body.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
            body.setOnGround(true);

            helper.assertTrue(ResidentWorksites.usableHomeFoot(level, origin.offset(3, 1, 4)),
                    "封闭后室有地板和屋顶，应由寻路排除");
            BlockPos feet = ResidentWorksites.homeInterior(level, body, address);
            helper.assertTrue(feet != null && feet.getZ() > door.getZ() && feet.getZ() < origin.getZ() + 3,
                    "室内脚点须连通木门，封闭后室不能成为去处");

            level.setBlock(door.above(), Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            helper.assertTrue(!ResidentWorksites.homeDoorPresent(level, address)
                    && ResidentWorksites.homeInterior(level, body, address) == null,
                    "撤掉上半门后，旧脚点仍在也必须撤销室内目标");
            // 拆上半门会触发木门的形状更新，原版同时拆掉下半门。修门时补齐两半。
            level.setBlock(door, bottom, Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE);
            level.setBlock(door.above(), top, Block.UPDATE_CLIENTS);
            helper.assertTrue(ResidentWorksites.homeDoorPresent(level, address), "修复应恢复完整的实体木门");
            helper.assertTrue(ResidentWorksites.homeInterior(level, body, address) != null,
                    "修好门后应重新找到可达的室内脚点");
        } finally {
            body.discard();
            saved.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
        }
        helper.succeed();
    }
}
