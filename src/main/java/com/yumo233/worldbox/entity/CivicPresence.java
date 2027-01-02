package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.FishingOrder;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

/** 轮换实地区块。镜头边的工人才需要占用居民真身名额。 */
final class CivicPresence {
    private static final int REFRESH_TICKS = 5;
    private static final int SURVEY_TICKS = 80;
    // 两座城同时抢收时，每城可有三名农民和一名备料工并行。区块请求按位置合并。
    static final int WORKER_LIMIT = 8;
    private static final int CITY_LIMIT = 2;
    private static final int CITY_DISTANCE = 3;
    private static final int SITE_DISTANCE = 2;
    private static final int ROUTE_SPACING = 24;
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("worldbox_civic_presence", Comparator.comparingLong(ChunkPos::toLong), 20);
    private static final Map<ServerLevel, Plan> PLANS = new WeakHashMap<>();

    record Slot(Resident resident, double x, double y, double z, boolean worker) {}

    private record FishingWorker(FishingOrder order, Slot slot, boolean urgent) {}

    private record Plan(Map<Integer, Slot> slots, Map<ChunkPos, Integer> tickets,
                        Set<Integer> cities, Set<Integer> jobs, Map<Integer, Long> slotSince) {}

    private CivicPresence() {}

    static void stop(ServerLevel level) {
        var previous = PLANS.remove(level);
        if (previous != null) refreshTickets(level, previous.tickets(), Map.of());
    }

    static void tick(ServerLevel level, SimControl sim) {
        Plan previous = PLANS.get(level);
        long now = level.getServer().getTickCount();
        if (previous != null && now % REFRESH_TICKS != 0) return;

        Map<Integer, Slot> slots = new LinkedHashMap<>();
        Map<Integer, Slot> emptyWorkers = new LinkedHashMap<>();
        Map<ChunkPos, Integer> tickets = new LinkedHashMap<>();
        Set<Integer> working = new LinkedHashSet<>();
        int cap = Config.RESIDENT_ENTITY_CAP.get();
        List<City> towns = sim.cities().stream().filter(city -> CivicWork.validCity(sim, city))
                .sorted(Comparator.comparingInt(city -> city.id)).toList();
        List<CivicJob> jobs = sim.civic().jobs().stream().filter(CivicJob::active)
                .filter(job -> {
                    City city = sim.city(job.cityId);
                    return CivicWork.validCity(sim, city) && city.polityId == job.owner;
                })
                .sorted(Comparator.comparingInt(CivicBook::dispatchPriority).thenComparingInt(job -> job.id))
                .toList();
        for (CivicJob job : jobs) {
            if (working.size() >= WORKER_LIMIT) break;
            City city = sim.city(job.cityId);
            Resident resident = sim.resident(job.worker);
            if (!job.assigned() || !CivicLabour.eligible(sim, city, resident)) continue;
            Slot slot = workerSlot(sim, city, resident, job);
            working.add(job.id);
            routeTickets(tickets, city, slot, job);
            if (slots.size() < cap && nearPlayer(level, slot.x(), slot.z())) {
                if (job.hasCargo()) slots.put(resident.id, slot);
                else emptyWorkers.put(resident.id, slot);
            }
        }
        List<FishingWorker> fishing = fishingWorkers(level, sim, towns);
        fishing.stream().limit(WORKER_LIMIT).forEach(worker -> fishingTickets(tickets, worker));
        int huntCap = Math.min(cap, WORKER_LIMIT);
        addHuntSlots(level, sim, towns, slots, tickets, huntCap, true);
        addFishingSlots(level, fishing, slots, tickets, huntCap, true);
        addHuntSlots(level, sim, towns, slots, tickets, huntCap, false);
        addFishingSlots(level, fishing, slots, tickets, huntCap, false);
        for (var entry : emptyWorkers.entrySet()) {
            if (slots.size() >= cap) break;
            slots.putIfAbsent(entry.getKey(), entry.getValue());
        }

        long period = now / SURVEY_TICKS;
        Set<Integer> cities = new LinkedHashSet<>();
        if (!towns.isEmpty()) {
            int groups = Math.ceilDiv(towns.size(), CITY_LIMIT);
            long surveyRound = period / groups;
            int start = Math.floorMod(period, groups) * CITY_LIMIT;
            for (int i = start; i < Math.min(start + CITY_LIMIT, towns.size()); i++) {
                City city = towns.get(i);
                cities.add(city.id);
                addTicket(tickets, city.x, city.z, CITY_DISTANCE);
                survey(tickets, city, CivicArea.near(city), surveyRound);
                for (var farm : CityBuilder.farmSlotsOf(level.getServer(), city.id)) {
                    int x = (farm.minX() + farm.maxX()) / 2;
                    int z = (farm.minZ() + farm.maxZ()) / 2;
                    addTicket(tickets, x, z, SITE_DISTANCE);
                    corridorTickets(tickets, city.x, city.z, x, z);
                }
                var targeted = jobs.stream().filter(job -> job.cityId == city.id && !job.assigned())
                        .filter(job -> job.locked || !"NEAR".equals(job.area.source())).toList();
                if (!targeted.isEmpty()) {
                    var job = targeted.get(Math.floorMod(surveyRound, targeted.size()));
                    if (job.locked) addTicket(tickets, job.x, job.z, SITE_DISTANCE);
                    else survey(tickets, city, job.area, surveyRound / targeted.size());
                }
            }
        }
        refreshTickets(level, previous == null ? Map.of() : previous.tickets(), tickets);
        Map<Integer, Long> slotSince = new LinkedHashMap<>();
        for (int id : slots.keySet()) {
            if (sim.civic().worker(id) != null || fishingWorker(sim, sim.resident(id)) != null) {
                slotSince.put(id, previous == null ? now : previous.slotSince().getOrDefault(id, now));
            }
        }
        PLANS.put(level, new Plan(slots, tickets, cities, working, slotSince));
    }

    private static void addHuntSlots(ServerLevel level, SimControl sim, List<City> towns, Map<Integer, Slot> slots,
                                     Map<ChunkPos, Integer> tickets, int cap, boolean returning) {
        for (City city : towns) {
            if (slots.size() >= cap) break;
            int worker = huntWorker(sim, city, returning);
            if (worker == 0) continue;
            Resident resident = sim.resident(worker);
            if (!CivicLabour.eligible(sim, city, resident)) continue;
            Slot slot = huntSlot(level, sim, city, resident, returning);
            if (nearFoodWorker(level, slot.x(), slot.z())) {
                addTicket(tickets, slot.x(), slot.z(), CITY_DISTANCE);
                slots.put(resident.id, slot);
            }
        }
    }

    private static List<FishingWorker> fishingWorkers(ServerLevel level, SimControl sim, List<City> towns) {
        List<FishingWorker> workers = new ArrayList<>();
        for (City city : towns) {
            FishingOrder order = fishingOrder(sim, city);
            if (order == null || order.owner() != city.polityId) continue;
            Resident resident = sim.resident(order.worker());
            if (!CivicLabour.eligible(sim, city, resident)) continue;
            var town = sim.civic().town(city.id);
            boolean urgent = city.food < CivicFood.dailyNeed(city) || town != null && town.relief;
            workers.add(new FishingWorker(order, fishingSlot(level, sim, resident, order), urgent));
        }
        workers.sort(Comparator.comparing(FishingWorker::urgent).reversed());
        return workers;
    }

    private static void addFishingSlots(ServerLevel level, List<FishingWorker> workers, Map<Integer, Slot> slots,
                                        Map<ChunkPos, Integer> tickets, int cap, boolean urgent) {
        for (FishingWorker worker : workers) {
            if (slots.size() >= cap) break;
            Slot slot = worker.slot();
            if (worker.urgent() != urgent || !nearFoodWorker(level, slot.x(), slot.z())) continue;
            slots.putIfAbsent(slot.resident().id, slot);
            fishingTickets(tickets, worker);
        }
    }

    private static void fishingTickets(Map<ChunkPos, Integer> tickets, FishingWorker worker) {
        Slot slot = worker.slot();
        FishingOrder order = worker.order();
        addTicket(tickets, slot.x(), slot.z(), CITY_DISTANCE);
        addTicket(tickets, order.waterX(), order.waterZ(), SITE_DISTANCE);
        corridorTickets(tickets, slot.x(), slot.z(), order.bankX(), order.bankZ());
    }

    static FishingOrder fishingWorker(SimControl sim, Resident resident) {
        if (resident == null) return null;
        var city = sim.city(resident.cityId);
        if (!CivicWork.validCity(sim, city) || !CivicLabour.eligible(sim, city, resident)) return null;
        var fishing = fishingOrder(sim, city);
        return fishing != null && fishing.owner() == city.polityId && fishing.worker() == resident.id ? fishing : null;
    }

    private static FishingOrder fishingOrder(SimControl sim, City city) {
        FishingOrder order = sim.civic().fishingOrder(city.id);
        return order == null ? FishingTrip.exitingOrder(sim, city) : order;
    }

    private static Slot fishingSlot(ServerLevel level, SimControl sim, Resident resident, FishingOrder order) {
        AbstractResident entity = live(level, sim, resident);
        if (entity != null) return new Slot(resident, entity.getX(), entity.getY(), entity.getZ(), true);
        return new Slot(resident, order.lastX(), order.lastY(), order.lastZ(), true);
    }

    private static int huntWorker(SimControl sim, City city, boolean returning) {
        if (returning) {
            var cargo = sim.civic().huntCargo(city.id);
            return cargo != null && cargo.owner() == city.polityId ? cargo.worker() : 0;
        }
        var pursuit = sim.civic().huntPursuit(city.id);
        return pursuit != null && pursuit.owner() == city.polityId ? pursuit.worker() : 0;
    }

    private static void routeTickets(Map<ChunkPos, Integer> tickets, City city, Slot slot, CivicJob job) {
        int targetX = job.hasCargo() && job.footY == Integer.MIN_VALUE ? city.x : job.footX;
        int targetZ = job.hasCargo() && job.footY == Integer.MIN_VALUE ? city.z : job.footZ;
        addTicket(tickets, slot.x(), slot.z(), CITY_DISTANCE);
        addTicket(tickets, targetX, targetZ, SITE_DISTANCE);
        if (job.hasCargo()) addTicket(tickets, city.x, city.z, SITE_DISTANCE);
        corridorTickets(tickets, slot.x(), slot.z(), targetX, targetZ);
        if (job.verifySource && job.hasCargo()) {
            for (long packed : job.sourceBlocks) {
                var pos = BlockPos.of(packed);
                addTicket(tickets, pos.getX(), pos.getZ(), 1);
            }
        }
    }

    private static void corridorTickets(Map<ChunkPos, Integer> tickets, double x, double z, int targetX, int targetZ) {
        int span = (int) Math.ceil(Math.max(Math.abs(x - targetX), Math.abs(z - targetZ)));
        int sections = Math.min(8, Math.ceilDiv(span, ROUTE_SPACING));
        for (int i = 1; i < sections; i++) {
            double part = i / (double) sections;
            addTicket(tickets, x + part * (targetX - x), z + part * (targetZ - z), SITE_DISTANCE);
        }
    }

    private static void survey(Map<ChunkPos, Integer> tickets, City city, CivicArea area, long period) {
        int edge = SandboxParams.get().size() - 1;
        int radius = HarvestSite.SEARCH_RADIUS;
        int left = Math.max(0, Math.max(city.x - radius, area.x0()));
        int right = Math.min(edge, Math.min(city.x + radius, area.x1()));
        int top = Math.max(0, Math.max(city.z - radius, area.z0()));
        int bottom = Math.min(edge, Math.min(city.z + radius, area.z1()));
        if (left > right || top > bottom) return;
        int columns = Math.ceilDiv(right - left + 1, 32);
        int rows = Math.ceilDiv(bottom - top + 1, 32);
        int cell = Math.floorMod(period, columns * rows);
        addTicket(tickets, Math.min(right, left + cell % columns * 32 + 16),
                Math.min(bottom, top + cell / columns * 32 + 16), SITE_DISTANCE);
    }

    static boolean isDispatchCity(ServerLevel level, int cityId) {
        Plan plan = PLANS.get(level);
        return plan != null && plan.cities().contains(cityId);
    }

    static boolean isWorking(ServerLevel level, CivicJob job) {
        Plan plan = PLANS.get(level);
        return plan != null && plan.jobs().contains(job.id);
    }

    /** 仅在一次派工筛选中使用，换人时玩家位置不变。 */
    record Observers(List<SimControl.Point> centers, double radius) {
        boolean near(double x, double z) {
            return EntityActivation.distanceSquared(centers, x, z) <= radius * radius;
        }
    }

    static Observers observers(ServerLevel level) {
        return new Observers(Config.RESIDENT_ENTITY_CAP.get() <= 0 ? List.of() : EntityActivation.centers(level),
                Config.RESIDENT_ENTITY_RADIUS.get());
    }

    static boolean nearPlayer(ServerLevel level, double x, double z) {
        return nearPlayer(level, x, z, Config.RESIDENT_ENTITY_RADIUS.get());
    }

    private static boolean nearFoodWorker(ServerLevel level, double x, double z) {
        // 追猎和捕鱼在观察区等真身，浅水返程还覆盖居民回收的缓冲带。
        double radius = Math.max(CreatureEntityService.observationRadius(),
                Config.RESIDENT_ENTITY_RADIUS.get() + EntityActivation.RECYCLE_MARGIN);
        return nearPlayer(level, x, z, radius);
    }

    private static boolean nearPlayer(ServerLevel level, double x, double z, double radius) {
        if (level.players().isEmpty() || Config.RESIDENT_ENTITY_CAP.get() <= 0) return false;
        return EntityActivation.distanceSquared(EntityActivation.centers(level), x, z) <= radius * radius;
    }

    static AbstractResident find(ServerLevel level, int residentId) {
        SimControl sim = SimHost.peek(level.getServer());
        AbstractResident resident = sim == null ? null : live(level, sim, sim.resident(residentId));
        return resident != null && EntityActivation.entityTicking(level, resident.getX(), resident.getZ())
                ? resident : null;
    }

    static boolean assigned(ServerLevel level, int residentId) {
        SimControl sim = SimHost.peek(level.getServer());
        return sim != null && assigned(sim, residentId);
    }

    static boolean assigned(SimControl sim, int residentId) {
        if (sim.civic().worker(residentId) != null) return true;
        Resident resident = sim.resident(residentId);
        if (resident == null) return false;
        City city = sim.city(resident.cityId);
        if (fishingWorker(sim, resident) != null) return true;
        return CivicWork.validCity(sim, city) && CivicLabour.eligible(sim, city, resident)
                && (huntWorker(sim, city, true) == residentId || huntWorker(sim, city, false) == residentId);
    }

    static Map<Integer, Slot> slots(ServerLevel level) {
        Plan plan = PLANS.get(level);
        return plan == null ? Map.of() : plan.slots();
    }

    static boolean awaitingSpawn(ServerLevel level, SimControl sim, int worker) {
        Plan plan = PLANS.get(level);
        Long offeredAt = plan == null ? null : plan.slotSince().get(worker);
        if (offeredAt == null || level.getServer().getTickCount() - offeredAt > ResidentEntityService.SCAN_INTERVAL_TICKS) {
            return false;
        }
        Slot slot = spawnSlot(level, sim, worker);
        return slot != null && EntityActivation.entityTicking(level, slot.x(), slot.z());
    }

    static Slot spawnSlot(ServerLevel level, SimControl sim, int id) {
        Slot slot = slots(level).get(id);
        if (slot == null || sim.resident(id) != slot.resident() || !assigned(sim, id)) return null;
        City city = sim.city(slot.resident().cityId);
        if (!CivicWork.validCity(sim, city)) return null;
        CivicJob job = sim.civic().worker(id);
        if (job != null && (city.id != job.cityId || city.polityId != job.owner)) return null;
        if (job != null && job.hasCargo() && !hasRecordedFoot(job)) return null;
        var fishing = fishingWorker(sim, slot.resident());
        Slot next;
        if (job != null) next = workerSlot(sim, city, slot.resident(), job);
        else if (fishing != null) next = fishingSlot(level, sim, slot.resident(), fishing);
        else next = huntSlot(level, sim, city, slot.resident(), huntWorker(sim, city, true) == id);
        if (next == null) return null;
        boolean near = job == null ? nearFoodWorker(level, next.x(), next.z()) : nearPlayer(level, next.x(), next.z());
        return near ? next : null;
    }

    static AbstractResident live(ServerLevel level, SimControl sim, Resident source) {
        if (source == null) return null;
        int entityId = sim.nearby().residentEntityId(source.id);
        return entityId != 0 && level.getEntity(entityId) instanceof AbstractResident resident
                && resident.isAlive() && resident.represents(source) ? resident : null;
    }

    private static Slot huntSlot(ServerLevel level, SimControl sim, City city, Resident resident, boolean returning) {
        AbstractResident entity = live(level, sim, resident);
        if (entity != null) return new Slot(resident, entity.getX(), entity.getY(), entity.getZ(), true);
        if (returning) {
            var cargo = sim.civic().huntCargo(city.id);
            if (Double.isFinite(cargo.lastX()) && Double.isFinite(cargo.lastY()) && Double.isFinite(cargo.lastZ())) {
                return new Slot(resident, cargo.lastX(), cargo.lastY(), cargo.lastZ(), true);
            }
        } else {
            var pursuit = sim.civic().huntPursuit(city.id);
            return new Slot(resident, pursuit.lastX(), pursuit.lastY(), pursuit.lastZ(), true);
        }
        return new Slot(resident, sim.nearby().residentX(city, resident), sim.nearby().residentFeet(resident),
                sim.nearby().residentZ(city, resident), true);
    }

    static boolean hasRecordedFoot(CivicJob job) {
        return Double.isFinite(job.lastX) && Double.isFinite(job.lastY) && Double.isFinite(job.lastZ);
    }

    private static Slot workerSlot(SimControl sim, City city, Resident resident, CivicJob job) {
        if (hasRecordedFoot(job)) {
            return new Slot(resident, job.lastX, job.lastY, job.lastZ, true);
        }
        return new Slot(resident, sim.nearby().residentX(city, resident), sim.nearby().residentFeet(resident),
                sim.nearby().residentZ(city, resident), true);
    }

    private static void addTicket(Map<ChunkPos, Integer> tickets, double x, double z, int distance) {
        int size = SandboxParams.get().size();
        if (!Double.isFinite(x) || !Double.isFinite(z) || x < 0 || z < 0 || x >= size || z >= size) return;
        ChunkPos chunk = new ChunkPos((int) x >> 4, (int) z >> 4);
        tickets.merge(chunk, distance, Math::max);
    }

    private static void refreshTickets(ServerLevel level, Map<ChunkPos, Integer> previous, Map<ChunkPos, Integer> next) {
        var chunks = level.getChunkSource();
        next.forEach((chunk, distance) -> chunks.addRegionTicket(TICKET, chunk, distance, chunk));
        previous.forEach((chunk, distance) -> {
            if (!distance.equals(next.get(chunk))) chunks.removeRegionTicket(TICKET, chunk, distance, chunk);
        });
    }
}
