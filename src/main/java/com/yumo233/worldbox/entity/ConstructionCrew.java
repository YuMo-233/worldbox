package com.yumo233.worldbox.entity;

import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentJob;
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
            return true;
        }
        WorkerAssignment assignment = serverState.workers.get(key);
        if (assignment != null && !available(assignment.worker, level, cityId, centers)) {
            release(serverState, key);
            assignment = null;
        }
        if (assignment == null) {
            AbstractResident worker = findWorker(level, cityId, target, centers, serverState, house >= 0, false, ResidentJob.BUILDER);
            if (worker == null) {
                // 邻栋或采集占用了唯一居民时，等待空闲，不让方块自行冒出来。
                return !physical && serverState.workers.keySet().stream().noneMatch(other -> other.cityId == cityId)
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
        } else if (assignment.foot == null ? physical : !HarvestSite.standable(level, assignment.foot)) {
            assignment.foot = safeFoot(level, worker, target);
        }
        BlockPos foot = assignment.foot;
        assignment.arrived = foot != null && ConstructionCrewRules.arrived(worker.getX() - (foot.getX() + 0.5d),
                worker.getY() - foot.getY(), worker.getZ() - (foot.getZ() + 0.5d));
        boolean ready = physical ? assignment.arrived && worker.onGround() && now >= assignment.nextPlacementTick
                : ConstructionCrewRules.readyToPlace(foot != null, assignment.arrived, now,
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
        if (assignment.arrived) assignment.worker.gesture(false);
        assignment.worker.clearConstructionHeldState();
        assignment.target = null;
        assignment.foot = null;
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
                    ? findWorker(level, city.id, from, centers, state, false, woodForHome, preferred) : null;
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
                worker = findWorker(level, city.id, site, centers, state, false, woodForHome, preferred);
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
                                               boolean buildingHome, boolean gatheringForHome, ResidentJob preferred) {
        var plan = buildingHome || gatheringForHome ? CityBuilder.planOf(level.getServer(), cityId) : null;
        Map<CityLayout.House, Boolean> unfinished = new HashMap<>();
        AbstractResident best = null;
        boolean bestNeedsHome = false;
        double bestDistance = Double.POSITIVE_INFINITY;
        for (AbstractResident resident : ResidentEntityService.residentsIn(level)) {
            if (!available(resident, level, cityId, centers) || inUse(resident, serverState)) {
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
            if ((needsHome && !bestNeedsHome) || (needsHome == bestNeedsHome && distance < bestDistance)) {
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
        long tick = level.getGameTime();
        state.gather.entrySet().removeIf(entry -> {
            GatherState g = entry.getValue();
            if (running && g.lastTick == tick) return false;
            if (g.trip != null) g.trip.release();
            state.lastBuilder.remove(entry.getKey());
            return true;
        });
        state.workers.entrySet().removeIf(entry -> {
            AbstractResident worker = entry.getValue().worker;
            if (running && entry.getValue().lastSeen == tick && worker.canWorkConstruction()) return false;
            worker.clearConstructionDestination();
            return true;
        });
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
        return worker.level() == level && worker.getCityId() == cityId && worker.canWorkConstruction()
                && !MineLabour.reserved(SimHost.peek(level.getServer()), worker.getResidentId())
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
        final Map<Integer, Integer> lastBuilder = new HashMap<>();
        boolean gathering(int city) {
            GatherState g = gather.get(city);
            return g != null && g.trip != null;
        }
        final Map<Job, WorkerAssignment> workers = new HashMap<>();
        final Map<FeedbackKey, Long> feedback = new HashMap<>();
        final Map<Integer, GatherState> gather = new HashMap<>();
    }

    private static final class WorkerAssignment {
        final AbstractResident worker;
        BlockPos target;
        BlockPos foot;
        boolean arrived;
        long assignedAt;
        long lastSeen;
        long nextPlacementTick;

        WorkerAssignment(AbstractResident worker) {
            this.worker = worker;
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
