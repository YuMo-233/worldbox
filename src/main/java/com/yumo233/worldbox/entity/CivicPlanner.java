package com.yumo233.worldbox.entity;

import java.util.ArrayList;
import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;
import java.util.WeakHashMap;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicStrategy;
import com.yumo233.worldbox.sim.CivicStrategy.Action;
import com.yumo233.worldbox.sim.PhysicalTownProduction;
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
            town.conserve = CivicFood.conserve(sim, city, town.conserve, CivicWork.turnoverDays());
            town.lastDay = day;
        }

        var book = sim.civic();
        var jobs = book.jobs().stream().filter(job -> job.active() && job.cityId == city.id
                && job.owner == city.polityId).toList();
        var farms = jobs.stream().filter(job -> job.kind == CivicJob.Kind.FARM).toList();
        var deliveries = new ArrayList<CivicFood.Arrival>();
        for (CivicJob farm : farms) {
            if (!farm.hasCargo() || farm.verifySource) continue;
            int depotX = farm.footY == Integer.MIN_VALUE ? city.x : farm.footX;
            int depotZ = farm.footY == Integer.MIN_VALUE ? city.z : farm.footZ;
            int waits = farm.waitTicks + (farm.reason.isEmpty() ? 0 : SimControl.TRIAL_DAY_TICKS);
            deliveries.add(new CivicFood.Arrival(farm.amount,
                    CivicFood.returnTicks(farm.lastX, farm.lastZ, depotX, depotZ, waits)));
        }
        var huntCargo = book.huntCargo(city.id);
        if (huntCargo != null && huntCargo.owner() == city.polityId) {
            deliveries.add(new CivicFood.Arrival(huntCargo.amount(), huntCargo.reachedDepot() ? 20
                    : CivicFood.returnTicks(huntCargo.lastX(), huntCargo.lastZ(), city.x, city.z, 0)));
        }
        int nextSettlement = SimControl.TRIAL_DAY_TICKS - trialTime;
        long incoming = deliveries.stream().filter(arrival -> arrival.ticks() < nextSettlement)
                .mapToLong(CivicFood.Arrival::amount).sum();
        boolean firstSeasons = town.grain == 0 || day - city.foundedDay < 2L * CivicWork.turnoverDays();
        boolean seasonAtRisk = firstSeasons && CivicFood.reserveUntil(city.food, need, trialTime,
                CivicWork.turnoverDays() * SimControl.TRIAL_DAY_TICKS, deliveries) < need;
        int orePairs = sim instanceof SandboxSim sandbox
                ? PhysicalTownProduction.targetOrePairs(city, sandbox.techFoodThreshold(), sim.manpowerDebtOf(city.id)) : 0;
        var demand = CityBuilder.materialDemand(level.getServer(), city.id);
        var goals = new CivicStrategy.Goals(city.food, need, incoming, town.conserve || seasonAtRisk,
                town.relief, town.industry, city.wood < demand.wood(), city.stone < demand.stone(),
                city.coal, city.iron, orePairs);
        boolean harvesting = farms.stream().anyMatch(job -> job.hasCargo() || job.assigned()
                && (job.stage == CivicJob.Stage.OUTBOUND || job.stage == CivicJob.Stage.WORKING)
                && ResidentWorksites.canHarvest(level, new BlockPos(job.x, job.y, job.z)));
        if (sim.residentsOf(city.id).stream().noneMatch(r -> r.duty == ResidentDuty.CITIZEN && !r.childAt(day))) {
            if (town.relief) town.reliefReason = "正在等待能接活的成年居民。";
            return;
        }

        CivicArea area = CivicArea.near(city);
        var available = EnumSet.noneOf(Action.class);
        var fields = CityBuilder.farmSlotsOf(level.getServer(), city.id);
        if (!fields.isEmpty() && farms.size() < goals.farmLimit()) {
            for (Action action : EnumSet.of(Action.HARVEST, Action.SOW)) {
                // 补种必须等人到场才能推进，重复登记同一片空田会挤掉随后成熟的收割单。
                if (action == Action.SOW && farms.stream().anyMatch(job -> !job.assigned()
                        && Action.SOW.name().equals(job.preferred))) continue;
                if (!attempts.ready(action, hour) || farms.stream().anyMatch(job -> !job.assigned()
                        && job.stage == CivicJob.Stage.QUEUED && action.name().equals(job.preferred))) continue;
                CivicJob site = probe(city, area, CivicJob.Kind.FARM, action.name());
                if (CivicFarms.locate(level, sim, city, site)) available.add(action);
                else attempts.record(action, hour, false);
            }
        }
        if (!town.stopHunt && !FoodOrder.hunting(sim, city)) {
            available.add(Action.HUNT);
        }
        long plannedExtensions = fields.stream().filter(field -> field.index() < 0).count();
        if (attempts.ready(Action.EXPAND, hour) && town.fields < CivicBook.MAX_EXTRA_FIELDS
                && plannedExtensions == town.fields) {
            var crops = FarmProduction.effectiveCropCount(level, city, fields);
            if (crops.isPresent()) {
                double delivered = CivicWork.averageDailyDeliveredYield(crops.getAsInt())
                        * FarmProduction.yieldMultiplier(FarmProduction.researched(sim, city));
                if (goals.needsExpansion(delivered)) available.add(Action.EXPAND);
            }
        }
        if (!town.stopWood && !CivicHarvest.woodSurveyCoolingDown(level, city)
                && jobs.stream().noneMatch(job -> job.kind == CivicJob.Kind.WOOD)) {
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
        while ((action = goals.nextAction(available, harvesting, seasonAtRisk)) != null) {
            available.remove(action);
            boolean success = tryAction(level, sim, city, town, area, goals, action);
            attempts.record(action, hour, success);
            if (success) {
                if (town.relief) town.reliefReason = switch (action) {
                    case HARVEST -> "已派人收熟麦，返仓交粮后计入进度。";
                    case SOW -> "已派人补种，需等成熟、收割和入仓。";
                    case HUNT -> book.fishingOrder(city.id) == null
                            ? "已派猎人补粮，猎获交仓后计入进度。"
                            : "已派居民去浅水捕鱼，渔获交仓后计入进度。";
                    case EXPAND -> "已批准开田，等待施工、成熟和入仓。";
                    case WOOD, STONE -> "正在为施工备料，备料和补种期间都需要口粮。";
                    default -> "正在核查下一项补粮任务。";
                };
                return;
            }
        }
        if (town.relief) {
            long transit = deliveries.stream().mapToLong(CivicFood.Arrival::amount).sum();
            var pending = farms.stream().filter(job -> job.stage == CivicJob.Stage.BLOCKED && !job.reason.isEmpty())
                    .findFirst().orElse(null);
            town.reliefReason = CivicFarms.status(level, city)
                    + (transit > 0 ? "另有 " + transit + " 份在途，等实际交仓。" : "")
                    + (pending != null ? pending.reason : town.stopHunt ? "已遵照此前的停猎令。" : town.issue);
        }
    }

    private static boolean tryAction(ServerLevel level, SimControl sim, City city, CivicBook.Town town,
                                     CivicArea area, CivicStrategy.Goals goals, Action action) {
        try {
            return switch (action) {
                case HARVEST, SOW -> CivicWork.enqueue(sim, city, CivicJob.Kind.FARM, area, true,
                        action == Action.HARVEST && (goals.urgentFood() || town.relief), action.name()) != null;
                case HUNT -> {
                    String outcome = FoodOrder.forage(level, sim, city);
                    boolean started = FoodOrder.hunting(sim, city);
                    town.issue = started ? "" : outcome;
                    yield started;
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
                            && (CivicHarvest.locate(level, sim, city, site) || CivicHarvest.awaitingWoodSurvey(site))
                            && CivicWork.enqueue(sim, city, kind, area, true, kind != CivicJob.Kind.ORE, preferred) != null;
                }
            };
        } catch (IllegalArgumentException unavailable) {
            if (action == Action.HUNT) town.issue = java.util.Objects.toString(unavailable.getMessage(), "觅食路线暂未就绪。");
            return false;
        }
    }

    private static boolean workerAvailable(ServerLevel level, SimControl sim, City city, CivicJob site) {
        return !CivicLabour.localCandidates(level, sim, city, site, Set.of(), null).isEmpty()
                || !CivicLabour.rosterCandidates(level, sim, city, site, Set.of(), null).isEmpty();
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
