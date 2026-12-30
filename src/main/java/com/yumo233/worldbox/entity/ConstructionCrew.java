package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SiteResources;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** 近景真实施工的短时工人协调器。远景没有合适的已激活居民时直接放行施工。 */
public final class ConstructionCrew {
    private static final double ACTIVE_RADIUS_SQ = SimControl.ACTIVE_RADIUS * SimControl.ACTIVE_RADIUS;
    private static final int MIN_PLACEMENT_GAP = 6;
    private static final int MAX_PLACEMENT_GAP = 10;
    private static final int FEEDBACK_TTL = 40;

    private static final Map<MinecraftServer, ServerState> STATES = new WeakHashMap<>();

    private ConstructionCrew() {}

    /** 施工方块落地前的准入检查。 */
    public static boolean ready(ServerLevel level, int cityId, BlockPos target, BlockState state) {
        if (!isRealConstruction(level, cityId, state) || target == null) {
            return true;
        }
        ServerState serverState = state(level.getServer());
        List<SimControl.Point> centers = EntityActivation.centers(level);
        cleanup(level, serverState, centers);
        if (isRemoteFastPath(!centers.isEmpty(), near(centers, target.getX() + 0.5d, target.getZ() + 0.5d))) {
            return true;
        }
        WorkerAssignment assignment = serverState.workers.get(cityId);
        if (assignment == null) {
            AbstractResident worker = findWorker(level, cityId, target, centers, serverState);
            if (worker == null) {
                return true;
            }
            assignment = new WorkerAssignment(worker);
            serverState.workers.put(cityId, assignment);
        }
        BlockPos foot = safeFoot(level, assignment.worker, target);
        if (foot == null) {
            assignment.worker.setConstructionHeldState(state);
            return false;
        }
        assignment.target = target.immutable();
        assignment.foot = foot.immutable();
        assignment.worker.setConstructionHeldState(state);
        assignment.worker.setSimTarget(foot.getX() + 0.5d, foot.getZ() + 0.5d);
        if (!arrived(assignment.worker.getX() - (foot.getX() + 0.5d),
                assignment.worker.getZ() - (foot.getZ() + 0.5d))) {
            return false;
        }
        return level.getGameTime() >= assignment.nextPlacementTick;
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
        if (feedbackDue(previous, now)) {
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
        assignment.worker.gesture(false);
        assignment.worker.clearConstructionHeldState();
        assignment.target = null;
        assignment.foot = null;
        assignment.nextPlacementTick = now + MIN_PLACEMENT_GAP
                + (Math.abs(assignment.worker.getId()) % (MAX_PLACEMENT_GAP - MIN_PLACEMENT_GAP + 1));
        if (CityBuilder.nextConstruction(level.getServer(), cityId) == null) {
            release(serverState, cityId);
        }
    }

    /** 每个城市每个服务端 tick 最多尝试一个真实资源点，成功后才记入库存。 */
    public static void gather(ServerLevel level, City city, SiteResources resources, long day, int woodCost, int stoneCost) {
        if (level == null || city == null || (city.wood >= woodCost && city.stone >= stoneCost)) {
            return;
        }
        ServerState serverState = state(level.getServer());
        GatherState gather = serverState.gather.computeIfAbsent(city.id, ignored -> new GatherState());
        long tick = level.getGameTime();
        if (gather.lastTick == tick) {
            return;
        }
        gather.lastTick = tick;
        boolean needWood = city.wood < woodCost;
        boolean needStone = city.stone < stoneCost;
        boolean wood = needWood && (!needStone || gather.nextWood);
        if (!needWood && needStone) {
            wood = false;
        }
        gather.nextWood = !wood;
        int y = level.getHeight(net.minecraft.world.level.levelgen.Heightmap.Types.WORLD_SURFACE, city.x, city.z);
        BlockPos from = new BlockPos(city.x, y, city.z);
        BlockPos site = HarvestSite.find(level, city, wood, from);
        if (site == null) {
            return;
        }
        BlockState before = level.getBlockState(site);
        int amount = HarvestSite.take(level, city, wood, site);
        if (amount <= 0) {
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
            if (!resident.isAlive() || resident.getCityId() != cityId || inUse(resident, serverState)) {
                continue;
            }
            if (!near(centers, resident.getX(), resident.getZ())) {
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
        if (!level.hasChunkAt(target)) {
            return null;
        }
        return HarvestSite.approach(level, target, worker.blockPosition());
    }

    private static void cleanup(ServerLevel level, ServerState state, List<SimControl.Point> centers) {
        if (centers.isEmpty()) {
            for (Integer cityId : new ArrayList<>(state.workers.keySet())) {
                release(state, cityId);
            }
            return;
        }
        Iterator<Map.Entry<Integer, WorkerAssignment>> iterator = state.workers.entrySet().iterator();
        while (iterator.hasNext()) {
            Map.Entry<Integer, WorkerAssignment> entry = iterator.next();
            WorkerAssignment assignment = entry.getValue();
            if (!assignment.worker.isAlive() || !near(centers, assignment.worker.getX(), assignment.worker.getZ())
                    || (assignment.target != null && !near(centers, assignment.target.getX() + 0.5d, assignment.target.getZ() + 0.5d))) {
                assignment.worker.clearConstructionHeldState();
                iterator.remove();
            }
        }
        long now = level.getGameTime();
        state.feedback.entrySet().removeIf(entry -> now - entry.getValue() > FEEDBACK_TTL);
    }

    private static void release(ServerState state, int cityId) {
        WorkerAssignment assignment = state.workers.remove(cityId);
        if (assignment != null) {
            assignment.worker.clearConstructionHeldState();
        }
    }

    private static boolean near(List<SimControl.Point> centers, double x, double z) {
        return EntityActivation.distanceSquared(centers, x, z) <= ACTIVE_RADIUS_SQ;
    }

    static boolean isRemoteFastPath(boolean hasNearPlayer, boolean targetNearPlayer) {
        return ConstructionCrewRules.isRemoteFastPath(hasNearPlayer, targetNearPlayer);
    }

    static boolean arrived(double dx, double dz) {
        return ConstructionCrewRules.arrived(dx, dz);
    }

    static boolean feedbackDue(Long previousTick, long now) {
        return ConstructionCrewRules.feedbackDue(previousTick, now);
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
        long nextPlacementTick;

        WorkerAssignment(AbstractResident worker) {
            this.worker = worker;
        }
    }

    private static final class GatherState {
        long lastTick = Long.MIN_VALUE;
        boolean nextWood = true;
    }

    private record FeedbackKey(long pos, int stateId) {}
}
