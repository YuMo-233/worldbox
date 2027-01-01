package com.yumo233.worldbox.entity;

import java.util.Comparator;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicSites.Mine;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.SimControl;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;

/** 矿场施工与居民移动、采料和采矿交仓的对接。 */
public final class MineLabour {
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("worldbox_mine_works", Comparator.comparingLong(ChunkPos::toLong), 60);
    private static final Direction[] OPENINGS = {Direction.NORTH, Direction.EAST, Direction.SOUTH, Direction.WEST};
    private static final Map<SimControl, Set<Integer>> RESERVED = new WeakHashMap<>();
    private final CivicJob route = new CivicJob();
    private AbstractResident visibleWorker;
    private int blockedTicks;
    private int lastWorker;

    public static boolean reserved(SimControl sim, int residentId) {
        Set<Integer> workers = RESERVED.get(sim);
        return workers != null && workers.contains(residentId);
    }

    public static boolean validCity(SimControl sim, City city) {
        return CivicWork.validCity(sim, city);
    }

    public static void requestMaterials(ServerLevel level, SimControl sim, City city, boolean wood, boolean stone) {
        CivicWork.stock(level, sim, city, wood, stone, true);
    }

    public static void loadSite(ServerLevel level, City city, BlockPos base) {
        if (level.getGameTime() % 10 != 0) return;
        int sections = Math.max(1, Math.ceilDiv(Math.max(Math.abs(base.getX() - city.x),
                Math.abs(base.getZ() - city.z)), 24));
        for (int i = 0; i <= sections; i++) {
            int x = city.x + (base.getX() - city.x) * i / sections;
            int z = city.z + (base.getZ() - city.z) * i / sections;
            ChunkPos chunk = new ChunkPos(x >> 4, z >> 4);
            level.getChunkSource().addRegionTicket(TICKET, chunk, 2, chunk);
        }
    }

    public static String checkSite(ServerLevel level, SimControl sim, City city, Mine mine,
                                   BlockPos base, BlockPos target) {
        if (!HarvestSite.inside(level, base) || !HarvestSite.inside(level, target)) return "工棚用地已超出棋盘。";
        BlockPos ground = new BlockPos(target.getX(), base.getY(), target.getZ());
        BlockState floor = HarvestSite.state(level, ground);
        if (floor == null) return "等候工地区块加载。";
        if (!floor.getFluidState().isEmpty() || floor.is(Blocks.MAGMA_BLOCK)
                || !floor.isFaceSturdy(level, ground, Direction.UP)) return "工棚地面有变化，等待恢复安全的地面。";
        if (sim.foreignProtected(mine.owner, mine.x, mine.z) || sim.foreignProtected(mine.owner, target.getX(), target.getZ())
                || sim.armies().stream().anyMatch(army -> army.polityId != mine.owner && army.strength > 0
                        && (army.x == mine.x && army.z == mine.z
                        || Math.abs(army.x - mine.baseX) <= 2 && Math.abs(army.z - mine.baseZ) <= 2))) {
            return "矿点或施工格目前受别国保护或占据。";
        }
        var harvest = new HarvestSite.Survey(level, city, sim);
        var ownPlan = CityBuilder.planOf(level.getServer(), city.id);
        if (!harvest.unclaimed(target) || ownPlan != null && ownPlan.at(target.getX(), target.getY(), target.getZ()) != null) {
            return "施工格已有其他用途。";
        }
        return "";
    }

    public boolean ready(ServerLevel level, SimControl sim, City city, Mine mine, BlockPos base,
                         BlockPos target, BlockState state) {
        if (route.worker == 0 && CivicPresence.nearPlayer(level, target.getX() + 0.5, target.getZ() + 0.5)
                && ResidentEntityService.residentsIn(level).stream().anyMatch(entity -> entity.getCityId() == city.id
                        && entity.canWorkConstruction() && !reserved(sim, entity.getResidentId())
                        && CivicPresence.nearPlayer(level, entity.getX(), entity.getZ()))) {
            return ConstructionCrew.assign(level, city.id, -mine.id - 1, target, state, EntityActivation.centers(level));
        }
        BlockPos foot = base.relative(OPENINGS[mine.turn], 3).above();
        if (!HarvestSite.standable(level, foot) || sim.foreignProtected(mine.owner, foot.getX(), foot.getZ())) {
            release(sim);
            return false;
        }
        Resident person = sim.resident(route.worker);
        if (!available(level, sim, city, person)) {
            release(sim);
            person = start(level, sim, city, target);
            if (person == null) return false;
        }
        AbstractResident entity = CivicPresence.live(level, sim, person);
        if (entity != null) {
            visibleWorker = entity;
            route.lastX = entity.getX();
            route.lastY = entity.getY();
            route.lastZ = entity.getZ();
            entity.setConstructionHeldState(state);
            entity.setConstructionDestination(foot);
            if (entity.onGround() && ConstructionCrewRules.arrived(entity.getX() - foot.getX() - 0.5,
                    entity.getY() - foot.getY(), entity.getZ() - foot.getZ() - 0.5)) {
                blockedTicks = 0;
                return true;
            }
            if (++blockedTicks >= 160) release(sim);
            return false;
        }
        if (visibleWorker != null) {
            visibleWorker = null;
            BlockPos departure = CivicRemoteRoute.departure(level, sim, city, person);
            if (departure == null || !CivicRemoteRoute.place(sim, city, person, route, departure, ResidentActivity.SEEKING_WORK)) {
                release(sim);
                return false;
            }
        }
        if (CivicPresence.nearPlayer(level, route.lastX, route.lastZ)) return false;
        var movement = CivicRemoteRoute.move(level, sim, city, person, route, foot,
                ResidentActivity.SEEKING_WORK, sim.speed());
        if (movement == CivicRemoteRoute.Movement.BLOCKED) {
            blockedTicks += sim.speed();
            if (blockedTicks >= 40) release(sim);
            return false;
        }
        if (movement != CivicRemoteRoute.Movement.ARRIVED) return false;
        blockedTicks = 0;
        return CivicRemoteRoute.place(sim, city, person, route, foot, ResidentActivity.BUILDING);
    }

    private boolean available(ServerLevel level, SimControl sim, City city, Resident person) {
        if (!CivicLabour.eligible(sim, city, person) || CivicPresence.assigned(sim, person.id)
                || FoodOrder.busyHunter(sim, person.id)) return false;
        AbstractResident entity = CivicPresence.live(level, sim, person);
        return entity == null || entity.canWorkConstruction() && !entity.resting() && !entity.fleeing()
                && !ConstructionCrew.employs(level, entity) && (!entity.onSiteDuty() || entity == visibleWorker);
    }

    private Resident start(ServerLevel level, SimControl sim, City city, BlockPos target) {
        route.cityId = city.id;
        route.owner = city.polityId;
        var candidates = sim.residentsOf(city.id).stream().filter(person -> available(level, sim, city, person)
                        && !reserved(sim, person.id))
                .sorted(Comparator.comparing((Resident person) -> person.id == lastWorker)
                        .thenComparingDouble(person -> Math.hypot(sim.nearby().residentX(city, person) - target.getX(),
                                sim.nearby().residentZ(city, person) - target.getZ())).thenComparingInt(person -> person.id)).toList();
        for (Resident person : candidates) {
            AbstractResident entity = CivicPresence.live(level, sim, person);
            if (entity == null) {
                double x = sim.nearby().residentX(city, person);
                double z = sim.nearby().residentZ(city, person);
                if (CivicPresence.nearPlayer(level, x, z)) continue;
                BlockPos departure = CivicRemoteRoute.departure(level, sim, city, person);
                if (departure == null || !CivicRemoteRoute.place(sim, city, person, route, departure, ResidentActivity.SEEKING_WORK)) continue;
            }
            route.worker = person.id;
            RESERVED.computeIfAbsent(sim, ignored -> new HashSet<>()).add(person.id);
            return person;
        }
        return null;
    }

    public void release(SimControl sim) {
        if (route.worker == 0) return;
        if (visibleWorker != null) {
            visibleWorker.clearConstructionDestination();
            visibleWorker = null;
        }
        Set<Integer> workers = RESERVED.get(sim);
        if (workers != null) workers.remove(route.worker);
        if (!CivicPresence.assigned(sim, route.worker) && !FoodOrder.busyHunter(sim, route.worker)) {
            CivicRemoteRoute.release(sim, route);
        }
        lastWorker = route.worker;
        route.worker = 0;
        blockedTicks = 0;
    }

    public void placed(ServerLevel level, City city, Mine mine, BlockPos target, BlockState state) {
        if (visibleWorker != null) {
            visibleWorker.gesture(false);
            visibleWorker.clearConstructionHeldState();
        }
        ConstructionCrew.placed(level, city.id, -mine.id - 1, target, state);
    }

    public static void dispatchOre(ServerLevel level, SimControl sim, City city, Mine mine) {
        var book = sim.civic();
        var town = book.manage(city);
        int previousJob = mine.jobId;
        CivicJob job = boundJob(sim, mine);
        if (town.stopOre) {
            stopBoundJob(level, sim, mine);
            mine.issue = "工棚已完工，遵照停采令。";
            return;
        }
        if (job != null) {
            mine.issue = CivicWork.describe(job);
            return;
        }
        if (previousJob != 0) {
            mine.issue = "工棚已完工，核对下一趟矿工安排。";
            return;
        }
        if (!town.industry || city.food < 2L * CivicFood.dailyNeed(city)) {
            mine.issue = "工棚已完工，等待城里恢复采矿安排。";
            return;
        }
        for (var other : book.jobs()) {
            if (other.active() && other.cityId == city.id && other.owner == city.polityId && other.kind == CivicJob.Kind.ORE) {
                mine.issue = "工棚已完工，居民先执行已安排的采矿工单。";
                return;
            }
        }
        if (sim.foreignProtected(mine.owner, mine.x, mine.z)) {
            mine.issue = "已绑定的露头进入别国保护范围。";
            return;
        }
        if (!level.hasChunkAt(new BlockPos(mine.x, mine.baseY, mine.z))) {
            ChunkPos chunk = new ChunkPos(mine.x >> 4, mine.z >> 4);
            level.getChunkSource().addRegionTicket(TICKET, chunk, 2, chunk);
            mine.issue = "工棚已完工，等候矿脉区块加载。";
            return;
        }
        CivicArea area = new CivicArea("POINT", mine.x, mine.z, mine.x, mine.z);
        var probe = new CivicJob();
        probe.cityId = city.id;
        probe.owner = city.polityId;
        probe.kind = CivicJob.Kind.ORE;
        probe.area = area;
        probe.automatic = true;
        if (!CivicHarvest.locate(level, sim, city, probe)) {
            mine.issue = probe.reason;
            return;
        }
        try {
            job = CivicWork.enqueue(sim, city, CivicJob.Kind.ORE, area, true, true, "");
            mine.jobId = job.id;
            mine.issue = CivicWork.describe(job);
        } catch (IllegalArgumentException unavailable) {
            mine.issue = unavailable.getMessage();
        }
    }

    public static void stopBoundJob(ServerLevel level, SimControl sim, Mine mine) {
        CivicJob job = boundJob(sim, mine);
        if (job == null || !job.automatic) return;
        if (job.hasCargo()) {
            job.stopAfterDelivery = true;
            return;
        }
        AbstractResident worker = CivicPresence.live(level, sim, sim.resident(job.worker));
        if (worker != null) CivicLabour.release(worker);
        CivicRemoteRoute.release(sim, job);
        sim.civic().close(job, false, "矿场已停采。");
        mine.jobId = 0;
    }

    private static CivicJob boundJob(SimControl sim, Mine mine) {
        if (mine.jobId == 0) return null;
        for (var job : sim.civic().jobs()) {
            if (job.id == mine.jobId && job.active() && job.kind == CivicJob.Kind.ORE
                    && job.cityId == mine.cityId && job.owner == mine.owner && job.area.point()
                    && job.area.contains(mine.x, mine.z)) return job;
        }
        mine.jobId = 0;
        return null;
    }
}
