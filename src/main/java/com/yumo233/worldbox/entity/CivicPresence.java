package com.yumo233.worldbox.entity;

import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.WeakHashMap;

import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.level.ChunkPos;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

/** 只维持少量真实工人、派工城与目标区块。坐标和劳动仍由真身及工单负责。 */
final class CivicPresence {
    private static final int REFRESH_TICKS = 5;
    private static final int WORKER_LIMIT = 4;
    private static final int CITY_LIMIT = 2;
    private static final int SITE_LIMIT = 4;
    private static final int ACTOR_TICKET_DISTANCE = 3;
    private static final int SITE_TICKET_DISTANCE = 1;
    private static final int SCOUT_RADIUS = 24;
    private static final List<ResidentJob> SCOUT_ROLES = List.of(
            ResidentJob.FARMER, ResidentJob.WOODCUTTER, ResidentJob.MINER);
    private static final TicketType<ChunkPos> TICKET =
            TicketType.create("worldbox_civic_presence", Comparator.comparingLong(ChunkPos::toLong), 20);
    private static final Map<ServerLevel, Plan> PLANS = new WeakHashMap<>();

    record Slot(Resident resident, double x, double y, double z, boolean worker) {}

    private record Plan(Map<Integer, Slot> slots, Map<ChunkPos, Integer> tickets) {}

    private CivicPresence() {}

    static void tick(ServerLevel level, SimControl sim) {
        Plan previous = PLANS.get(level);
        int cap = Config.RESIDENT_ENTITY_CAP.get();
        if (sim == null || cap <= 0 || level.players().isEmpty()) {
            if (previous != null) {
                refreshTickets(level, previous.tickets(), Map.of());
                PLANS.remove(level);
            }
            return;
        }
        if (previous != null && level.getGameTime() % REFRESH_TICKS != 0) return;

        Map<Integer, Slot> slots = new LinkedHashMap<>();
        Map<ChunkPos, Integer> tickets = new LinkedHashMap<>();
        List<CivicJob> jobs = sim.civic().jobs().stream().filter(CivicJob::active)
                .filter(job -> {
                    City city = sim.city(job.cityId);
                    return city != null && city.polityId == job.owner;
                })
                .sorted(Comparator.comparing((CivicJob job) -> !job.hasCargo())
                        .thenComparing(job -> job.worker == 0)
                        .thenComparing(job -> job.kind != CivicJob.Kind.FARM)
                        .thenComparing(job -> !job.urgent)
                        .thenComparingInt(job -> job.id))
                .toList();
        List<City> towns = sim.cities().stream().toList();
        for (City city : towns) {
            if (slots.size() >= Math.min(cap, WORKER_LIMIT)) break;
            var cargo = sim.civic().huntCargo(city.id);
            if (cargo == null || cargo.owner() != city.polityId) continue;
            Resident resident = sim.resident(cargo.worker());
            if (resident == null || resident.cityId != city.id) continue;
            Slot slot = huntSlot(level, sim, city, resident);
            if (slot != null && addTicket(tickets, slot.x(), slot.z(), ACTOR_TICKET_DISTANCE)) {
                slots.put(resident.id, slot);
            }
        }
        for (CivicJob job : jobs) {
            if (slots.size() >= Math.min(cap, WORKER_LIMIT)) break;
            Resident resident = job.worker == 0 ? null : sim.resident(job.worker);
            if (resident == null || resident.cityId != job.cityId || resident.duty != ResidentDuty.CITIZEN
                    || resident.job == ResidentJob.CHILD) continue;
            Slot slot = workerSlot(level, sim, resident, job);
            if (slot != null && addTicket(tickets, slot.x(), slot.z(), ACTOR_TICKET_DISTANCE)) {
                slots.putIfAbsent(resident.id, slot);
            }
        }

        Map<Integer, ResidentJob> cities = dispatchCities(level, sim, jobs, towns);
        for (var entry : cities.entrySet()) {
            if (slots.size() >= cap) break;
            City city = sim.city(entry.getKey());
            if (addTicket(tickets, city.x, city.z, ACTOR_TICKET_DISTANCE)) {
                if (!preferScout(sim, city, entry.getValue(), slots)) {
                    preferScout(sim, city, null, slots);
                }
            }
        }
        for (var entry : cities.entrySet()) {
            if (slots.size() >= cap) break;
            City city = sim.city(entry.getKey());
            for (ResidentJob role : SCOUT_ROLES) {
                if (slots.size() >= cap) break;
                if (role != entry.getValue()) preferScout(sim, city, role, slots);
            }
        }

        Map<ChunkPos, Integer> sites = new LinkedHashMap<>();
        // 恢复搬运时先加载采前凭证对应的区块，避免回仓后一直等卸载区的地块。
        for (CivicJob job : jobs) {
            if (!job.verifySource || !job.hasCargo() || !slots.containsKey(job.worker)) continue;
            for (long packed : job.sourceBlocks) {
                if (sites.size() >= SITE_LIMIT) break;
                var pos = net.minecraft.core.BlockPos.of(packed);
                addTicket(sites, pos.getX(), pos.getZ(), SITE_TICKET_DISTANCE);
            }
        }
        for (Slot slot : slots.values()) {
            if (sites.size() >= SITE_LIMIT) break;
            City city = sim.city(slot.resident().cityId);
            CivicJob job = sim.civic().worker(slot.resident().id);
            if (slot.worker() && (job == null || job.stage == CivicJob.Stage.RETURNING)) {
                addTicket(sites, city.x, city.z, SITE_TICKET_DISTANCE);
            }
        }
        for (CivicJob job : jobs) {
            if (sites.size() >= SITE_LIMIT) break;
            if (job.hasCargo() || job.waitTicks > 0) continue;
            if (job.worker == 0 ? !cities.containsKey(job.cityId) : !slots.containsKey(job.worker)) continue;
            if (job.locked) {
                addTicket(sites, job.x, job.z, SITE_TICKET_DISTANCE);
            } else if (job.area != null && !"NEAR".equals(job.area.source())) {
                double x = ((double) job.area.x0() + job.area.x1()) / 2;
                double z = ((double) job.area.z0() + job.area.z1()) / 2;
                addTicket(sites, x, z, SITE_TICKET_DISTANCE);
            }
        }
        sites.forEach((chunk, distance) -> tickets.merge(chunk, distance, Math::max));
        refreshTickets(level, previous == null ? Map.of() : previous.tickets(), tickets);
        PLANS.put(level, new Plan(slots, tickets));
    }

    static AbstractResident find(ServerLevel level, int residentId) {
        SimControl sim = SimHost.peek(level.getServer());
        AbstractResident resident = sim == null ? null : liveResident(level, sim, sim.resident(residentId));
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
        return resident != null && hasHuntCargo(sim, resident);
    }

    private static boolean hasHuntCargo(SimControl sim, Resident resident) {
        City city = sim.city(resident.cityId);
        if (city == null) return false;
        var cargo = sim.civic().huntCargo(city.id);
        return cargo != null && cargo.owner() == city.polityId && cargo.worker() == resident.id;
    }

    static Map<Integer, Slot> slots(ServerLevel level) {
        Plan plan = PLANS.get(level);
        return plan == null ? Map.of() : plan.slots();
    }

    static Slot spawnSlot(ServerLevel level, SimControl sim, int id) {
        Slot slot = slots(level).get(id);
        if (slot == null || sim.resident(id) != slot.resident()) return null;
        CivicJob job = sim.civic().worker(id);
        if (job == null) {
            if (hasHuntCargo(sim, slot.resident())) {
                return slot.worker() ? huntSlot(level, sim, sim.city(slot.resident().cityId), slot.resident()) : null;
            }
            return slot.worker() ? null : slot;
        }
        City city = sim.city(job.cityId);
        if (!slot.worker() || city == null || city.polityId != job.owner || slot.resident().cityId != city.id) return null;
        return workerSlot(level, sim, slot.resident(), job);
    }

    private static AbstractResident liveResident(ServerLevel level, SimControl sim, Resident source) {
        if (source == null) return null;
        int entityId = sim.nearby().residentEntityId(source.id);
        return entityId != 0 && level.getEntity(entityId) instanceof AbstractResident resident
                && resident.isAlive() && resident.represents(source) ? resident : null;
    }

    private static Slot huntSlot(ServerLevel level, SimControl sim, City city, Resident resident) {
        AbstractResident entity = liveResident(level, sim, resident);
        if (entity != null) return new Slot(resident, entity.getX(), entity.getY(), entity.getZ(), true);
        var cargo = sim.civic().huntCargo(city.id);
        if (cargo != null && Double.isFinite(cargo.lastX()) && Double.isFinite(cargo.lastY())
                && Double.isFinite(cargo.lastZ())) {
            return new Slot(resident, cargo.lastX(), cargo.lastY(), cargo.lastZ(), true);
        }
        double y = sim.nearby().residentFeet(resident);
        if (!Double.isFinite(y)) return null;
        return new Slot(resident, sim.nearby().residentX(city, resident), y,
                sim.nearby().residentZ(city, resident), true);
    }

    private static Slot workerSlot(ServerLevel level, SimControl sim, Resident resident, CivicJob job) {
        AbstractResident entity = liveResident(level, sim, resident);
        if (entity != null) return new Slot(resident, entity.getX(), entity.getY(), entity.getZ(), true);
        if (Double.isFinite(job.lastX) && Double.isFinite(job.lastY) && Double.isFinite(job.lastZ)) {
            return new Slot(resident, job.lastX, job.lastY, job.lastZ, true);
        }
        City city = sim.city(job.cityId);
        double y = sim.nearby().residentFeet(resident);
        if (!Double.isFinite(y) && (job.stage != CivicJob.Stage.QUEUED || job.hasCargo())) return null;
        return new Slot(resident, sim.nearby().residentX(city, resident), y,
                sim.nearby().residentZ(city, resident), true);
    }

    private static Map<Integer, ResidentJob> dispatchCities(ServerLevel level, SimControl sim,
                                                        List<CivicJob> jobs, List<City> towns) {
        Map<Integer, ResidentJob> pending = new LinkedHashMap<>();
        for (CivicJob job : jobs) {
            if (job.worker != 0 || job.waitTicks > 0) continue;
            pending.putIfAbsent(job.cityId, switch (job.kind) {
                case FARM -> ResidentJob.FARMER;
                case WOOD -> ResidentJob.WOODCUTTER;
                case ORE, STONE -> ResidentJob.MINER;
            });
        }
        Map<Integer, ResidentJob> managed = new LinkedHashMap<>();
        for (City city : towns) {
            var town = sim.civic().town(city.id);
            if (town != null && town.owner == city.polityId) managed.put(city.id, ResidentJob.FARMER);
        }
        long period = level.getGameTime() / SimControl.TRIAL_DAY_TICKS;
        Map<Integer, ResidentJob> selected = new LinkedHashMap<>();
        rotateCities(pending, selected, period);
        rotateCities(managed, selected, period);
        return selected;
    }

    private static void rotateCities(Map<Integer, ResidentJob> options, Map<Integer, ResidentJob> selected,
                                     long period) {
        if (options.isEmpty() || selected.size() >= CITY_LIMIT) return;
        var cities = List.copyOf(options.entrySet());
        int start = Math.floorMod(period, cities.size());
        for (int i = 0; i < cities.size() && selected.size() < CITY_LIMIT; i++) {
            var entry = cities.get((start + i) % cities.size());
            selected.putIfAbsent(entry.getKey(), entry.getValue());
        }
    }

    private static boolean preferScout(SimControl sim, City city, ResidentJob role,
                                       Map<Integer, Slot> slots) {
        Resident selected = null;
        double nearest = SCOUT_RADIUS * SCOUT_RADIUS;
        for (Resident resident : sim.residentsOf(city.id)) {
            if (resident.duty != ResidentDuty.CITIZEN || resident.job == ResidentJob.CHILD
                    || role != null && resident.job != role || slots.containsKey(resident.id)
                    || assigned(sim, resident.id)) continue;
            double x = sim.nearby().residentX(city, resident);
            double z = sim.nearby().residentZ(city, resident);
            // 距离 3 的区块票，只让中心及其相邻区块里的实体执行 tick。
            if (Math.abs((city.x >> 4) - ((int) x >> 4)) > 1
                    || Math.abs((city.z >> 4) - ((int) z >> 4)) > 1) continue;
            double dx = x - city.x;
            double dz = z - city.z;
            double distance = dx * dx + dz * dz;
            if (distance >= nearest) continue;
            selected = resident;
            nearest = distance;
        }
        if (selected == null) return false;
        slots.put(selected.id, new Slot(selected, sim.nearby().residentX(city, selected),
                sim.nearby().residentFeet(selected), sim.nearby().residentZ(city, selected), false));
        return true;
    }

    private static boolean addTicket(Map<ChunkPos, Integer> tickets, double x, double z, int distance) {
        int size = SandboxParams.get().size();
        if (!Double.isFinite(x) || !Double.isFinite(z) || x < 0 || z < 0 || x >= size || z >= size) return false;
        ChunkPos chunk = new ChunkPos((int) x >> 4, (int) z >> 4);
        tickets.merge(chunk, distance, Math::max);
        return true;
    }

    private static void refreshTickets(ServerLevel level, Map<ChunkPos, Integer> previous, Map<ChunkPos, Integer> next) {
        var chunks = level.getChunkSource();
        next.forEach((chunk, distance) -> chunks.addRegionTicket(TICKET, chunk, distance, chunk));
        previous.forEach((chunk, distance) -> {
            if (!distance.equals(next.get(chunk))) chunks.removeRegionTicket(TICKET, chunk, distance, chunk);
        });
    }
}
