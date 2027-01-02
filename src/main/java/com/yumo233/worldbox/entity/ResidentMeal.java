package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;

import org.jetbrains.annotations.Nullable;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.SweetBerryBushBlock;
import net.minecraft.world.level.block.state.BlockState;

/** 可核验的口粮或采摘目标。经过路径验证才交给实体移动，抵达时重新核验。 */
record ResidentMeal(int cityId, int owner, BlockPos feet, @Nullable BlockPos bush, long deadline) {
    private static final int FORAGE_RADIUS = 9;
    private static final int MAX_DEPOT_PATHS = 4;
    private static final int MAX_FORAGE_PATHS = 8;
    private static final int MAX_WALK_TICKS = 260;

    @Nullable
    static ResidentMeal find(ServerLevel level, SimControl sim, City city, Resident person,
                             AbstractResident body, long now) {
        if (person.hasRation(sim.day())) {
            var blocked = new HashSet<BlockPos>();
            for (int i = 0; i < MAX_DEPOT_PATHS; i++) {
                BlockPos depot = HuntReturn.dropPoint(level, city, body, blocked);
                if (depot == null) break;
                if (reachable(sim, city, body, depot)) {
                    return new ResidentMeal(city.id, city.polityId, depot, null, now + MAX_WALK_TICKS);
                }
                blocked.add(depot);
            }
        }

        var bushes = new ArrayList<BlockPos>();
        BlockPos center = body.blockPosition();
        for (int dx = -FORAGE_RADIUS; dx <= FORAGE_RADIUS; dx++) {
            for (int dz = -FORAGE_RADIUS; dz <= FORAGE_RADIUS; dz++) {
                if (dx * dx + dz * dz > FORAGE_RADIUS * FORAGE_RADIUS) continue;
                var chunk = level.getChunkSource().getChunkNow((center.getX() + dx) >> 4, (center.getZ() + dz) >> 4);
                if (chunk == null) continue;
                for (int dy = -2; dy <= 3; dy++) {
                    BlockPos plant = center.offset(dx, dy, dz);
                    if (mature(chunk.getBlockState(plant)) && HarvestSite.inside(level, plant)) bushes.add(plant);
                }
            }
        }
        bushes.sort(Comparator.comparingDouble(plant -> distanceSq(body, plant)));
        int paths = 0;
        for (BlockPos plant : bushes) {
            for (Direction side : Direction.Plane.HORIZONTAL) {
                BlockPos foot = plant.relative(side);
                if (!ResidentWorksites.standable(level, foot) || !canPickFrom(sim, city, foot, plant)) continue;
                if (paths++ >= MAX_FORAGE_PATHS) return null;
                if (reachable(sim, city, body, foot)) {
                    return new ResidentMeal(city.id, city.polityId, foot, plant, now + MAX_WALK_TICKS);
                }
            }
        }
        return null;
    }

    boolean available(ServerLevel level, SimControl sim, City city, Resident person) {
        if (city.id != cityId || city.polityId != owner || !ResidentWorksites.standable(level, feet)) return false;
        if (bush == null) return person.hasRation(sim.day());
        return level.hasChunkAt(bush) && mature(level.getBlockState(bush)) && canPickFrom(sim, city, feet, bush);
    }

    boolean arrive(ServerLevel level, SimControl sim, City city, Resident person, AbstractResident body) {
        if (!atFeet(body, feet) || !available(level, sim, city, person)) return false;
        if (bush == null) return person.eatRation(sim.day());
        var state = level.getBlockState(bush);
        // 采下果子才记进食，且不再额外挂掉落物。另一个居民到达时会看见未成熟的枝条。
        if (!level.setBlock(bush, state.setValue(SweetBerryBushBlock.AGE, 1), Block.UPDATE_ALL)) return false;
        person.ateFood(sim.day());
        return true;
    }

    static boolean atFeet(AbstractResident body, BlockPos feet) {
        return body.onGround() && distanceSq(body, feet) <= 1;
    }

    private static double distanceSq(AbstractResident body, BlockPos pos) {
        return body.distanceToSqr(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
    }

    private static boolean reachable(SimControl sim, City city, AbstractResident body, BlockPos feet) {
        if (atFeet(body, feet)) return true;
        var path = body.getNavigation().createPath(feet, 0);
        if (path == null || !path.canReach()) return false;
        int x = body.getBlockX();
        int z = body.getBlockZ();
        for (int i = 0; i < path.getNodeCount(); i++) {
            var node = path.getNode(i);
            if (sim.entersForeignProtection(city.polityId, x, z, node.x, node.z)) return false;
            x = node.x;
            z = node.z;
        }
        return true;
    }

    private static boolean canPickFrom(SimControl sim, City city, BlockPos feet, BlockPos bush) {
        return !sim.foreignProtected(city.polityId, bush.getX(), bush.getZ())
                && !sim.entersForeignProtection(city.polityId, feet.getX(), feet.getZ(), bush.getX(), bush.getZ());
    }

    private static boolean mature(BlockState state) {
        return state.is(Blocks.SWEET_BERRY_BUSH) && state.getValue(SweetBerryBushBlock.AGE) == 3;
    }
}
