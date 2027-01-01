package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;
import java.util.Map;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.MoverType;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.Vec3;

import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.gametest.SandboxLevelFixture;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimControl;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class EntityActivationGameTest {
    private static final int BLOCK_FLAGS = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    @GameTest(template = "empty", batch = "entity_activation")
    public static void entity_activation_finds_a_safe_loaded_ground_point(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        BlockPos origin = helper.absolutePos(BlockPos.ZERO);
        int x = (origin.getX() & ~15) + 8;
        int z = (origin.getZ() & ~15) + 8;
        int natural = level.getChunkSource().getGenerator().getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG,
                level, level.getChunkSource().randomState());
        int floor = natural - 1;
        check(floor >= level.getMinBuildHeight() && floor + 5 < level.getMaxBuildHeight(), "测试需要有地表的区块");
        BlockPos center = new BlockPos(x, floor, z);
        HumanResident resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        EntityActivation activation = new EntityActivation(level, null);
        Map<BlockPos, BlockState> saved = new LinkedHashMap<>();
        try {
            for (int dx = -2; dx <= 2; dx++) {
                for (int dz = -2; dz <= 2; dz++) {
                    BlockPos ground = center.offset(dx, 0, dz);
                    int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, ground.getX(), ground.getZ());
                    set(level, saved, ground, Blocks.STONE.defaultBlockState());
                    for (int y = floor + 1; y <= Math.max(floor + 4, top); y++) {
                        set(level, saved, ground.atY(y), Blocks.AIR.defaultBlockState());
                    }
                }
            }

            double centerX = x + 0.5d;
            double centerZ = z + 0.5d;
            EntityActivation.Landing exact = activation.landing(resident, centerX, centerZ, true);
            check(new EntityActivation.Landing(centerX, natural, centerZ).equals(exact), "应在实心支撑格的上表面落位");

            SimControl.Point office = new SimControl.Point(centerX, centerZ);
            java.util.Set<SimControl.Point> stations = new java.util.HashSet<>();
            for (int id = 1; id <= 49; id++) {
                SimControl.Point point = ResidentBehaviourGoal.workStation(office, id);
                check(stations.add(point) && Math.abs(point.x() - centerX) <= 3
                        && Math.abs(point.z() - centerZ) <= 3, "相邻名册编号应分配不同的附近工位");
            }

            EntityActivation.Landing first = activation.residentLanding(resident, centerX, centerZ, false);
            EntityActivation.Landing second = activation.residentLanding(resident, centerX, centerZ, false);
            check(exact.equals(first) && second != null && !first.equals(second), "同一个名册落点应分配相邻站位");
            EntityActivation nextScan = new EntityActivation(level, null);
            check(first.equals(nextScan.residentLanding(resident, centerX, centerZ, false))
                    && second.equals(nextScan.residentLanding(resident, centerX, centerZ, false)), "重扫不能交换站位");

            BlockPos water = center.above();
            set(level, saved, water, Blocks.WATER.defaultBlockState());
            EntityActivation.Landing dry = activation.landing(resident, centerX, centerZ, true);
            check(dry != null && !dry.equals(exact) && dry.y() == natural, "水中应改用附近的干地");
            check(dry.equals(activation.landing(resident, centerX, centerZ, true)), "相同地形的备用点应稳定");
            set(level, saved, water, Blocks.AIR.defaultBlockState());

            BlockPos roof = center.above(3);
            set(level, saved, roof, Blocks.STONE.defaultBlockState());
            EntityActivation.Landing belowRoof = activation.landing(resident, centerX, centerZ, true);
            check(belowRoof != null && !belowRoof.equals(exact) && belowRoof.y() == natural, "屋顶应改用邻近地面");
            set(level, saved, roof, Blocks.AIR.defaultBlockState());

            set(level, saved, center.east().above(), Blocks.STONE.defaultBlockState());
            double againstWall = x + 0.9d;
            EntityActivation.Landing besideWall = activation.landing(resident, againstWall, centerZ, true);
            check(besideWall != null && besideWall.x() != againstWall, "身体与邻列墙体重叠时必须挪开");

            int remoteX = x + 8192;
            check(level.getChunkSource().getChunkNow(remoteX >> 4, z >> 4) == null, "远处测试区块应未载入");
            check(activation.landing(resident, remoteX + 0.5d, centerZ, true) == null, "未载入区块应拒绝落位");
            check(level.getChunkSource().getChunkNow(remoteX >> 4, z >> 4) == null, "落位不应加载远处区块");
        } finally {
            saved.forEach((pos, state) -> level.setBlock(pos, state, BLOCK_FLAGS));
        }
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "resident_void")
    public static void resident_stays_on_the_board_and_recovers_from_a_void_column(GameTestHelper helper) {
        var previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(512));
        ServerLevel level = SandboxLevelFixture.get(helper.getLevel().getServer());
        Map<BlockPos, BlockState> saved = new LinkedHashMap<>();
        HumanResident resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        try {
            for (int x = -1; x <= 0; x++) {
                for (int z = -1; z <= 0; z++) level.getChunk(x, z);
            }
            BlockPos floor = new BlockPos(0, 154, 0);
            for (int x = -1; x <= 0; x++) {
                set(level, saved, floor.offset(x, 0, 0), Blocks.STONE.defaultBlockState());
                set(level, saved, floor.offset(x, 1, 0), Blocks.AIR.defaultBlockState());
                set(level, saved, floor.offset(x, 2, 0), Blocks.AIR.defaultBlockState());
            }
            var activation = new EntityActivation(level, null);
            Vec3 safe = new Vec3(0.5d, floor.getY() + 1, 0.5d);
            check(activation.resume(resident, safe.x, safe.y, safe.z) != null, "棋盘内的脚下实地应可恢复");
            check(activation.resume(resident, -0.5d, safe.y, safe.z) == null, "棋盘外的遗留方块不能成为落脚点");
            check(activation.resume(resident, 0.1d, safe.y, safe.z) == null, "身体跨出棋盘的落脚点应拒绝");

            resident.setPos(safe.x, safe.y, safe.z);
            resident.setOnGround(true);
            resident.setNoAi(true);
            resident.setSimTarget(0.5d, 1.5d);
            resident.settlePosition();
            resident.move(MoverType.SELF, new Vec3(-2, 0, -2));
            check(EntityActivation.withinBoard(resident.getBoundingBox()), "侧向推力不能把身体推出棋盘");

            BlockPos shaft = floor.east(3);
            int top = level.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, shaft.getX(), shaft.getZ());
            for (int y = level.getMinBuildHeight(); y <= top; y++) {
                set(level, saved, shaft.atY(y), Blocks.AIR.defaultBlockState());
            }
            set(level, saved, shaft.above(3), Blocks.STONE.defaultBlockState());
            resident.setPos(shaft.getX() + 0.5d, safe.y - 5, safe.z);
            resident.setOnGround(false);
            resident.fallDistance = 5;
            level.tickNonPassenger(resident);
            check(!resident.isRemoved() && resident.position().equals(safe) && resident.fallDistance == 0.0f
                    && !resident.hasSimTarget(), "无底洞应回到最后站稳的位置并放弃旧路径");
        } finally {
            resident.discard();
            saved.forEach((pos, state) -> level.setBlock(pos, state, BLOCK_FLAGS));
            SandboxParams.set(previous);
        }
        helper.succeed();
    }

    private static void set(ServerLevel level, Map<BlockPos, BlockState> saved, BlockPos pos, BlockState state) {
        if (!saved.containsKey(pos)) {
            saved.put(pos, level.getBlockState(pos));
        }
        level.setBlock(pos, state, BLOCK_FLAGS);
    }

    private static void check(boolean condition, String message) {
        if (!condition) {
            throw new IllegalStateException(message);
        }
    }
}
