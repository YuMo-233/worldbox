package com.yumo233.worldbox.entity;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.sounds.SoundSource;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.chunk.LevelChunk;
import net.minecraft.world.level.levelgen.Heightmap;
import net.minecraft.world.phys.AABB;

/** 近景真实施工的短时工人协调器。远景没有合适的已激活居民时直接放行施工。 */
public final class ConstructionCrew {
    private static double activeRadiusSquared() {
        int radius = com.yumo233.worldbox.Config.RESIDENT_ENTITY_RADIUS.get();
        return (double) radius * radius;
    }
    private static final int MIN_PLACEMENT_GAP = 6;
    private static final int MAX_PLACEMENT_GAP = 10;
    private static final int HARVEST_RETRY_TICKS = 20;
    private static final int WORKER_RETRY_TICKS = 20;
    private static final int WORKER_TICK_GRACE = 3;
    private static final int FOOT_STALL_TICKS = 100;
    private static final int PATHS_PER_WORKER_TICK = 2;
    private static final int PATHS_PER_SERVER_TICK = 4;

    private static final Map<MinecraftServer, ServerState> STATES = new WeakHashMap<>();

    private ConstructionCrew() {}

    /** 施工方块落地前的准入检查。 */
    public static boolean ready(ServerLevel level, int cityId, int house, BlockPos target, BlockState state) {
        SimControl sim = SimHost.peek(level.getServer());
        if (target != null && reserved(sim, target)) return false;
        if (!isRealConstruction(level, cityId, state) || target == null) {
            return true;
        }
        return assign(level, cityId, house, target, state, EntityActivation.centers(level));
    }

    static boolean assign(ServerLevel level, int cityId, int house, BlockPos target, BlockState state,
                          List<SimControl.Point> centers) {
        ServerState serverState = state(level.getServer());
        Job key = new Job(cityId, house);
        SimControl sim = SimHost.peek(level.getServer());
        boolean physical = sim != null && sim.usesPhysicalFood();
        if (ConstructionCrewRules.isRemoteFastPath(!centers.isEmpty(), near(centers, target.getX() + 0.5d, target.getZ() + 0.5d))) {
            release(serverState, key);
            serverState.retries.remove(key);
            return true;
        }
        if (physical) return assignPhysical(level, target, state, centers, serverState, key);

        WorkerAssignment assignment = serverState.workers.get(key);
        if (assignment != null && !available(assignment.worker, level, cityId, centers)) {
            release(serverState, key);
            assignment = null;
        }
        if (assignment == null) {
            AbstractResident worker = findWorker(level, cityId, target, centers, serverState,
                    house >= 0, false, ResidentJob.BUILDER, Set.of());
            if (worker == null) {
                // 邻栋或采集占用了唯一居民时，等待空闲，不让方块自行冒出来。
                return serverState.workers.keySet().stream().noneMatch(other -> other.cityId == cityId)
                        && !serverState.gathering(cityId);
            }
            assignment = new WorkerAssignment(worker);
            serverState.workers.put(key, assignment);
            serverState.lastBuilder.put(cityId, worker.getResidentId());
        }
        long now = level.getGameTime();
        assignment.lastSeen = now;
        AbstractResident worker = assignment.worker;
        if (!target.equals(assignment.target)) {
            assignment.target = target.immutable();
            assignment.assignedAt = now;
            assignment.foot = safeFoot(level, worker, target);
        } else if (assignment.foot != null && !HarvestSite.standable(level, assignment.foot)) {
            assignment.foot = safeFoot(level, worker, target);
        }
        BlockPos foot = assignment.foot;
        assignment.arrived = arrived(worker, foot);
        boolean ready = ConstructionCrewRules.readyToPlace(foot != null, assignment.arrived, now,
                assignment.assignedAt, assignment.nextPlacementTick);
        if (foot == null || (ready && !assignment.arrived && !worker.getBoundingBox().intersects(new AABB(target)))) {
            worker.clearConstructionDestination();
        } else {
            worker.setConstructionHeldState(state);
            worker.setConstructionDestination(foot);
        }
        if (ready && !state.getCollisionShape(level, target).isEmpty()
                && !level.getEntitiesOfClass(AbstractResident.class, new AABB(target).deflate(0.01)).isEmpty()) {
            assignment.foot = safeFoot(level, worker, target);
            if (assignment.foot != null) worker.setConstructionDestination(assignment.foot);
            return false;
        }
        return ready;
    }

    private static boolean assignPhysical(ServerLevel level, BlockPos target, BlockState block,
                                          List<SimControl.Point> centers, ServerState state, Job key) {
        long now = level.getGameTime();
        WorkerRetry retry = state.retries.computeIfAbsent(key, ignored -> new WorkerRetry());
        retry.see(target, now);
        WorkerAssignment assignment = state.workers.get(key);
        if (assignment != null && !available(assignment.worker, level, key.cityId, centers)) {
            release(state, key);
            assignment = null;
        }
        if (assignment == null) {
            if (now < retry.nextAttempt) return false;
            AbstractResident worker = findWorker(level, key.cityId, target, centers, state,
                    key.house >= 0, false, ResidentJob.BUILDER, retry.failedWorkers);
            if (worker == null) {
                retry.pause(now);
                return false;
            }
            assignment = new WorkerAssignment(worker);
            state.workers.put(key, assignment);
            state.lastBuilder.put(key.cityId, worker.getResidentId());
        }
        assignment.lastSeen = now;
        AbstractResident worker = assignment.worker;
        if (!target.equals(assignment.target)) {
            assignment.target = target.immutable();
            assignment.pendingFeet = null;
            assignment.roofSite = key.house < 0 ? null : roofSite(level, key.cityId, target);
            if (!usableSite(level, assignment, target, assignment.foot) || !arrived(worker, assignment.foot) || !worker.onGround()) {
                assignment.foot = null;
            } else {
                assignment.progress.start(now, Math.sqrt(distanceToFoot(worker, assignment.foot)));
            }
        } else if (assignment.foot != null && !usableSite(level, assignment, target, assignment.foot)) {
            assignment.foot = null;
        }
        if (assignment.foot == null) {
            findReachableFoot(level, state, assignment, target, now);
            if (assignment.foot == null) {
                worker.clearConstructionDestination();
                if (assignment.pendingFeet.isEmpty()) {
                    retry.failedWorkers.add(worker.getResidentId());
                    release(state, key);
                }
                return false;
            }
        }
        BlockPos foot = assignment.foot;
        worker.setConstructionHeldState(block);
        worker.setConstructionDestination(foot);
        assignment.arrived = arrived(worker, foot);
        if (assignment.arrived && worker.onGround()) {
            if (now < assignment.nextPlacementTick) return false;
            if (block.getCollisionShape(level, target).isEmpty()) return true;
            AABB targetBox = new AABB(target).deflate(0.01);
            if (!worker.getBoundingBox().intersects(targetBox)) {
                // 路人仍由 stepAside 让路，工人保持工位，避免占位消失前反复寻路。
                return level.getEntitiesOfClass(AbstractResident.class, targetBox).isEmpty();
            }
        }
        if (assignment.progress.stalled(now, Math.sqrt(distanceToFoot(worker, foot)))) {
            if (assignment.pendingFeet == null) {
                assignment.pendingFeet = orderedFeet(level, assignment, target);
                assignment.pendingFeet.remove(foot);
            }
            assignment.foot = null;
            worker.clearConstructionDestination();
        }
        return false;
    }

    private static boolean arrived(AbstractResident worker, BlockPos foot) {
        return foot != null && ConstructionCrewRules.arrived(worker.getX() - (foot.getX() + 0.5d),
                worker.getY() - foot.getY(), worker.getZ() - (foot.getZ() + 0.5d));
    }

    /** 真实方块落地后的动作、音效和一次性反馈。 */
    public static void placed(ServerLevel level, int cityId, int house, BlockPos target, BlockState state) {
        if (level == null || target == null || state == null || state.isAir()) {
            return;
        }
        ServerState serverState = state(level.getServer());
        Job key = new Job(cityId, house);
        long now = level.getGameTime();
        FeedbackKey feedback = new FeedbackKey(target.asLong(), Block.getId(state));
        Long previous = serverState.feedback.get(feedback);
        if (ConstructionCrewRules.feedbackDue(previous, now)) {
            serverState.feedback.put(feedback, now);
            level.levelEvent(2001, target, Block.getId(state));
            float pitch = 0.85f + (float) ((target.asLong() & 15L) / 15.0d) * 0.20f;
            level.playSound(null, target, state.getSoundType(level, target, null).getPlaceSound(), SoundSource.BLOCKS,
                    0.85f, pitch);
        }
        WorkerAssignment assignment = serverState.workers.get(key);
        if (assignment == null) {
            return;
        }
        if (assignment.arrived) {
            assignment.worker.getLookControl().setLookAt(target.getX() + 0.5, target.getY() + 0.5, target.getZ() + 0.5);
            assignment.worker.gesture(false);
        }
        assignment.worker.clearConstructionHeldState();
        assignment.target = null;
        assignment.pendingFeet = null;
        if (!serverState.retries.containsKey(key)) assignment.foot = null;
        assignment.nextPlacementTick = now + MIN_PLACEMENT_GAP
                + (Math.abs(assignment.worker.getId()) % (MAX_PLACEMENT_GAP - MIN_PLACEMENT_GAP + 1));
    }

    /** 一城一次外勤。缺料优先，空闲时少量备料、采矿。 */
    public static boolean gather(ServerLevel level, City city, long day, int woodCost, int stoneCost) {
        ServerState state = state(level.getServer());
        GatherState g = state.gather.computeIfAbsent(city.id, ignored -> new GatherState());
        long now = level.getGameTime();
        if (g.lastTick == now) return false;
        g.lastTick = now;
        boolean urgent = city.wood < woodCost || city.stone < stoneCost;
        boolean wood = city.wood < (urgent ? woodCost : 12);
        boolean stone = city.stone < (urgent ? stoneCost : 6);
        SimControl sim = SimHost.peek(level.getServer());
        boolean physical = sim != null && sim.usesPhysicalFood();
        boolean managed = sim != null && sim.civic().managed(city.id);
        boolean trial = physical && sim.speed() > 0 && sim.ending() == null;
        if (g.trip != null && (managed || (trial && !stillNeeded(g.trip.kind, urgent, wood, stone))
                || (physical && !trial && g.trip.worker == null) || reserved(sim, g.trip.site))) {
            g.trip.release();
            g.avoid = g.trip.site;
            g.trip = null;
        }
        if (managed) {
            if (!trial || urgent) CivicWork.stock(level, sim, city, wood, stone, urgent);
            return false;
        }
        if (trial && !urgent) return false;
        boolean housingWood = needsHousingWood(city.wood, woodCost, stoneCost);
        boolean newHousingNeed = housingWood && !g.housingWood;
        g.housingWood = housingWood;
        if (newHousingNeed) g.preferHousingWood = true;
        if (g.trip != null && ((newHousingNeed && !g.urgent) || (g.trip.housingWood && !housingWood))) {
            g.trip.release();
            g.trip = null;
        }
        if (g.trip == null) {
            if (now < g.retry && !newHousingNeed && !(urgent && !g.urgent)) return false;
            g.urgent = urgent;
            g.retry = now + HARVEST_RETRY_TICKS;
            List<SimControl.Point> centers = EntityActivation.centers(level);
            boolean local = !centers.isEmpty() && near(centers, city.x, city.z);
            if (!local && (!urgent || physical && !trial)) {
                g.retry = now + 100;
                return false;
            }
            LevelChunk center = level.getChunkSource().getChunkNow(city.x >> 4, city.z >> 4);
            if (center == null) {
                if (trial) {
                    CityBuilder.ensureWriteArea(level, city.x >> 4, city.z >> 4);
                    g.retry = now + 1;
                }
                return false;
            }
            BlockPos from = new BlockPos(city.x, center.getHeight(Heightmap.Types.WORLD_SURFACE, city.x & 15, city.z & 15) + 1, city.z);
            GatherTrip.Kind kind = gatherKind(wood, stone, urgent, g.turn, housingWood && g.preferHousingWood);
            boolean woodForHome = housingWood && kind == GatherTrip.Kind.WOOD;
            ResidentJob preferred = kind == GatherTrip.Kind.WOOD ? ResidentJob.WOODCUTTER : ResidentJob.MINER;
            AbstractResident worker = local
                    ? findWorker(level, city.id, from, centers, state, false, woodForHome, preferred, Set.of()) : null;
            if (local && worker == null) {
                if (!urgent || state.workers.keySet().stream().anyMatch(job -> job.cityId == city.id)) return false;
                if (physical || com.yumo233.worldbox.Config.RESIDENT_ENTITY_CAP.get() > 0) return false;
                local = false;
            }
            if (state.lastSurvey == now) { g.retry = now + 1; return false; }
            state.lastSurvey = now;
            g.turn++;
            if (woodForHome) g.preferHousingWood = false;
            BlockPos site = kind == GatherTrip.Kind.ORE ? HarvestSite.findOre(level, city, from, g.avoid)
                    : HarvestSite.findMaterial(level, city, kind == GatherTrip.Kind.WOOD, from, g.avoid);
            g.avoid = null;
            if (site == null || reserved(sim, site)) {
                g.avoid = site;
                g.retry = now + (urgent ? 40 : 180);
                return false;
            }
            if (!local && !centers.isEmpty() && near(centers, site.getX(), site.getZ())
                    && com.yumo233.worldbox.Config.RESIDENT_ENTITY_CAP.get() > 0) {
                worker = findWorker(level, city.id, site, centers, state, false, woodForHome, preferred, Set.of());
                if (worker == null) return false;
            }
            BlockPos foot = HarvestSite.approach(level, site, worker == null ? from : worker.blockPosition());
            if (foot == null) return false;
            g.trip = new GatherTrip(worker, kind, site, foot, level.getBlockState(site), now, woodForHome);
        }
        GatherTrip.Result result = g.trip.advance(level, city, day);
        if (result == GatherTrip.Result.WORKING) return false;
        if (result == GatherTrip.Result.FAILED) g.avoid = g.trip.site;
        g.trip.release();
        g.trip = null;
        g.retry = now + (urgent ? 16 : 120);
        return result == GatherTrip.Result.COLLECTED;
    }

    static boolean needsHousingWood(int storedWood, int woodCost, int stoneCost) {
        // 建造器传来当前缺料阶段的完整成本。大城在整地时也会先传住宅成本。
        CityBuilder.Stage house = CityBuilder.Stage.HOUSE;
        return storedWood < woodCost && woodCost == house.woodCost && stoneCost == house.stoneCost;
    }

    private static boolean stillNeeded(GatherTrip.Kind kind, boolean urgent, boolean wood, boolean stone) {
        return urgent && switch (kind) {
            case WOOD -> wood;
            case STONE -> stone;
            case ORE -> false;
        };
    }

    static GatherTrip.Kind gatherKind(boolean wood, boolean stone, boolean urgent, int turn, boolean preferHousingWood) {
        if (!urgent && ((!wood && !stone) || turn % 3 == 2)) return GatherTrip.Kind.ORE;
        return wood && (preferHousingWood || !stone || turn % 2 == 0) ? GatherTrip.Kind.WOOD : GatherTrip.Kind.STONE;
    }

    static boolean stepAside(ServerLevel level, AbstractResident resident) {
        ServerState state = STATES.get(level.getServer());
        if (state == null || resident.onSiteDuty() || resident.isSleeping() || resident.isPassenger()) return false;
        for (var job : state.workers.values()) {
            if (job.worker == resident || job.foot == null || job.target == null) continue;
            BlockPos feet = resident.blockPosition();
            if (!obstructs(feet, job)) continue;
            if (resident.hasSimTask() && !obstructs(BlockPos.containing(resident.simTargetX(), feet.getY(), resident.simTargetZ()), job)) return true;
            for (int i = 0; i < 8; i++) {
                double angle = (resident.getResidentId() + i) * Math.PI / 4;
                BlockPos away = feet.offset((int) Math.round(3 * Math.cos(angle)), 0, (int) Math.round(3 * Math.sin(angle)));
                if (!obstructs(away, job) && HarvestSite.inside(level, away) && HarvestSite.standable(level, away)) {
                    resident.setSimDestination(away.getX() + 0.5, away.getZ() + 0.5, List.of(), 1);
                    return true;
                }
            }
        }
        return false;
    }

    private static boolean obstructs(BlockPos feet, WorkerAssignment job) {
        return feet.distSqr(job.foot) <= 2 || feet.distSqr(job.target) <= 2
                || feet.distSqr(job.worker.blockPosition()) <= 1;
    }

    private static boolean isRealConstruction(ServerLevel level, int cityId, BlockState state) {
        if (state == null || state.isAir() || state.is(Blocks.CAMPFIRE) || state.is(Blocks.SOUL_CAMPFIRE)) {
            return false;
        }
        CityBuilder.Stage stage = CityBuilder.constructionStage(level.getServer(), cityId);
        return stage != CityBuilder.Stage.PLATFORM && stage != CityBuilder.Stage.CAMPFIRE;
    }

    private static AbstractResident findWorker(ServerLevel level, int cityId, BlockPos target,
                                               List<SimControl.Point> centers, ServerState serverState,
                                               boolean buildingHome, boolean gatheringForHome, ResidentJob preferred,
                                               Set<Integer> excludedWorkers) {
        var plan = buildingHome || gatheringForHome ? CityBuilder.planOf(level.getServer(), cityId) : null;
        Map<CityLayout.House, Boolean> unfinished = new HashMap<>();
        AbstractResident best = null;
        boolean bestNeedsHome = false;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (AbstractResident resident : ResidentEntityService.residentsIn(level)) {
            if (excludedWorkers.contains(resident.getResidentId()) || !available(resident, level, cityId, centers)
                    || inUse(resident, serverState)) {
                continue;
            }
            double distance = resident.distanceToSqr(target.getX() + 0.5d, resident.getY(), target.getZ() + 0.5d);
            if (resident.getJob() == preferred) distance -= 32768;
            var home = homeOf(plan, resident.getResidentId());
            boolean needsHome = gatheringForHome && home != null
                    && unfinished.computeIfAbsent(home, house -> hasMissingHomeWall(level, plan, house));
            if (buildingHome && home != null && target.getX() >= home.minX() && target.getX() <= home.maxX()
                    && target.getZ() >= home.minZ() && target.getZ() <= home.maxZ()) distance -= 65536;
            if (preferred == ResidentJob.BUILDER && resident.getResidentId() == serverState.lastBuilder.getOrDefault(cityId, -1)) distance += 65536;
            boolean closer = distance < bestDistance || (distance == bestDistance && best != null
                    && resident.getResidentId() < best.getResidentId());
            if ((needsHome && !bestNeedsHome) || (needsHome == bestNeedsHome && closer)) {
                bestNeedsHome = needsHome;
                bestDistance = distance;
                best = resident;
            }
        }
        return best;
    }

    private static boolean hasMissingHomeWall(ServerLevel level, CityLayout.Plan plan, CityLayout.House home) {
        int y = home.floorY() + 1;
        // 检查规划中的临街一面，帐篷和没有放门的住宅模板也适用。
        boolean alongX = home.doorFacing().getStepZ() != 0;
        for (int i = 0; i < home.size(); i++) {
            int x = alongX ? home.minX() + i : home.doorX();
            int z = alongX ? home.doorZ() : home.minZ() + i;
            BlockState expected = plan.at(x, y, z);
            if (expected == null || expected.isAir()) continue;
            LevelChunk chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
            if (chunk != null && !chunk.getBlockState(new BlockPos(x, y, z)).is(expected.getBlock())) return true;
        }
        return false;
    }

    // 住户与回家路线使用同一套分配，房屋数量变化时重新分配。
    static CityLayout.House homeOf(CityLayout.Plan plan, int residentId) {
        if (plan == null || plan.houses().isEmpty()) return null;
        return plan.house(Math.floorMod(residentId - 1, plan.houses().size()));
    }

    static boolean employs(ServerLevel level, AbstractResident resident) {
        ServerState state = STATES.get(level.getServer());
        return state != null && inUse(resident, state);
    }

    private static boolean reserved(SimControl sim, BlockPos pos) {
        return sim != null && sim.civic().reserved(pos.getX(), pos.getZ());
    }

    private static boolean inUse(AbstractResident candidate, ServerState state) {
        for (GatherState gather : state.gather.values()) {
            if (gather.trip != null && gather.trip.worker == candidate) return true;
        }
        for (WorkerAssignment assignment : state.workers.values()) {
            if (assignment.worker == candidate) {
                return true;
            }
        }
        return false;
    }

    private static BlockPos safeFoot(ServerLevel level, AbstractResident worker, BlockPos target) {
        return workFeet(level, target).stream().min(Comparator.comparingDouble(feet -> distanceToFoot(worker, feet)))
                .orElse(null);
    }

    private static List<BlockPos> workFeet(ServerLevel level, BlockPos target) {
        List<BlockPos> candidates = new ArrayList<>();
        // 屋顶边沿可能悬在斜坡上。按手部到方块近面的距离选工位，允许站在檐外或上坡侧。
        for (int dx = -4; dx <= 4; dx++) {
            for (int dz = -4; dz <= 4; dz++) {
                for (int dy = -6; dy <= 1; dy++) {
                    BlockPos feet = target.offset(dx, dy, dz);
                    if (usableFoot(level, target, feet)) candidates.add(feet);
                }
            }
        }
        return candidates;
    }

    private static boolean usableFoot(ServerLevel level, BlockPos target, BlockPos foot) {
        if (foot == null) return false;
        int dx = Math.abs(foot.getX() - target.getX());
        int dz = Math.abs(foot.getZ() - target.getZ());
        int dy = foot.getY() - target.getY();
        return inWorkReach(dx, dy, dz) && HarvestSite.inside(level, foot) && HarvestSite.standable(level, foot);
    }

    static boolean inWorkReach(int dx, int dy, int dz) {
        double x = Math.max(0, Math.abs(dx) - 0.5);
        double z = Math.max(0, Math.abs(dz) - 0.5);
        double y = Math.max(0, Math.abs(dy + 1.0) - 0.5);
        return (dx != 0 || dz != 0) && Math.abs(dx) <= 4 && Math.abs(dz) <= 4 && dy >= -6 && dy <= 1
                && x * x + y * y + z * z <= 25.0;
    }

    private static double distanceToFoot(AbstractResident worker, BlockPos foot) {
        return worker.distanceToSqr(foot.getX() + 0.5d, foot.getY(), foot.getZ() + 0.5d);
    }

    /** 屋顶按整栋装配。必须由工匠走到本栋墙边，不能要求先爬上还没铺好的屋顶。 */
    private static CityLayout.House roofSite(ServerLevel level, int cityId, BlockPos target) {
        var plan = CityBuilder.planOf(level.getServer(), cityId);
        if (plan == null) return null;
        for (var h : plan.houses()) {
            if (target.getY() >= h.floorY() + 3 && target.getX() >= h.minX() && target.getX() <= h.maxX()
                    && target.getZ() >= h.minZ() && target.getZ() <= h.maxZ()) return h;
        }
        return null;
    }

    private static boolean usableSite(ServerLevel level, WorkerAssignment job, BlockPos target, BlockPos foot) {
        if (foot == null) return false;
        if (usableFoot(level, target, foot)) return true;
        return job.roofSite != null && atWall(job.roofSite, foot)
                && HarvestSite.inside(level, foot) && HarvestSite.standable(level, foot);
    }

    static boolean atWall(CityLayout.House h, BlockPos foot) {
        int dx = Math.max(h.minX() - foot.getX(), foot.getX() - h.maxX());
        int dz = Math.max(h.minZ() - foot.getZ(), foot.getZ() - h.maxZ());
        return Math.max(dx, dz) == 1 && Math.abs(foot.getY() - h.floorY()) <= 3;
    }

    private static ArrayDeque<BlockPos> orderedFeet(ServerLevel level, WorkerAssignment job, BlockPos target) {
        AbstractResident worker = job.worker;
        var candidates = workFeet(level, target);
        var h = job.roofSite;
        if (h != null) {
            for (int x = h.minX() - 1; x <= h.maxX() + 1; x++) {
                for (int z = h.minZ() - 1; z <= h.maxZ() + 1; z++) {
                    if (x >= h.minX() && x <= h.maxX() && z >= h.minZ() && z <= h.maxZ()) continue;
                    for (int y = h.floorY() - 3; y <= h.floorY() + 3; y++) {
                        BlockPos foot = new BlockPos(x, y, z);
                        if (usableSite(level, job, target, foot) && !candidates.contains(foot)) candidates.add(foot);
                    }
                }
            }
        }
        // 等距时沿用固定坐标遍历顺序。
        candidates.sort(Comparator.comparingDouble(feet -> distanceToFoot(worker, feet)));
        return new ArrayDeque<>(candidates);
    }

    private static void findReachableFoot(ServerLevel level, ServerState state, WorkerAssignment job,
                                          BlockPos target, long now) {
        if (job.pendingFeet == null) job.pendingFeet = orderedFeet(level, job, target);
        if (!job.worker.onGround() && !job.worker.isInWater()) return;
        int probes = 0;
        while (!job.pendingFeet.isEmpty() && probes < PATHS_PER_WORKER_TICK) {
            BlockPos foot = job.pendingFeet.peekFirst();
            if (!usableSite(level, job, target, foot)) {
                job.pendingFeet.removeFirst();
                continue;
            }
            if (!job.worker.onGround() || !foot.equals(job.worker.blockPosition())) {
                if (!beyondVanillaPathBudget(job.worker, foot)) {
                    if (!state.tryPathProbe(now)) return;
                    probes++;
                    var path = job.worker.getNavigation().createPath(foot, 0);
                    if (path == null || !path.canReach()) {
                        job.pendingFeet.removeFirst();
                        continue;
                    }
                }
            }
            job.pendingFeet.removeFirst();
            job.foot = foot;
            job.progress.start(now, Math.sqrt(distanceToFoot(job.worker, foot)));
            return;
        }
    }

    /**
     * 原版 createPath(foot, 0) 只按 FOLLOW_RANGE 限制可走的距离：超出预算时返回空路径或截断路径，
     * 不能据此判定远处的脚位不可达（同 HuntReturn.canReach）。远处直接交给逐段导航，
     * 真走不到时由 FootProgress.stalled 在 FOOT_STALL_TICKS 后换下一个候选。
     */
    private static boolean beyondVanillaPathBudget(AbstractResident worker, BlockPos foot) {
        double range = Math.min(24.0, worker.getAttributeValue(net.minecraft.world.entity.ai.attributes.Attributes.FOLLOW_RANGE));
        return worker.blockPosition().distManhattan(foot) >= range;
    }

    /** 城消失、暂停、离开近景或队列耗尽时，归还居民的移动目标。 */
    public static void finishTick(ServerLevel level, boolean running) {
        ServerState state = STATES.get(level.getServer());
        if (state == null) return;
        long tick = level.getGameTime();
        state.gather.entrySet().removeIf(entry -> {
            GatherState g = entry.getValue();
            if (running && g.lastTick == tick) return false;
            if (g.trip != null) g.trip.release();
            state.lastBuilder.remove(entry.getKey());
            return true;
        });
        state.workers.entrySet().removeIf(entry -> {
            WorkerAssignment assignment = entry.getValue();
            // 两条住宅队列共用帧预算，偶尔没轮到时保住行进和候选脚位。
            boolean stillActive = assignment.lastSeen == tick || (assignment.target != null
                    && state.retries.containsKey(entry.getKey()) && tick - assignment.lastSeen <= WORKER_TICK_GRACE);
            if (running && stillActive && assignment.worker.canWorkConstruction()) return false;
            assignment.worker.clearConstructionDestination();
            return true;
        });
        state.retries.values().removeIf(retry -> !running || tick - retry.lastSeen > WORKER_RETRY_TICKS);
        long now = level.getGameTime();
        state.feedback.entrySet().removeIf(entry -> ConstructionCrewRules.feedbackDue(entry.getValue(), now));
    }

    /** 地块退出使用，归还这座城的施工与采集工人。 */
    public static void releaseCity(MinecraftServer server, int cityId) {
        ServerState state = STATES.get(server);
        if (state == null) return;
        state.workers.entrySet().removeIf(entry -> {
            if (entry.getKey().cityId != cityId) return false;
            entry.getValue().worker.clearConstructionDestination();
            return true;
        });
        GatherState gather = state.gather.remove(cityId);
        if (gather != null && gather.trip != null) gather.trip.release();
        state.lastBuilder.remove(cityId);
        state.retries.keySet().removeIf(job -> job.cityId == cityId);
    }

    /** 重开对局时会复用城市编号，旧层的工人和采集节拍一并丢弃。 */
    public static void reset(MinecraftServer server) {
        ServerState state = STATES.remove(server);
        if (state != null) {
            state.workers.values().forEach(assignment -> assignment.worker.clearConstructionDestination());
            state.gather.values().forEach(g -> { if (g.trip != null) g.trip.release(); });
        }
    }

    private static boolean available(AbstractResident worker, ServerLevel level, int cityId, List<SimControl.Point> centers) {
        if (worker.level() != level || worker.getCityId() != cityId || !worker.canWorkConstruction()) return false;
        SimControl sim = SimHost.peek(level.getServer());
        if (sim != null && sim.usesPhysicalFood()) {
            if (worker.isSeekingMeal() || worker.getActivity() == ResidentActivity.EATING) return false;
            if (ResidentRoutine.homeTime(sim, level.getDayTime(), worker.getResidentId())) return false;
        }
        return !MineLabour.reserved(sim, worker.getResidentId())
                && near(centers, worker.getX(), worker.getZ());
    }

    private static void release(ServerState state, Job key) {
        WorkerAssignment assignment = state.workers.remove(key);
        if (assignment != null) {
            assignment.worker.clearConstructionDestination();
        }
    }

    private static boolean near(List<SimControl.Point> centers, double x, double z) {
        return EntityActivation.distanceSquared(centers, x, z) <= activeRadiusSquared();
    }

    private static ServerState state(MinecraftServer server) {
        return STATES.computeIfAbsent(server, ignored -> new ServerState());
    }

    private static final class ServerState {
        long lastSurvey = Long.MIN_VALUE;
        long pathProbeTick = Long.MIN_VALUE;
        int pathProbes;
        final Map<Integer, Integer> lastBuilder = new HashMap<>();
        boolean gathering(int city) {
            GatherState g = gather.get(city);
            return g != null && g.trip != null;
        }
        final Map<Job, WorkerAssignment> workers = new HashMap<>();
        final Map<Job, WorkerRetry> retries = new HashMap<>();
        final Map<FeedbackKey, Long> feedback = new HashMap<>();
        final Map<Integer, GatherState> gather = new HashMap<>();

        boolean tryPathProbe(long now) {
            if (pathProbeTick != now) {
                pathProbeTick = now;
                pathProbes = 0;
            }
            if (pathProbes >= PATHS_PER_SERVER_TICK) return false;
            pathProbes++;
            return true;
        }
    }

    private static final class WorkerAssignment {
        final AbstractResident worker;
        BlockPos target;
        BlockPos foot;
        ArrayDeque<BlockPos> pendingFeet;
        CityLayout.House roofSite;
        final FootProgress progress = new FootProgress();
        boolean arrived;
        long assignedAt;
        long lastSeen;
        long nextPlacementTick;

        WorkerAssignment(AbstractResident worker) {
            this.worker = worker;
        }
    }

    static final class WorkerRetry {
        final Set<Integer> failedWorkers = new HashSet<>();
        BlockPos target;
        long lastSeen;
        long nextAttempt;

        void see(BlockPos target, long now) {
            lastSeen = now;
            if (target.equals(this.target)) return;
            this.target = target.immutable();
            failedWorkers.clear();
            nextAttempt = now;
        }

        void pause(long now) {
            failedWorkers.clear();
            nextAttempt = now + WORKER_RETRY_TICKS;
        }
    }

    static final class FootProgress {
        private double bestDistance;
        private long lastProgress;

        void start(long now, double distance) {
            bestDistance = distance;
            lastProgress = now;
        }

        boolean stalled(long now, double distance) {
            // 需要接近半格才续期，原地晃动或登不上高台不会无限占住工位。
            if (distance <= bestDistance - 0.5d) start(now, distance);
            return now - lastProgress >= FOOT_STALL_TICKS;
        }
    }

    private static final class GatherState {
        long lastTick = Long.MIN_VALUE;
        long retry;
        int turn;
        boolean urgent;
        boolean housingWood;
        boolean preferHousingWood;
        BlockPos avoid;
        GatherTrip trip;
    }

    private record Job(int cityId, int house) {}
    private record FeedbackKey(long pos, int stateId) {}
}
