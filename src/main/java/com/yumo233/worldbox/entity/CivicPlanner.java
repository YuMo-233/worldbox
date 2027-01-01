package com.yumo233.worldbox.entity;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.WeakHashMap;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout.FarmSlot;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicStrategy;
import com.yumo233.worldbox.sim.CivicStrategy.Action;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.server.level.ServerLevel;

/** 每个模拟小时至多为一座托管城市发起一项经营行动。 */
public final class CivicPlanner {
    private static final long HOURS_PER_DAY = SimControl.TRIAL_DAY_TICKS / SimControl.TRIAL_HOUR_TICKS;
    private static final Map<CivicBook.Town, Attempts> ATTEMPTS = new WeakHashMap<>();

    private CivicPlanner() {}

    private record Backoff(long nextHour, long hours) {}

    private static final class Attempts {
        long lastHour = -1L;
        final Map<Action, Backoff> delays = new EnumMap<>(Action.class);

        boolean ready(Action action, long hour) {
            Backoff last = delays.get(action);
            return last == null || hour >= last.nextHour();
        }

        void record(Action action, long hour, boolean success) {
            if (success) {
                delays.remove(action);
                if (action == Action.HUNT) delays.put(action, new Backoff(hour + 4, 0));
                return;
            }
            Backoff last = delays.get(action);
            boolean farmWork = action == Action.HARVEST || action == Action.SOW;
            long start = farmWork ? 1 : 4;
            long limit = farmWork ? 4 : HOURS_PER_DAY;
            long hours = last == null ? start : Math.min(limit, Math.max(start, last.hours() * 2));
            delays.put(action, new Backoff(hour + hours, hours));
        }
    }

    public static void tick(ServerLevel level, SimControl sim, City city, CivicBook.Town town) {
        if (!sim.usesPhysicalFood() || sim.speed() <= 0 || city.population <= 0
                || sim.city(city.id) != city || town.owner != city.polityId || sim.civic().town(city.id) != town) return;
        int trialTime = sim.trialTime();
        if (trialTime < 0) return;
        long day = sim.day();
        long hour = day * HOURS_PER_DAY + trialTime / SimControl.TRIAL_HOUR_TICKS;
        Attempts attempts = ATTEMPTS.computeIfAbsent(town, ignored -> new Attempts());
        if (hour <= attempts.lastHour) return;
        attempts.lastHour = hour;

        int need = CivicFood.dailyNeed(city);
        if (town.lastDay != day || !town.conserve && city.food < 2L * need) {
            town.conserve = CivicFood.conserve(sim, city, town.conserve, FarmProduction.daysPerHarvest());
            town.lastDay = day;
        }

        var book = sim.civic();
        var jobs = book.jobs().stream().filter(job -> job.active() && job.cityId == city.id
                && job.owner == city.polityId).toList();
        var farms = jobs.stream().filter(job -> job.kind == CivicJob.Kind.FARM).toList();
        var huntCargo = book.huntCargo(city.id);
        long incoming = farms.stream().mapToLong(job -> job.amount).sum();
        if (huntCargo != null && huntCargo.owner() == city.polityId) incoming += huntCargo.amount();
        int researchOrePairs = sim instanceof SandboxSim sandbox
                ? CivicStrategy.researchOrePairs(city.tech, sandbox.techFoodThreshold(), city.diamond) : 0;
        var demand = CityBuilder.materialDemand(level.getServer(), city.id);
        var goals = new CivicStrategy.Goals(city.food, need, incoming, town.conserve,
                town.relief, town.industry, city.wood < demand.wood(), city.stone < demand.stone(),
                city.coal, city.iron, researchOrePairs);
        boolean harvesting = farms.stream().anyMatch(job -> job.hasCargo() || job.assigned()
                && (job.stage == CivicJob.Stage.OUTBOUND || job.stage == CivicJob.Stage.WORKING)
                && ResidentWorksites.canHarvest(level, new BlockPos(job.x, job.y, job.z)));
        if (sim.residentsOf(city.id).stream().noneMatch(r -> r.duty == ResidentDuty.CITIZEN && !r.childAt(day))) return;

        CivicArea area = CivicArea.near(city);
        var available = EnumSet.noneOf(Action.class);
        var fields = CityBuilder.farmSlotsOf(level.getServer(), city.id);
        if (!fields.isEmpty() && farms.size() < goals.farmLimit()
                && farms.stream().noneMatch(job -> job.stage == CivicJob.Stage.QUEUED)) {
            CivicJob site = probe(city, area, CivicJob.Kind.FARM, "");
            if (workerAvailable(level, sim, city, site)) {
                for (Action action : EnumSet.of(Action.HARVEST, Action.SOW)) {
                    if (!attempts.ready(action, hour)) continue;
                    site.preferred = action.name();
                    if (CivicFarms.locate(level, sim, city, site)) available.add(action);
                    else attempts.record(action, hour, false);
                }
            }
        }
        if (!town.stopHunt && !FoodOrder.hunting(sim, city)) {
            available.add(Action.HUNT);
        }
        int plannedCrops = fields.stream().mapToInt(FarmSlot::cropCapacity).sum();
        long plannedExtensions = fields.stream().filter(field -> field.index() < 0).count();
        // 估算时把收割、返仓和补种的周转日算进去，另留一季余量应对坏收成。
        double delivered = FarmProduction.averageDailyYield(plannedCrops) * FarmProduction.daysPerHarvest()
                / (FarmProduction.daysPerHarvest() + 1);
        if (town.fields < 3 && plannedExtensions == town.fields
                && (fields.isEmpty() || delivered < 1.25 * need)) {
            available.add(Action.EXPAND);
        }
        if (!town.stopWood && jobs.stream().noneMatch(job -> job.kind == CivicJob.Kind.WOOD)) {
            available.add(Action.WOOD);
        }
        if (jobs.stream().noneMatch(job -> job.kind == CivicJob.Kind.STONE)) {
            available.add(Action.STONE);
        }
        if (!town.stopOre && jobs.stream().noneMatch(job -> job.kind == CivicJob.Kind.ORE)) {
            available.add(Action.COAL);
            available.add(Action.IRON);
        }

        available.removeIf(action -> !attempts.ready(action, hour));
        Action action;
        while ((action = goals.nextAction(available, harvesting)) != null) {
            available.remove(action);
            boolean success = tryAction(level, sim, city, town, area, goals, action);
            attempts.record(action, hour, success);
            if (success) return;
        }
    }

    private static boolean tryAction(ServerLevel level, SimControl sim, City city, CivicBook.Town town,
                                     CivicArea area, CivicStrategy.Goals goals, Action action) {
        try {
            return switch (action) {
                case HARVEST, SOW -> CivicWork.enqueue(sim, city, CivicJob.Kind.FARM, area, true,
                        action == Action.HARVEST && (goals.urgentFood() || town.relief), action.name()) != null;
                case HUNT -> {
                    FoodOrder.run(level, sim, city, "hunt");
                    yield FoodOrder.hunting(sim, city);
                }
                case EXPAND -> {
                    int before = town.fields;
                    String outcome = CivicFarms.expand(level, sim, city);
                    if (town.fields == before && sim.day() % 10 == 0) {
                        com.yumo233.worldbox.WorldBoxMod.LOGGER.debug("[worldbox] 城 #{} 暂缓扩田，{}", city.id, outcome);
                    }
                    yield town.fields > before;
                }
                case WOOD, STONE, COAL, IRON -> {
                    CivicJob.Kind kind = switch (action) {
                        case WOOD -> CivicJob.Kind.WOOD;
                        case STONE -> CivicJob.Kind.STONE;
                        default -> CivicJob.Kind.ORE;
                    };
                    String preferred = kind == CivicJob.Kind.ORE ? action.name() : "";
                    CivicJob site = probe(city, area, kind, preferred);
                    yield workerAvailable(level, sim, city, site)
                            && CivicHarvest.locate(level, sim, city, site)
                            && CivicWork.enqueue(sim, city, kind, area, true, kind != CivicJob.Kind.ORE, preferred) != null;
                }
            };
        } catch (IllegalArgumentException unavailable) {
            return false;
        }
    }

    private static boolean workerAvailable(ServerLevel level, SimControl sim, City city, CivicJob site) {
        return CivicLabour.choose(level, sim, city, site) != null
                || CivicLabour.chooseFromRoster(level, sim, city, site) != null;
    }

    /** 定位探查使用未入账的候选，仅复用实际工单的现场校验。 */
    private static CivicJob probe(City city, CivicArea area, CivicJob.Kind kind, String preferred) {
        var site = new CivicJob();
        site.cityId = city.id;
        site.owner = city.polityId;
        site.area = area;
        site.kind = kind;
        site.automatic = true;
        site.preferred = preferred;
        return site;
    }
}
