package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.FullChunkStatus;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.util.Mth;
import net.minecraft.world.entity.LivingEntity;
import net.minecraft.world.entity.animal.AbstractFish;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.pathfinder.NodeEvaluator;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.chunk.status.ChunkStatus;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;

/** 近景真身共用的平面激活范围和安全落位。 */
final class EntityActivation {
    static final double RECYCLE_MARGIN = 4.0d;
    private static final int SEARCH_RADIUS = 2;
    private static final List<BlockPos> NEARBY = nearbyOffsets();

    private final ServerLevel level;
    private final List<CityGround> cities = new ArrayList<>();
    private final Map<Long, Integer> terrainHeights = new HashMap<>();
    private final Set<Long> residentTargets = new HashSet<>();

    EntityActivation(ServerLevel level, SimControl sim) {
        this.level = level;
        if (sim == null) {
            return;
        }
        for (City city : sim.cities()) {
            CityLayout.Plan plan = CityBuilder.planOf(level.getServer(), city.id);
            if (plan != null) {
                cities.add(new CityGround(city.x, city.z, plan));
            }
        }
    }

    static List<SimControl.Point> centers(ServerLevel level) {
        List<SimControl.Point> centers = new ArrayList<>(level.players().size());
        for (ServerPlayer player : level.players()) {
            if (player.level() == level && SandboxParams.get().nearEntities(player.getEyeY())) {
                // 沙盘相机随玩家平移，视图高度不影响平面激活范围。
                centers.add(new SimControl.Point(player.getX(), player.getZ()));
            }
        }
        return centers;
    }

    static double distanceSquared(List<SimControl.Point> centers, double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z)) {
            return Double.POSITIVE_INFINITY;
        }
        double nearest = Double.POSITIVE_INFINITY;
        for (SimControl.Point center : centers) {
            double dx = center.x() - x;
            double dz = center.z() - z;
            nearest = Math.min(nearest, dx * dx + dz * dz);
        }
        return nearest;
    }

    record Landing(double x, double y, double z) {}

    private record CityGround(int x, int z, CityLayout.Plan plan) {}

    static float facing(int id) {
        return (id * 0x9E3779B9 >>> 8) * (360.0f / (1 << 24));
    }

    static boolean hasLoadedColumn(ServerLevel level, double x, double z) {
        return Double.isFinite(x) && Double.isFinite(z) && level.getWorldBorder().isWithinBounds(x, z)
                && loadedChunk(level, Mth.floor(x), Mth.floor(z)) != null;
    }

    static boolean entityTicking(ServerLevel level, double x, double z) {
        if (!Double.isFinite(x) || !Double.isFinite(z) || !level.getWorldBorder().isWithinBounds(x, z)) return false;
        LevelChunk chunk = loadedChunk(level, Mth.floor(x), Mth.floor(z));
        return chunk != null && chunk.getFullStatus().isOrAfter(FullChunkStatus.ENTITY_TICKING);
    }

    static double residentColumn(ServerLevel level, double coordinate) {
        if (!SandboxDimension.isSandbox(level) || !Double.isFinite(coordinate)) return coordinate;
        return Mth.clamp(coordinate, 0.5d, SandboxParams.get().size() - 0.5d);
    }

    static boolean withinBoard(AABB bounds) {
        int size = SandboxParams.get().size();
        return bounds.minX >= 0.0d && bounds.maxX <= size && bounds.minZ >= 0.0d && bounds.maxZ <= size;
    }

    static boolean overVoid(ServerLevel level, AABB bounds) {
        int bottom = level.getMinBuildHeight();
        int belowFeet = Mth.floor(bounds.minY - 0.001d);
        BlockPos.MutableBlockPos pos = new BlockPos.MutableBlockPos();
        for (int x = Mth.floor(bounds.minX); x < Mth.ceil(bounds.maxX); x++) {
            for (int z = Mth.floor(bounds.minZ); z < Mth.ceil(bounds.maxZ); z++) {
                LevelChunk chunk = loadedChunk(level, x, z);
                if (chunk == null) return false;
                int top = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING, x, z);
                if (top >= bottom && top <= belowFeet) return false;
                // 屋顶或悬崖上沿高过脚底时，另查下方的支撑和水体。
                for (int y = belowFeet; top > belowFeet && y >= bottom; y--) {
                    var state = chunk.getBlockState(pos.set(x, y, z));
                    if (!state.isAir() && (!state.getFluidState().isEmpty()
                            || !state.getCollisionShape(level, pos).isEmpty())) return false;
                }
            }
        }
        return true;
    }

    /** 原版导航走到方块中心。同一轮名册扫描中，一个站位只分配给一人。 */
    Landing residentLanding(AbstractResident entity, double x, double z, boolean spawning) {
        return residentLanding(entity, x, Double.NaN, z, spawning);
    }

    /** 原位被占时只在能从原位直达的范围内挪动。活体和墙角共用一套边缘候选。 */
    Landing beside(SimAgentEntity entity, double x, double y, double z) {
        if (!Double.isFinite(y) || !hasLoadedColumn(level, x, z)) return null;
        AABB origin = entity.getBoundingBox().move(x - entity.getX(), y - entity.getY(), z - entity.getZ());
        var offsets = new LandingOffsets();
        AABB area = origin.inflate(LandingOffsets.RADIUS, 0, LandingOffsets.RADIUS);
        for (var other : level.getEntities(entity, area, e -> e instanceof LivingEntity && e.isAlive() && !e.isSpectator())) {
            AABB box = other.getBoundingBox();
            offsets.block(box.minX - origin.maxX, box.maxX - origin.minX,
                    box.minZ - origin.maxZ, box.maxZ - origin.minZ);
        }
        if (!collisionChunksLoaded(area)) return null;
        for (var shape : level.getBlockCollisions(entity, area)) {
            for (AABB box : shape.toAabbs()) {
                if (!box.intersects(area)) continue;
                offsets.block(box.minX - origin.maxX, box.maxX - origin.minX,
                        box.minZ - origin.maxZ, box.maxZ - origin.minZ);
            }
        }
        for (var step : offsets.candidates()) {
            AABB sweep = origin.expandTowards(step.x(), 0, step.z());
            if (!safeVolume(sweep) || level.getBlockCollisions(entity, sweep).iterator().hasNext()) continue;
            Landing shifted = resume(entity, x + step.x(), y, z + step.z());
            if (shifted != null) return shifted;
        }
        return null;
    }

    Landing residentLanding(AbstractResident entity, double x, double y, double z, boolean spawning) {
        Landing shifted = beside(entity, x, y, z);
        if (shifted != null) return shifted;
        x = residentColumn(level, x);
        z = residentColumn(level, z);
        if (!hasLoadedColumn(level, x, z)) return null;
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        // 回到近景时优先沿用脚下的小数坐标。仍要检查地形、贴墙和其他实体。
        long origin = BlockPos.asLong(bx, 0, bz);
        if (!residentTargets.contains(origin)) {
            Landing exact = landingAt(entity, x, z, spawning);
            if (exact != null) {
                residentTargets.add(origin);
                return exact;
            }
        }
        for (BlockPos offset : NEARBY) {
            int dx = bx + offset.getX();
            int dz = bz + offset.getZ();
            long key = BlockPos.asLong(dx, 0, dz);
            if (residentTargets.contains(key)) continue;
            Landing candidate = landingAt(entity, dx + 0.5d, dz + 0.5d, spawning);
            if (candidate != null) {
                residentTargets.add(key);
                return candidate;
            }
        }
        return null;
    }

    Landing landing(LivingEntity entity, double x, double z, boolean spawning) {
        if (!hasLoadedColumn(level, x, z)) {
            return null;
        }
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        Landing exact = landingAt(entity, x, z, spawning);
        if (exact != null) {
            return exact;
        }
        for (BlockPos offset : NEARBY) {
            Landing nearby = landingAt(entity, bx + offset.getX() + 0.5d,
                    bz + offset.getZ() + 0.5d, spawning);
            if (nearby != null) {
                return nearby;
            }
        }
        return null;
    }

    private Landing landingAt(LivingEntity entity, double x, double z, boolean spawning) {
        int bx = Mth.floor(x);
        int bz = Mth.floor(z);
        LevelChunk chunk = loadedChunk(level, bx, bz);
        if (chunk == null) {
            return null;
        }
        int groundY = chunk.getHeight(Heightmap.Types.MOTION_BLOCKING_NO_LEAVES, bx, bz);
        if (groundY < level.getMinBuildHeight() || groundY + 1 >= level.getMaxBuildHeight()) {
            return null;
        }
        BlockPos ground = new BlockPos(bx, groundY, bz);
        var support = chunk.getBlockState(ground);
        if (!support.getFluidState().isEmpty() || NodeEvaluator.isBurningBlock(support)) {
            return null;
        }
        double y = support.is(Blocks.DIRT_PATH) ? groundY + 15.0d / 16.0d : groundY + 1.0d;
        if ((!support.is(Blocks.DIRT_PATH) && !support.isFaceSturdy(level, ground, Direction.UP))
                || !isClear(entity, x, y, z, spawning) || !isGroundSurface(bx, groundY, bz)) return null;
        return new Landing(x, y, z);
    }

    /** 现场坐标可能在台阶、树荫、屋内或起跳途中。高度图只描述列顶，不代表脚下的支撑。 */
    Landing resume(LivingEntity entity, double x, double y, double z) {
        if (!Double.isFinite(y) || !hasLoadedColumn(level, x, z) || !isClear(entity, x, y, z, true)) return null;
        AABB feet = entity.getBoundingBox().move(x - entity.getX(), y - entity.getY(), z - entity.getZ());
        AABB support = new AABB(feet.minX, y - 1.5, feet.minZ, feet.maxX, y, feet.maxZ);
        if (!level.getBlockCollisions(entity, support).iterator().hasNext()) return null;
        BlockPos below = BlockPos.containing(x, y - 0.001, z);
        var floor = level.getBlockState(below);
        if (NodeEvaluator.isBurningBlock(floor) || !floor.getFluidState().isEmpty()) return null;
        if (entity instanceof AbstractResident) residentTargets.add(BlockPos.asLong(Mth.floor(x), 0, Mth.floor(z)));
        return new Landing(x, y, z);
    }

    /** 捕鱼与携带渔获时允许在安全浅水格恢复原位。 */
    Landing resumeFishing(AbstractResident entity, double x, double y, double z) {
        Landing dry = resume(entity, x, y, z);
        if (dry != null) return dry;
        if (!Double.isFinite(y) || !hasLoadedColumn(level, x, z)
                || FishingTrip.shallowFeet(level, x, y, z) == null || !isClear(entity, x, y, z, true, true)) return null;
        residentTargets.add(BlockPos.asLong(Mth.floor(x), 0, Mth.floor(z)));
        return new Landing(x, y, z);
    }

    private boolean isClear(LivingEntity entity, double x, double y, double z, boolean spawning) {
        return isClear(entity, x, y, z, spawning, false);
    }

    private boolean isClear(LivingEntity entity, double x, double y, double z, boolean spawning, boolean shallowWater) {
        AABB bounds = entity.getBoundingBox().move(x - entity.getX(), y - entity.getY(), z - entity.getZ());
        if ((entity instanceof AbstractResident || entity instanceof RealmSoldier)
                && SandboxDimension.isSandbox(level) && !withinBoard(bounds)) return false;
        var border = level.getWorldBorder();
        if (bounds.minY < level.getMinBuildHeight() || bounds.maxY > level.getMaxBuildHeight()
                || bounds.minX < border.getMinX() || bounds.maxX > border.getMaxX()
                || bounds.minZ < border.getMinZ() || bounds.maxZ > border.getMaxZ()
                || !collisionChunksLoaded(bounds) || !safeVolume(bounds, shallowWater)) return false;
        return !level.getBlockCollisions(entity, bounds).iterator().hasNext()
                && (!spawning || level.getEntities(entity, bounds, other -> other instanceof LivingEntity
                        && other.isAlive() && !other.isSpectator()
                        && (!shallowWater || !(other instanceof AbstractFish))).isEmpty());
    }

    private boolean isGroundSurface(int x, int y, int z) {
        // 裸地高度是第一格空气。路面可比裸地高一格，城建平台按已规划的填土量抬高。
        int natural = terrainHeights.computeIfAbsent(BlockPos.asLong(x, 0, z), key ->
                level.getChunkSource().getGenerator().getBaseHeight(x, z, Heightmap.Types.OCEAN_FLOOR_WG,
                        level, level.getChunkSource().randomState()));
        int surface = natural;
        for (CityGround city : cities) {
            if (Math.max(Math.abs(x - city.x()), Math.abs(z - city.z())) > CityLayout.buildRadius(city.plan().tier())) {
                continue;
            }
            for (CityLayout.House house : city.plan().houses()) {
                if (x >= house.minX() && x <= house.maxX() && z >= house.minZ() && z <= house.maxZ()
                        && y >= house.floorY()) {
                    return false;
                }
            }
            CityLayout.Platform platform = city.plan().platform();
            if (platform != null) {
                int[][] delta = platform.columnDelta();
                int dx = x - city.x() + delta.length / 2;
                int dz = z - city.z() + delta.length / 2;
                if (dx >= 0 && dx < delta.length && dz >= 0 && dz < delta.length) {
                    surface = Math.max(surface, natural + delta[dz][dx]);
                }
            }
        }
        return y <= surface;
    }

    private boolean collisionChunksLoaded(AABB bounds) {
        // 碰撞枚举多读一圈方块，墙和围栏等方块的形状可能伸出本格。
        AABB padded = bounds.inflate(1.000001d, 0.0d, 1.000001d);
        int maxChunkX = Mth.floor(padded.maxX) >> 4;
        int maxChunkZ = Mth.floor(padded.maxZ) >> 4;
        for (int x = Mth.floor(padded.minX) >> 4; x <= maxChunkX; x++) {
            for (int z = Mth.floor(padded.minZ) >> 4; z <= maxChunkZ; z++) {
                if (loadedChunk(level, x << 4, z << 4) == null) {
                    return false;
                }
            }
        }
        return true;
    }

    private boolean safeVolume(AABB bounds) {
        return safeVolume(bounds, false);
    }

    private boolean safeVolume(AABB bounds, boolean shallowWater) {
        for (int x = Mth.floor(bounds.minX); x < Mth.ceil(bounds.maxX); x++) {
            for (int z = Mth.floor(bounds.minZ); z < Mth.ceil(bounds.maxZ); z++) {
                LevelChunk chunk = loadedChunk(level, x, z);
                if (chunk == null) {
                    return false;
                }
                for (int y = Mth.floor(bounds.minY); y < Mth.ceil(bounds.maxY); y++) {
                    var state = chunk.getBlockState(new BlockPos(x, y, z));
                    if (NodeEvaluator.isBurningBlock(state) || state.is(Blocks.POWDER_SNOW)) return false;
                    if (!state.getFluidState().isEmpty()) {
                        if (!shallowWater) return false;
                        BlockPos feet = FishingTrip.shallowFeet(level, x + 0.5, bounds.minY, z + 0.5);
                        if (feet == null || feet.getY() != y) return false;
                    }
                }
            }
        }
        return true;
    }

    private static LevelChunk loadedChunk(ServerLevel level, int x, int z) {
        LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
        return chunk != null && chunk.getPersistedStatus() == ChunkStatus.FULL ? chunk : null;
    }

    private static List<BlockPos> nearbyOffsets() {
        List<BlockPos> offsets = new ArrayList<>();
        for (int dx = -SEARCH_RADIUS; dx <= SEARCH_RADIUS; dx++) {
            for (int dz = -SEARCH_RADIUS; dz <= SEARCH_RADIUS; dz++) {
                int distance = dx * dx + dz * dz;
                if (distance <= SEARCH_RADIUS * SEARCH_RADIUS) {
                    offsets.add(new BlockPos(dx, 0, dz));
                }
            }
        }
        offsets.sort(Comparator.comparingInt(pos -> pos.getX() * pos.getX() + pos.getZ() * pos.getZ()));
        return List.copyOf(offsets);
    }
}
