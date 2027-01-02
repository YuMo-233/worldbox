package com.yumo233.worldbox.build;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.entity.AbstractResident;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.phys.AABB;
import net.minecraft.world.phys.shapes.BooleanOp;
import net.minecraft.world.phys.shapes.Shapes;
import net.minecraft.world.phys.shapes.VoxelShape;

/** 落块时检查现场真身。只有地坪能在同一列从脚下垫起居民。 */
final class CityResidentClearance {
    private static final Placement CLEAR = new Placement(List.of());

    private CityResidentClearance() {}

    /** 返回 null 表示仍有人占位，本次不写方块。 */
    static Placement plan(ServerLevel level, BlockPos pos, BlockState wanted, boolean groundwork) {
        if (wanted.isAir()) return CLEAR;
        VoxelShape shape = wanted.getCollisionShape(level, pos);
        if (shape.isEmpty()) return CLEAR;
        var residents = level.getEntitiesOfClass(AbstractResident.class,
                shape.bounds().move(pos.getX(), pos.getY(), pos.getZ()), resident -> resident.isAlive() && !resident.isSpectator());
        if (residents.isEmpty()) return CLEAR;

        boolean canLift = groundwork && Block.isShapeFullBlock(shape) && safeSpace(wanted)
                && !wanted.is(Blocks.MAGMA_BLOCK);
        var lifts = new ArrayList<Lift>();
        for (AbstractResident resident : residents) {
            AABB body = resident.getBoundingBox();
            if (!intersects(shape, pos, body)) continue;
            double lift = canLift && resident.onGround() && !resident.isSleeping()
                    && !resident.isPassenger() && !resident.isVehicle()
                    ? floorLift(pos, resident.getX(), body.minY, resident.getZ()) : 0.0;
            if (lift == 0.0) return null;
            AABB sweep = body.expandTowards(0.0, lift, 0.0);
            AABB destination = body.move(0.0, lift, 0.0);
            if (sweep.maxY > level.getMaxBuildHeight() || !safeSpace(level, destination)
                    || level.getBlockCollisions(resident, sweep).iterator().hasNext()) return null;
            lifts.add(new Lift(resident, lift, destination));
        }
        for (Lift lift : lifts) {
            for (var other : level.getEntities(lift.resident, lift.destination,
                    entity -> entity instanceof LivingEntity && entity.isAlive() && !entity.isSpectator())) {
                // 原来挨在一起、又一起抬同样高度的居民保持原间距。
                if (lifts.stream().noneMatch(peer -> peer.resident == other && peer.height == lift.height)) return null;
            }
            for (Lift other : lifts) {
                if (other.height != lift.height && other.destination.intersects(lift.destination)) return null;
            }
        }
        return lifts.isEmpty() ? CLEAR : new Placement(lifts);
    }

    static boolean intersects(VoxelShape shape, BlockPos pos, AABB body) {
        AABB local = body.move(-pos.getX(), -pos.getY(), -pos.getZ());
        return Shapes.joinIsNotEmpty(shape, Shapes.create(local), BooleanOp.AND);
    }

    static double floorLift(BlockPos pos, double x, double feet, double z) {
        double rise = pos.getY() + 1.0 - feet;
        return Mth.floor(x) == pos.getX() && Mth.floor(z) == pos.getZ() && rise > 0.0 && rise <= 1.0
                ? rise : 0.0;
    }

    private static boolean safeSpace(ServerLevel level, AABB bounds) {
        for (int x = Mth.floor(bounds.minX); x < Mth.ceil(bounds.maxX); x++) {
            for (int z = Mth.floor(bounds.minZ); z < Mth.ceil(bounds.maxZ); z++) {
                var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) return false;
                for (int y = Mth.floor(bounds.minY); y < Mth.ceil(bounds.maxY); y++) {
                    if (!safeSpace(chunk.getBlockState(new BlockPos(x, y, z)))) return false;
                }
            }
        }
        return true;
    }

    private static boolean safeSpace(BlockState state) {
        return state.getFluidState().isEmpty() && !NodeEvaluator.isBurningBlock(state) && !state.is(Blocks.POWDER_SNOW);
    }

    record Placement(List<Lift> lifts) {
        void afterPlacement() {
            for (Lift lift : lifts) {
                AbstractResident resident = lift.resident;
                resident.setPos(resident.getX(), lift.destination.minY, resident.getZ());
            }
        }
    }

    private record Lift(AbstractResident resident, double height, AABB destination) {}
}
