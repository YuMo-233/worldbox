package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.yumo233.worldbox.build.BuildGrowth;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.entity.FoodOrder;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.Resident;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimStateRecord.ResidentRecord;
import net.minecraft.core.BlockPos;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 服务端只读取证。每个模拟日保留原始结算日账及可追踪的居民身份。 */
final class TrialLifeEvidence {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final int FOOD_WINDOW = 12;
    private static final int SAMPLE_EVERY_TICKS = SimControl.TRIAL_HOUR_TICKS;
    private static final int IDENTITY_EXAMPLES = 3;
    private static final int STOP_REASON_EXAMPLES = 6;

    private static final class RuntimeRange {
        int samples;
        int firstTick;
        int elapsedTicks;
        long firstNanos;
        long elapsedNanos;
        int peakChunks;
        int peakEntities;
        double minBudgetTps = 20;
        double peakMeanMspt;

        void sample(int tick, long now, int chunks, int entities, double meanMspt) {
            if (samples++ == 0) {
                firstTick = tick;
                firstNanos = now;
            }
            elapsedTicks = tick - firstTick;
            elapsedNanos = now - firstNanos;
            peakChunks = Math.max(peakChunks, chunks);
            peakEntities = Math.max(peakEntities, entities);
            if (meanMspt > 0) {
                minBudgetTps = Math.min(minBudgetTps, 1000 / meanMspt);
                peakMeanMspt = Math.max(peakMeanMspt, meanMspt);
            }
        }

        String describe() {
            return "samples=" + samples + " wallTps=" + format(elapsedNanos > 0 ? elapsedTicks * 1e9 / elapsedNanos : 0)
                    + " budgetTpsMin=" + format(peakMeanMspt > 0 ? minBudgetTps : 0)
                    + " rollingMsptMax=" + format(peakMeanMspt)
                    + " loadedChunksPeak=" + peakChunks + " entitiesPeak=" + peakEntities;
        }

        private static String format(double value) {
            return value > 0 ? String.format(Locale.ROOT, "%.2f", value) : "-";
        }
    }

    private record CityDay(CityTrend.Day ledger, long houses) {}
    record Home(int city, long born, int parentA, int parentB) {
        Home(Resident resident) {
            this(resident.cityId, resident.bornDay, resident.parentA, resident.parentB);
        }
    }

    private final long seed;
    private final int polity;
    private final int capital;
    private final int baselineDays;
    private final Map<Integer, Map<Long, CityDay>> cities = new LinkedHashMap<>();
    private final Map<Integer, Home> lastHome = new HashMap<>();
    private final Map<Integer, Set<String>> stopReasons = new HashMap<>();
    private final Map<Integer, Integer> peakInTransit = new HashMap<>();
    private Set<Integer> seenCancelledJobs = Set.of();
    private final RuntimeRange runRuntime = new RuntimeRange();
    private RuntimeRange dayRuntime = new RuntimeRange();
    private int lastRuntimeTick = -1;
    private long day = -1;
    private long splitDay = -1;
    private int secondCity;
    private int population;
    private int births;
    private int moves;

    TrialLifeEvidence(long seed, long simSeed, int polity, int capital, int baselineDays, TrialLobby.Start start) {
        this.seed = seed;
        this.polity = polity;
        this.capital = capital;
        this.baselineDays = baselineDays;
        LOGGER.info("[trial-life] open seed={} simSeed={} mode={} start={} x={} z={} polity={} capital={}",
                seed, simSeed, baselineDays == 0 ? "acceptance" : "baseline", start.id(), start.x(), start.z(), polity, capital);
    }

    long day() { return day; }
    long seed() { return seed; }

    void logEnvironment(MinecraftServer server, SimControl sim) {
        LOGGER.info("[trial-life] environment seed={} mode=gametest clients={} wildlifeCap={} wildlife={} "
                        + "wildlifeAutoRespawn=off automaticRaids=off autoDisasters={} "
                        + "comparison=normal_trial_wildlife_disabled_auto_disasters_off clientCamera=absent "
                        + "budgetTps=rolling_MSPT_capped_at_20 sampleIntervalTicks={}",
                seed, server.getPlayerList().getPlayerCount(), sim.creatureRosterCap(), sim.creatureCount(),
                SimHost.autoDisastersEnabled(server), SAMPLE_EVERY_TICKS);
    }

    void sampleTick(MinecraftServer server, SimControl sim) {
        if (server.getTickCount() % SAMPLE_EVERY_TICKS == 0) sampleRuntime(server, sim);
    }

    private void sampleRuntime(MinecraftServer server, SimControl sim) {
        int tick = server.getTickCount();
        if (lastRuntimeTick == tick) return;
        lastRuntimeTick = tick;
        var sandbox = server.getLevel(SandboxDimension.KEY);
        if (sandbox != null) {
            int entities = 0;
            for (var ignored : sandbox.getAllEntities()) entities++;
            int chunks = sandbox.getChunkSource().getLoadedChunksCount();
            long nanos = 0;
            int measured = 0;
            for (long time : server.getTickTimesNanos()) {
                if (time <= 0) continue;
                nanos += time;
                measured++;
            }
            double meanMspt = measured == 0 ? 0 : nanos / (double) measured / 1_000_000;
            long now = System.nanoTime();
            dayRuntime.sample(tick, now, chunks, entities, meanMspt);
            runRuntime.sample(tick, now, chunks, entities, meanMspt);
        }
        sampleWork(sim);
    }

    private void sampleWork(SimControl sim) {
        Map<Integer, Integer> inTransit = new HashMap<>();
        Set<Integer> cancelled = new HashSet<>();
        for (CivicJob job : sim.civic().jobs()) {
            if (job.owner != polity || job.stage == CivicJob.Stage.DONE) continue;
            if (job.stage == CivicJob.Stage.OUTBOUND || job.stage == CivicJob.Stage.RETURNING) {
                inTransit.merge(job.cityId, 1, Integer::sum);
            }
            if (job.stage == CivicJob.Stage.CANCELLED) {
                cancelled.add(job.id);
                if (seenCancelledJobs.contains(job.id)) continue;
            }
            if (job.reason.isBlank()) continue;
            stopReasons.computeIfAbsent(job.cityId, ignored -> new LinkedHashSet<>())
                    .add(job.kind + "/" + job.stage + "=" + job.reason);
        }
        inTransit.forEach((cityId, count) -> peakInTransit.merge(cityId, count, Math::max));
        seenCancelledJobs = cancelled;
    }

    void logPeaks() {
        LOGGER.info("[trial-life] runtime seed={} day={} {}", seed, day, runRuntime.describe());
    }

    void sample(MinecraftServer server, SimControl sim) {
        TrialLifeGameTest.check(sim.day() == day + 1, "日账缺页：" + day + " → " + sim.day());
        day = sim.day();
        sampleRuntime(server, sim);
        var sandbox = server.getLevel(SandboxDimension.KEY);
        var reports = CityBuilder.growthReport(server).cities();
        var ledger = new HashMap<Integer, CityTrend.Day>();
        for (CityTrend trend : sim.cityTrends(polity)) {
            if (!trend.days().isEmpty() && trend.days().getLast().day() == day) {
                ledger.put(trend.cityId(), trend.days().getLast());
            }
        }
        Set<Integer> residentsToday = new HashSet<>();
        population = 0;
        int cityCount = 0;
        for (City city : sim.cities()) {
            if (city.polityId != polity) continue;
            cityCount++;
            population += city.population;
            if (splitDay < 0 && city.id != capital) {
                splitDay = city.foundedDay;
                secondCity = city.id;
                LOGGER.info("[trial-life] split seed={} day={} city={} x={} z={}", seed, splitDay, city.id, city.x, city.z);
            }
            var report = reports.stream().filter(entry -> entry.cityId() == city.id).findFirst().orElse(null);
            sampleCity(server, sandbox, city, sim, report, ledger.get(city.id), residentsToday);
        }
        int inTransit = countExpeditionResidents(sim, residentsToday);
        population += inTransit;
        LOGGER.info("[trial-life] nation seed={} day={} cities={} population={} inTransit={} births={} moves={} wildlife={} "
                        + "autoDisasters={} {}",
                seed, day, cityCount, population, inTransit, births, moves, sim.creatureCount(),
                SimHost.autoDisastersEnabled(server), dayRuntime.describe());
        dayRuntime = new RuntimeRange();
        stopReasons.clear();
        peakInTransit.clear();
    }

    static boolean accompaniedNewborn(ResidentRecord child, long day, int origin, Map<Integer, Home> homes,
                                      List<ResidentRecord> passengers) {
        var a = homes.get(child.parentA());
        var b = homes.get(child.parentB());
        return day > 0 && child.bornDay() == day && !homes.containsKey(child.id()) && child.cityId() == origin
                && a != null && b != null && a.city() == origin && b.city() == origin
                && child.parentA() != child.parentB()
                && passengers.stream().anyMatch(p -> p.id() == child.parentA() || p.id() == child.parentB());
    }

    private int countExpeditionResidents(SimControl sim, Set<Integer> residentsToday) {
        if (sim.armies().stream().noneMatch(army -> army.polityId == polity && army.settling)) return 0;
        int inTransit = 0;
        for (var expedition : sim.currentState().colonyExpeditions) {
            var army = sim.army(expedition.armyId());
            if (army == null || army.polityId != polity) continue;
            TrialLifeGameTest.check(expedition.residents().size() == expedition.population(),
                    "开拓队 #" + army.id + " 在途人口与名册不一致");
            for (var resident : expedition.residents()) {
                TrialLifeGameTest.check(residentsToday.add(resident.id()),
                        "居民 #" + resident.id() + " 在开拓队与居民名册重复");
                Home previous = lastHome.get(resident.id());
                // 当天出生后随家人出发，首次采样就已在途中。两名父母必须可追溯至同一原籍。
                if (previous == null && day > 0 && resident.bornDay() == day) {
                    TrialLifeGameTest.check(accompaniedNewborn(resident, day, army.homeCityId, lastHome, expedition.residents()),
                            "在途新生儿缺少原籍或同行父母 #" + resident.id());
                    previous = new Home(resident.cityId(), day, resident.parentA(), resident.parentB());
                    lastHome.put(resident.id(), previous);
                    births++;
                    LOGGER.info("[trial-life] expedition birth day={} resident={} parents={},{}",
                            day, resident.id(), resident.parentA(), resident.parentB());
                }
                TrialLifeGameTest.check(previous != null && previous.born() == resident.bornDay()
                                && previous.parentA() == resident.parentA() && previous.parentB() == resident.parentB(),
                        "开拓队居民 #" + resident.id() + " 的原籍身份或亲缘不一致");
            }
            inTransit += expedition.population();
            LOGGER.info("[trial-life] expedition seed={} day={} army={} population={} food={} returning={}",
                    seed, day, army.id, expedition.population(), expedition.food(), expedition.returning());
        }
        return inTransit;
    }

    private void sampleCity(MinecraftServer server, ServerLevel sandbox, City city, SimControl sim,
                            BuildGrowth.City report, CityTrend.Day ledger, Set<Integer> residentsToday) {
        long houses = report == null ? 0 : report.houses().stream()
                .filter(house -> house.total() > 0 && house.placed() >= house.total()).count();
        cities.computeIfAbsent(city.id, ignored -> new LinkedHashMap<>()).put(day, new CityDay(ledger, houses));
        LOGGER.info("[trial-life] city seed={} day={} id={} population={} stock={} produced={} consumed={} houses={} causes={} "
                        + "{} {} {}",
                seed, day, city.id, city.population, city.food, ledger == null ? "-" : ledger.foodProduced(),
                ledger == null ? "-" : ledger.foodConsumed(), houses, ledger == null ? List.of() : ledger.causes(),
                farmProgress(server, sandbox, city), buildProgress(server, city, report), workProgress(sim, city));
        for (Resident resident : sim.residentsOf(city.id)) {
            TrialLifeGameTest.check(residentsToday.add(resident.id) && resident.cityId == city.id,
                    "居民 #" + resident.id + " 名册重复或城市归属不一致");
            Home current = new Home(resident);
            Home previous = lastHome.put(resident.id, current);
            if (previous == null && day > 0 && resident.bornDay == day && resident.parentA > 0 && resident.parentB > 0) {
                births++;
                if (births <= IDENTITY_EXAMPLES) {
                    LOGGER.info("[trial-life] birth seed={} day={} resident={} city={} parents={},{}",
                            seed, day, resident.id, city.id, resident.parentA, resident.parentB);
                }
            }
            if (previous != null && previous.city() != current.city()) {
                TrialLifeGameTest.check(previous.born() == current.born() && previous.parentA() == current.parentA()
                                && previous.parentB() == current.parentB(),
                        "迁居改变了居民 #" + resident.id + " 的出生或亲缘信息");
                moves++;
                if (moves <= IDENTITY_EXAMPLES) {
                    LOGGER.info("[trial-life] move seed={} day={} resident={} from={} to={} born={} parents={},{}",
                            seed, day, resident.id, previous.city(), city.id, current.born(), current.parentA(), current.parentB());
                }
            }
        }
    }

    private static String farmProgress(MinecraftServer server, ServerLevel sandbox, City city) {
        var fields = CityBuilder.farmSlotsOf(server, city.id);
        if (fields.isEmpty()) return "farmSlots=0 firstFarm=-";
        var first = fields.getFirst();
        int placed = 0;
        int loaded = 0;
        int planted = 0;
        int mature = 0;
        for (int x = first.minX() + 1; x < first.maxX(); x++) {
            for (int z = first.minZ() + 1; z < first.maxZ(); z++) {
                var pos = new BlockPos(x, first.cropY(), z);
                if (!CityBuilder.ownsFarmCrop(server, city.id, pos)) continue;
                placed++;
                var chunk = sandbox == null ? null : sandbox.getChunkSource().getChunkNow(x >> 4, z >> 4);
                if (chunk == null) continue;
                loaded++;
                var crop = chunk.getBlockState(pos);
                if (chunk.getBlockState(pos.below()).is(Blocks.FARMLAND) && crop.is(Blocks.WHEAT)) {
                    planted++;
                    if (((CropBlock) Blocks.WHEAT).isMaxAge(crop)) mature++;
                }
            }
        }
        return "farmSlots=" + fields.size() + " firstFarm=" + first.minX() + "," + first.minZ()
                + " cropCellsPlaced=" + placed + "/" + first.cropCapacity() + " cropCellsLoaded=" + loaded
                + " wheat=" + planted + " matureWheat=" + mature;
    }

    private static String buildProgress(MinecraftServer server, City city, BuildGrowth.City report) {
        var demand = CityBuilder.materialDemand(server, city.id);
        int woodMissing = Math.max(0, demand.wood() - city.wood);
        int stoneMissing = Math.max(0, demand.stone() - city.stone);
        return "buildPhase=" + (report == null ? "-" : report.phase())
                + " buildPlaced=" + (report == null ? "-" : report.placed() + "/" + report.total())
                + " buildQueued=" + (report == null ? "-" : report.queued())
                + " wood=" + city.wood + " stone=" + city.stone
                + " buildMissingWood=" + woodMissing + " buildMissingStone=" + stoneMissing;
    }

    private String workProgress(SimControl sim, City city) {
        Map<String, Integer> orders = new TreeMap<>();
        Map<String, Integer> cargo = new TreeMap<>();
        for (CivicJob job : sim.civic().jobs()) {
            if (job.cityId != city.id || job.owner != polity || !job.active()) continue;
            orders.merge(job.kind + "/" + job.stage, 1, Integer::sum);
            if (job.hasCargo()) cargo.merge(job.item, job.amount, Integer::sum);
        }
        var town = sim.civic().town(city.id);
        var reasons = stopReasons.getOrDefault(city.id, Set.of());
        var recorded = reasons.stream().limit(STOP_REASON_EXAMPLES).toList();
        var huntCargo = sim.civic().huntCargo(city.id);
        return "orders=" + orders + " inTransitOrdersPeak=" + peakInTransit.getOrDefault(city.id, 0)
                + " cargo=" + cargo + " hunting=" + FoodOrder.hunting(sim, city)
                + " huntCargo=" + (huntCargo == null || huntCargo.owner() != polity ? 0 : huntCargo.amount())
                + " recordedWaits=" + recorded + " additionalWaits=" + (reasons.size() - recorded.size())
                + " townIssue=" + (town == null || town.issue.isBlank() ? "-" : town.issue);
    }

    boolean complete(int splitDeadline, int followupDays, int initialPopulation) {
        if (baselineDays > 0) {
            if (day < baselineDays) return false;
            LOGGER.info("[trial-life] baseline seed={} days={} splitDay={} population={} births={} moves={}",
                    seed, day, splitDay, population, births, moves);
            return true;
        }
        if (day >= splitDeadline) {
            TrialLifeGameTest.check(splitDay >= 0 && splitDay <= splitDeadline,
                    "到第 " + splitDeadline + " 天未完成分城");
        }
        if (splitDay < 0 || day < splitDay + followupDays) return false;

        List<String> failures = new ArrayList<>();
        assessCity(capital, failures);
        assessCity(secondCity, failures);
        if (population <= initialPopulation) failures.add("全国人口未超过 " + initialPopulation);
        if (births == 0) failures.add("未查到有双亲的出生居民");
        if (moves == 0) failures.add("未查到保留原有编号的迁居居民");
        TrialLifeGameTest.check(failures.isEmpty(), String.join("；", failures));
        LOGGER.info("[trial-life] acceptance seed={} day={} splitDay={} population={} births={} moves={}",
                seed, day, splitDay, population, births, moves);
        return true;
    }

    /** 河湖原址短测必须看逐日账，防止首日减员变相降低粮食需求。 */
    void checkObservedCapital() {
        var history = cities.get(capital);
        for (long date = 1; date <= Math.min(day, FOOD_WINDOW); date++) {
            var reading = history.get(date);
            TrialLifeGameTest.check(reading != null && reading.ledger() != null, "缺首都日账，日 " + date);
            var causes = reading.ledger().causes();
            TrialLifeGameTest.check(!causes.contains(CityTrend.Cause.RESIDENT_DEATH)
                    && !causes.contains(CityTrend.Cause.FAMINE), "首都近景减员或断粮，日 " + date + " " + causes);
        }
        if (day >= FOOD_WINDOW) {
            TrialLifeGameTest.check(history.get((long) FOOD_WINDOW).houses() > 0, "首都近景第12日仍无完工住宅");
        }
    }

    private void assessCity(int cityId, List<String> failures) {
        var history = cities.getOrDefault(cityId, Map.of());
        var current = history.get(day);
        if (current == null || current.houses() == 0) failures.add("城 #" + cityId + " 日终没有完工住宅");
        boolean harvest = history.values().stream().anyMatch(reading -> reading.ledger() != null
                && reading.ledger().causes().contains(CityTrend.Cause.CROP_HARVEST));
        boolean completeLedger = true;
        long produced = 0;
        long consumed = 0;
        for (long date = day - FOOD_WINDOW + 1; date <= day; date++) {
            var reading = history.get(date);
            if (reading == null || reading.ledger() == null || reading.ledger().foodConsumed() <= 0) {
                completeLedger = false;
                continue;
            }
            var ledger = reading.ledger();
            produced += ledger.foodProduced();
            consumed += ledger.foodConsumed();
        }
        if (!harvest) failures.add("城 #" + cityId + " 未查到实物收成");
        if (!completeLedger || produced < consumed) {
            failures.add("城 #" + cityId + " 最后 12 天自产 " + produced + " 耗粮 " + consumed + "，完整账目 " + completeLedger);
        }
        LOGGER.info("[trial-life] window seed={} city={} end={} produced={} consumed={} harvest={} complete={}",
                seed, cityId, day, produced, consumed, harvest, completeLedger);
    }

    static void skipped(long seed) {
        LOGGER.info("[trial-life] skipped seed={} reason=seed-filter", seed);
    }

    static void failure(long seed, Throwable failure) {
        LOGGER.error("[trial-life] failure seed=" + seed, failure);
    }
}
