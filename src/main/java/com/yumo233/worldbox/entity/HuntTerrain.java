package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.behaviour.SimPathGrid;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;

/** 远景只读已加载地形或同一地图生成器的地表，寻路不加载新区块。 */
final class HuntTerrain implements SimPathGrid.Passable {
    private static final int NO_FOOTING = Integer.MIN_VALUE;
    private final ServerLevel level;
    private final SimControl sim;
    private final City city;
    private final Map<Long, Integer> surface = new HashMap<>();

    HuntTerrain(ServerLevel level, SimControl sim, City city) {
        this.level = level;
        this.sim = sim;
        this.city = city;
    }

    BlockPos feet(int x, int z) {
        if (!passable(x, z)) return null;
        return new BlockPos(x, surface(x, z), z);
    }

    @Override public boolean passable(int x, int z) {
        return x >= 0 && z >= 0 && x < sim.size() && z < sim.size()
                && ResidentWork.allowedHuntingGround(sim, city, x + 0.5, z + 0.5)
                && surface(x, z) != NO_FOOTING;
    }

    @Override public boolean stepOk(int fromX, int fromZ, int x, int z) {
        if (!adjacentHeight(fromX, fromZ, x, z)) return false;
        return fromX == x || fromZ == z || passable(fromX, z) && passable(x, fromZ)
                && adjacentHeight(fromX, fromZ, fromX, z) && adjacentHeight(fromX, fromZ, x, fromZ)
                && adjacentHeight(fromX, z, x, z) && adjacentHeight(x, fromZ, x, z);
    }

    private boolean adjacentHeight(int fromX, int fromZ, int x, int z) {
        return Math.abs(surface(fromX, fromZ) - surface(x, z)) <= 1;
    }

    private int surface(int x, int z) {
        long key = ((long) x << 32) ^ (z & 0xFFFFFFFFL);
        return surface.computeIfAbsent(key, ignored -> sample(x, z));
    }

    private int sample(int x, int z) {
        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        if (chunk != null) {
            int y = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, x & 15, z & 15) + 1;
            // A tree trunk is not a walkable rooftop. A low branch can overhang the trail.
            for (int feetY = y; feetY >= Math.max(level.getMinBuildHeight() + 1, y - 6); feetY--) {
                var feet = new BlockPos(x, feetY, z);
                var ground = chunk.getBlockState(feet.below());
                var atFeet = chunk.getBlockState(feet);
                if (ground.is(Blocks.MAGMA_BLOCK) || atFeet.is(Blocks.FIRE) || atFeet.is(Blocks.SOUL_FIRE)
                        || !ground.getFluidState().isEmpty() || !atFeet.getFluidState().isEmpty()) return NO_FOOTING;
                if (ResidentWorksites.standable(level, feet)) return feetY;
                if (!ground.isAir()) break;
            }
            return NO_FOOTING;
        }
        if (level.getChunkSource().getGenerator() instanceof SandboxChunkGenerator generator
                && generator.boardTerrain() != null) {
            int top = generator.boardTerrain().topSolidAt(x, z);
            return top >= SandboxParams.SEA_LEVEL ? top + 1 : NO_FOOTING;
        }
        return NO_FOOTING;
    }

    boolean lineOpen(BlockPos from, BlockPos to) {
        if (Math.abs(from.getY() - to.getY()) > 3) return false;
        int dx = to.getX() - from.getX(), dz = to.getZ() - from.getZ();
        int steps = Math.max(Math.abs(dx), Math.abs(dz));
        for (int step = 1; step < steps; step++) {
            int x = from.getX() + (int) Math.round((double) dx * step / steps);
            int z = from.getZ() + (int) Math.round((double) dz * step / steps);
            if (!passable(x, z) || surface(x, z) > from.getY() + 1) return false;
        }
        return true;
    }

    List<BlockPos> route(double fromX, double fromZ, BlockPos to) {
        var points = new SimPathGrid(this).find(fromX, fromZ, to.getX() + 0.5, to.getZ() + 0.5);
        var path = new ArrayList<BlockPos>(Math.max(0, points.size() - 1));
        for (int i = 1; i < points.size(); i++) {
            var step = points.get(i);
            path.add(feet((int) Math.floor(step.x()), (int) Math.floor(step.z())));
        }
        return path;
    }
}
