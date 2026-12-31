package com.yumo233.worldbox.entity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;

/** 近景真实施工的短时工人协调器。远景没有合适的已激活居民时直接放行施工。 */
public final class ConstructionCrew {
    private static final double ACTIVE_RADIUS_SQ = SimControl.ACTIVE_RADIUS * SimControl.ACTIVE_RADIUS;
    private static final int MIN_PLACEMENT_GAP = 6;
    private static final int MAX_PLACEMENT_GAP = 10;
    private static final int HARVEST_RETRY_TICKS = 20;

    private static final Map<MinecraftServer, ServerState> STATES = new WeakHashMap<>();

    private ConstructionCrew() {}

    /** 施工方块落地前的准入检查。 */
    public static boolean ready(ServerLevel level, int cityId, BlockPos target, BlockState state) {
        if (!isRealConstruction(level, cityId, state) || target == null) {
            return true;
        }
        ServerState serverState = state(level.getServer());
        List<SimControl.Point> centers = EntityActivation.centers(level);
        if (ConstructionCrewRules.isRemoteFastPath(!centers.isEmpty(), near(centers, target.getX() + 0.5d, target.getZ() + 0.5d))) {
            release(serverState, cityId);
            return true;
        }
        WorkerAssignment assignment = serverState.workers.get(cityId);
        if (assignment != null && !available(assignment.worker, level, cityId, centers)) {
            release(serverState, cityId);
            assignment = null;
        }
        if (assignment == null) {
            AbstractResident worker = findWorker(level, cityId, target, centers, serverState);
            if (worker == null) {
                return true;
            }
            assignment = new WorkerAssignment(worker);
            serverState.workers.put(cityId, assignment);
        }
        long now = level.getGameTime();
        AbstractResident worker = assignment.worker;
        if (!target.equals(assignment.target)) {
            assignment.target = target.immutable();
            assignment.assignedAt = now;
            assignment.foot = safeFoot(level, worker, target);
        } else if (assignment.foot != null && !HarvestSite.standable(level, assignment.foot)) {
            assignment.foot = safeFoot(level, worker, target);
        }
        BlockPos foot = assignment.foot;
        assignment.arrived = foot != null && ConstructionCrewRules.arrived(worker.getX() - (foot.getX() + 0.5d),
                worker.getY() - foot.getY(), worker.getZ() - (foot.getZ() + 0.5d));
        boolean ready = ConstructionCrewRules.readyToPlace(foot != null, assignment.arrived, now,
                assignment.assignedAt, assignment.nextPlacementTick);
        if (foot == null || (ready && !assignment.arrived)) {
            worker.clearConstructionDestination();
        } else {
            worker.setConstructionHeldState(state);
            worker.setConstructionDestination(foot);
        }
        return ready;
    }

    /** 真实方块落地后的动作、音效和一次性反馈。 */
    public static void placed(ServerLevel level, int cityId, BlockPos target, BlockState state) {
        if (level == null || target == null || state == null || state.isAir()) {
            return;
        }
        ServerState serverState = state(level.getServer());
        long now = level.getGameTime();
        FeedbackKey key = new FeedbackKey(target.asLong(), Block.getId(state));
        Long previous = serverState.feedback.get(key);
        if (ConstructionCrewRules.feedbackDue(previous, now)) {
            serverState.feedback.put(key, now);
            level.levelEvent(2001, target, Block.getId(state));
            float pitch = 0.85f + (float) ((target.asLong() & 15L) / 15.0d) * 0.20f;
            level.playSound(null, target, state.getSoundType(level, target, null).getPlaceSound(), SoundSource.BLOCKS,
                    0.85f, pitch);
        }
        WorkerAssignment assignment = serverState.workers.get(cityId);
        if (assignment == null) {
            return;
        }
        if (assignment.arrived) assignment.worker.gesture(false);
        assignment.worker.clearConstructionHeldState();
        assignment.target = null;
        assignment.foot = null;
        assignment.nextPlacementTick = now + MIN_PLACEMENT_GAP
                + (Math.abs(assignment.worker.getId()) % (MAX_PLACEMENT_GAP - MIN_PLACEMENT_GAP + 1));
    }

    /** 每个城市每个服务端 tick 最多尝试一个真实资源点，成功后才记入库存。 */
    public static void gather(ServerLevel level, City city, long day, int woodCost, int stoneCost) {
        if (level == null || city == null || (city.wood >= woodCost && city.stone >= stoneCost)) {
            return;
        }
        ServerState serverState = state(level.getServer());
        GatherState gather = serverState.gather.computeIfAbsent(city.id, ignored -> new GatherState());
        long tick = level.getGameTime();
        if (gather.lastTick == tick) {
            return;
        }
        boolean needWood = city.wood < woodCost && tick >= gather.woodRetryTick;
        boolean needStone = city.stone < stoneCost && tick >= gather.stoneRetryTick;
        if (!needWood && !needStone) return;
        gather.lastTick = tick;
        boolean wood = needWood && (!needStone || gather.nextWood);
        gather.nextWood = !wood;
        LevelChunk center = level.getChunkSource().getChunkNow(city.x >> 4, city.z >> 4);
        int y = center == null ? level.getSeaLevel() : center.getHeight(Heightmap.Types.WORLD_SURFACE, city.x, city.z) + 1;
        BlockPos from = new BlockPos(city.x, y, city.z);
        BlockPos site = HarvestSite.find(level, city, wood, from);
        if (site == null) {
            gather.retryLater(wood, tick);
            return;
        }
        BlockState before = level.getBlockState(site);
        int amount = HarvestSite.take(level, city, wood, site);
        if (amount <= 0) {
            gather.retryLater(wood, tick);
            return;
        }
        if (wood) {
            city.wood = Math.min(4096, city.wood + amount);
        } else {
            city.stone = Math.min(4096, city.stone + amount);
        }
        city.lastConstructionCollectionDay = day;
        level.levelEvent(2001, site, Block.getId(before));
        level.playSound(null, site, before.getSoundType(level, site, null).getBreakSound(), SoundSource.BLOCKS, 0.7f, 0.95f);
    }

    private static boolean isRealConstruction(ServerLevel level, int cityId, BlockState state) {
        if (state == null || state.isAir() || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)) {
            return false;
        }
        CityBuilder.Stage stage = CityBuilder.constructionStage(level.getServer(), cityId);
        return stage != CityBuilder.Stage.PLATFORM && stage != CityBuilder.Stage.CAMPFIRE;
    }

    private static AbstractResident findWorker(ServerLevel level, int cityId, BlockPos target,
                                               List<SimControl.Point> centers, ServerState serverState) {
        AbstractResident best = null;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (AbstractResident resident : ResidentEntityService.residentsIn(level)) {
            if (!available(resident, level, cityId, centers) || inUse(resident, serverState)) {
                continue;
            }
            double distance = resident.distanceToSqr(target.getX() + 0.5d, resident.getY(), target.getZ() + 0.5d);
            if (distance < bestDistance) {
                bestDistance = distance;
                best = resident;
            }
        }
        return best;
    }

    private static boolean inUse(AbstractResident candidate, ServerState state) {
        for (WorkerAssignment assignment : state.workers.values()) {
            if (assignment.worker == candidate) {
                return true;
            }
        }
        return false;
    }

    private static BlockPos safeFoot(ServerLevel level, AbstractResident worker, BlockPos target) {
        BlockPos best = null;
        double nearest = Double.POSITIVE_INFINITY;
        // 屋顶施工可站在地面或脚手架高度的既有方块上。目标列留给下一块建筑。
        for (int dx = -2; dx <= 2; dx++) {
            for (int dz = -2; dz <= 2; dz++) {
                if (dx == 0 && dz == 0) continue;
                for (int dy = -4; dy <= 1; dy++) {
                    BlockPos feet = target.offset(dx, dy, dz);
                    if (!HarvestSite.inside(level, feet) || !HarvestSite.standable(level, feet)) continue;
                    double distance = worker.distanceToSqr(feet.getX() + 0.5d, feet.getY(), feet.getZ() + 0.5d);
                    if (distance < nearest) {
                        nearest = distance;
                        best = feet;
                    }
                }
            }
        }
        return best;
    }

    /** 城消失、暂停、离开近景或队列耗尽时，归还居民的移动目标。 */
    public static void finishTick(ServerLevel level, boolean running) {
        ServerState state = STATES.get(level.getServer());
        if (state == null) return;
        List<SimControl.Point> centers = running && !state.workers.isEmpty() ? EntityActivation.centers(level) : List.of();
        state.workers.entrySet().removeIf(entry -> {
            int cityId = entry.getKey();
            AbstractResident worker = entry.getValue().worker;
            CityBuilder.ConstructionTarget next = centers.isEmpty() ? null : CityBuilder.nextConstruction(level.getServer(), cityId);
            if (next != null && available(worker, level, cityId, centers)
                    && near(centers, next.pos().getX() + 0.5d, next.pos().getZ() + 0.5d)) return false;
            worker.clearConstructionDestination();
            return true;
        });
        long now = level.getGameTime();
        state.feedback.entrySet().removeIf(entry -> ConstructionCrewRules.feedbackDue(entry.getValue(), now));
    }

    /** 重开对局时会复用城市编号，旧层的工人和采集节拍一并丢弃。 */
    public static void reset(MinecraftServer server) {
        ServerState state = STATES.remove(server);
        if (state != null) {
            state.workers.values().forEach(assignment -> assignment.worker.clearConstructionDestination());
        }
    }

    private static boolean available(AbstractResident worker, ServerLevel level, int cityId, List<SimControl.Point> centers) {
        return worker.level() == level && worker.getCityId() == cityId && worker.canWorkConstruction()
                && near(centers, worker.getX(), worker.getZ());
    }

    private static void release(ServerState state, int cityId) {
        WorkerAssignment assignment = state.workers.remove(cityId);
        if (assignment != null) {
            assignment.worker.clearConstructionDestination();
        }
    }

    private static boolean near(List<SimControl.Point> centers, double x, double z) {
        return EntityActivation.distanceSquared(centers, x, z) <= ACTIVE_RADIUS_SQ;
    }

    private static ServerState state(MinecraftServer server) {
        return STATES.computeIfAbsent(server, ignored -> new ServerState());
    }

    private static final class ServerState {
        final Map<Integer, WorkerAssignment> workers = new HashMap<>();
        final Map<FeedbackKey, Long> feedback = new HashMap<>();
        final Map<Integer, GatherState> gather = new HashMap<>();
    }

    private static final class WorkerAssignment {
        final AbstractResident worker;
        BlockPos target;
        BlockPos foot;
        boolean arrived;
        long assignedAt;
        long nextPlacementTick;

        WorkerAssignment(AbstractResident worker) {
            this.worker = worker;
        }
    }

    private static final class GatherState {
        long lastTick = Long.MIN_VALUE;
        long woodRetryTick = Long.MIN_VALUE;
        long stoneRetryTick = Long.MIN_VALUE;
        boolean nextWood = true;

        void retryLater(boolean wood, long tick) {
            if (wood) woodRetryTick = tick + HARVEST_RETRY_TICKS;
            else stoneRetryTick = tick + HARVEST_RETRY_TICKS;
        }
    }

    private record FeedbackKey(long pos, int stateId) {}
}
