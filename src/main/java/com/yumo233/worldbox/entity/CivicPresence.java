package com.yumo233.worldbox.entity;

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
import com.yumo233.worldbox.sim.CivicJob;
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

    private record Plan(Map<Integer, Slot> slots, Map<ChunkPos, Integer> tickets,
                        Set<Integer> cities, Set<Integer> jobs) {}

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
                .sorted(Comparator.comparing((CivicJob job) -> !job.hasCargo()).thenComparingInt(job -> job.id))
                .toList();
        for (CivicJob job : jobs) {
            if (working.size() >= WORKER_LIMIT) break;
            City city = sim.city(job.cityId);
            Resident resident = sim.resident(job.worker);
            if (!job.assigned() || !CivicLabour.eligible(sim, city, resident)) continue;
            Slot slot = workerSlot(sim, city, resident, job);
            working.add(job.id);
            routeTickets(tickets, city, slot, job);
            if (slots.size() < cap && nearPlayer(level, slot.x(), slot.z())) slots.put(resident.id, slot);
        }
        for (City city : towns) {
            if (slots.size() >= Math.min(cap, WORKER_LIMIT)) break;
            var cargo = sim.civic().huntCargo(city.id);
            if (cargo == null || cargo.owner() != city.polityId) continue;
            Resident resident = sim.resident(cargo.worker());
            if (resident == null || resident.cityId != city.id) continue;
            Slot slot = huntSlot(level, sim, city, resident);
            if (slot != null && nearPlayer(level, slot.x(), slot.z())) {
                addTicket(tickets, slot.x(), slot.z(), CITY_DISTANCE);
                slots.put(resident.id, slot);
            }
        }

        long period = now / SURVEY_TICKS;
        Set<Integer> cities = new LinkedHashSet<>();
        if (!towns.isEmpty()) {
            long surveyRound = period / Math.ceilDiv(towns.size(), CITY_LIMIT);
            int start = Math.floorMod(period * CITY_LIMIT, towns.size());
            for (int i = 0; i < Math.min(CITY_LIMIT, towns.size()); i++) {
                City city = towns.get((start + i) % towns.size());
                cities.add(city.id);
                addTicket(tickets, city.x, city.z, CITY_DISTANCE);
                survey(tickets, city, CivicArea.near(city), surveyRound);
                for (var farm : CityBuilder.farmSlotsOf(level.getServer(), city.id)) {
                    addTicket(tickets, (farm.minX() + farm.maxX()) / 2, (farm.minZ() + farm.maxZ()) / 2, SITE_DISTANCE);
                }
                jobs.stream().filter(job -> job.cityId == city.id && !job.assigned() && job.waitTicks <= REFRESH_TICKS)
                        .filter(job -> job.locked || !"NEAR".equals(job.area.source())).findFirst().ifPresent(job -> {
                            if (job.locked) addTicket(tickets, job.x, job.z, SITE_DISTANCE);
                            else survey(tickets, city, job.area, surveyRound);
                        });
            }
        }
        refreshTickets(level, previous == null ? Map.of() : previous.tickets(), tickets);
        PLANS.put(level, new Plan(slots, tickets, cities, working));
    }

    private static void routeTickets(Map<ChunkPos, Integer> tickets, City city, Slot slot, CivicJob job) {
        int targetX = job.hasCargo() && job.footY == Integer.MIN_VALUE ? city.x : job.footX;
        int targetZ = job.hasCargo() && job.footY == Integer.MIN_VALUE ? city.z : job.footZ;
        addTicket(tickets, slot.x(), slot.z(), CITY_DISTANCE);
        addTicket(tickets, targetX, targetZ, SITE_DISTANCE);
        if (job.hasCargo()) addTicket(tickets, city.x, city.z, SITE_DISTANCE);
        int span = (int) Math.ceil(Math.max(Math.abs(slot.x() - targetX), Math.abs(slot.z() - targetZ)));
        int sections = Math.min(8, Math.ceilDiv(span, ROUTE_SPACING));
        for (int i = 1; i < sections; i++) {
            double part = i / (double) sections;
            addTicket(tickets, slot.x() + part * (targetX - slot.x()), slot.z() + part * (targetZ - slot.z()), SITE_DISTANCE);
        }
        if (job.verifySource && job.hasCargo()) {
            for (long packed : job.sourceBlocks) {
                var pos = BlockPos.of(packed);
                addTicket(tickets, pos.getX(), pos.getZ(), 1);
            }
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

    static boolean nearPlayer(ServerLevel level, double x, double z) {
        if (level.players().isEmpty() || Config.RESIDENT_ENTITY_CAP.get() <= 0) return false;
        double radius = Config.RESIDENT_ENTITY_RADIUS.get();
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
        var cargo = city == null ? null : sim.civic().huntCargo(city.id);
        return cargo != null && cargo.owner() == city.polityId && cargo.worker() == resident.id;
    }

    static Map<Integer, Slot> slots(ServerLevel level) {
        Plan plan = PLANS.get(level);
        return plan == null ? Map.of() : plan.slots();
    }

    static Slot spawnSlot(ServerLevel level, SimControl sim, int id) {
        Slot slot = slots(level).get(id);
        if (slot == null || sim.resident(id) != slot.resident() || !assigned(sim, id)) return null;
        City city = sim.city(slot.resident().cityId);
        if (!CivicWork.validCity(sim, city)) return null;
        CivicJob job = sim.civic().worker(id);
        if (job != null && (city.id != job.cityId || city.polityId != job.owner)) return null;
        Slot next = job == null ? huntSlot(level, sim, city, slot.resident())
                : workerSlot(sim, city, slot.resident(), job);
        return next != null && nearPlayer(level, next.x(), next.z()) ? next : null;
    }

    static AbstractResident live(ServerLevel level, SimControl sim, Resident source) {
        if (source == null) return null;
        int entityId = sim.nearby().residentEntityId(source.id);
        return entityId != 0 && level.getEntity(entityId) instanceof AbstractResident resident
                && resident.isAlive() && resident.represents(source) ? resident : null;
    }

    private static Slot huntSlot(ServerLevel level, SimControl sim, City city, Resident resident) {
        AbstractResident entity = live(level, sim, resident);
        if (entity != null) return new Slot(resident, entity.getX(), entity.getY(), entity.getZ(), true);
        var cargo = sim.civic().huntCargo(city.id);
        if (cargo != null && Double.isFinite(cargo.lastX()) && Double.isFinite(cargo.lastY())
                && Double.isFinite(cargo.lastZ())) {
            return new Slot(resident, cargo.lastX(), cargo.lastY(), cargo.lastZ(), true);
        }
        return new Slot(resident, sim.nearby().residentX(city, resident), sim.nearby().residentFeet(resident),
                sim.nearby().residentZ(city, resident), true);
    }

    private static Slot workerSlot(SimControl sim, City city, Resident resident, CivicJob job) {
        if (Double.isFinite(job.lastX) && Double.isFinite(job.lastY) && Double.isFinite(job.lastZ)) {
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
