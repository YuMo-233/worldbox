package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Arrays;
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
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.CityLayout.FarmSlot;
import com.yumo233.worldbox.build.HomeImprovement;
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
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 服务端只读取证。每个模拟日保留原始结算日账及可追踪的居民身份。 */
final class TrialLifeEvidence {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final int FOOD_WINDOW = 12;
    private static final int STALL_DAYS = 2;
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

    private record CityDay(CityTrend.Day ledger, int houses, int buildPlaced, int farmPlaced) {
        boolean advancedFrom(CityDay previous) {
            return houses > previous.houses || buildPlaced > previous.buildPlaced || farmPlaced > previous.farmPlaced;
        }
    }

    private record FarmSurvey(int placed, boolean expansionPending, String details) {}
    private record HouseSite(int x, int y, int z) {}

    private static final class ConstructionSurvey {
        final int centerX;
        final int centerZ;
        CityLayout.Plan plan;
        Set<Long> initialRoads = Set.of();
        final Set<Long> witnessedRoads = new HashSet<>();
        final Map<Long, BlockState> pendingRoads = new LinkedHashMap<>();
        final Set<HouseSite> homes = new HashSet<>();
        final Map<HomeImprovement.Project, Set<BlockPos>> improvements = new HashMap<>();

        ConstructionSurvey(City city) {
            centerX = city.x;
            centerZ = city.z;
        }

        void follow(CityLayout.Plan next) {
            if (plan == next) return;
            var roads = CityBuildGameTest.roadBlocks(next);
            if (plan == null) initialRoads = Set.copyOf(roads.keySet());
            plan = next;
            pendingRoads.clear();
            pendingRoads.putAll(roads);
            pendingRoads.keySet().removeAll(witnessedRoads);
        }
    }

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
    private final Map<Integer, Set<FarmSlot>> seenExpansionSites = new HashMap<>();
    private final Map<Integer, Set<FarmSlot>> seenBuiltExpansions = new HashMap<>();
    private final Map<Integer, Integer> grainReceipts = new HashMap<>();
    private final Map<Integer, ConstructionSurvey> construction = new HashMap<>();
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
        sampleWork(server, sim);
    }

    private void sampleWork(MinecraftServer server, SimControl sim) {
        Map<Integer, Integer> inTransit = new HashMap<>();
        Set<Integer> cancelled = new HashSet<>();
        for (CivicJob job : sim.civic().jobs()) {
            if (job.owner != polity) continue;
            sampleExpansionDelivery(server, sim, job);
            if (job.stage == CivicJob.Stage.DONE) continue;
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

    private void sampleExpansionDelivery(MinecraftServer server, SimControl sim, CivicJob job) {
        if (job.kind != CivicJob.Kind.FARM || !"GRAIN".equals(job.item) || job.delivered <= 0) return;
        int previous = grainReceipts.getOrDefault(job.id, 0);
        if (job.delivered <= previous) return;
        grainReceipts.put(job.id, job.delivered);
        FarmSlot field = expansionSource(CityBuilder.farmSlotsOf(server, job.cityId), job.sourceBlocks);
        if (field == null) return;
        var town = sim.civic().town(job.cityId);
        LOGGER.info("[trial-life] expansion-delivery seed={} day={} city={} field={} job={} resident={} "
                        + "automatic={} grainDelta={} jobGrain={} townGrainReceived={} source={}",
                seed, sim.day(), job.cityId, farmLocation(field), job.id, job.worker > 0 ? job.worker : job.lastWorker,
                job.automatic, job.delivered - previous, job.delivered, town == null ? "-" : town.grain,
                Arrays.stream(job.sourceBlocks).mapToObj(pos -> BlockPos.of(pos).toShortString()).toList());
    }

    static FarmSlot expansionSource(List<FarmSlot> fields, long[] sources) {
        if (sources.length == 0) return null;
        for (FarmSlot field : fields) {
            if (field.index() >= 0) continue;
            boolean allFromField = true;
            for (long source : sources) {
                int x = BlockPos.getX(source);
                int z = BlockPos.getZ(source);
                if (BlockPos.getY(source) != field.cropY() || x <= field.minX() || x >= field.maxX()
                        || z <= field.minZ() || z >= field.maxZ() || z == field.minZ() + field.depth() / 2) {
                    allFromField = false;
                    break;
                }
            }
            if (allFromField) return field;
        }
        return null;
    }

    private static String farmLocation(FarmSlot field) {
        return field.index() + "@" + field.minX() + "," + field.cropY() + "," + field.minZ();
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
        long ledgerHouses = report == null ? 0 : report.houses().stream()
                .filter(house -> house.total() > 0 && house.placed() >= house.total()).count();
        int houses = CityBuilder.finishedHomes(server, city.id);
        sampleConstruction(server, sandbox, city, report, houses);
        var farms = surveyFarms(server, sandbox, sim, city);
        var history = cities.computeIfAbsent(city.id, ignored -> new LinkedHashMap<>());
        var reading = new CityDay(ledger, houses, CityBuilder.placedOf(server, city.id), farms.placed());
        history.put(day, reading);
        String work = workProgress(sim, city);
        String build = buildProgress(server, city, report);
        String blockers = constructionBlockers(server, sandbox, sim, city, report);
        LOGGER.info("[trial-life] city seed={} day={} id={} population={} stock={} produced={} consumed={} houses={} causes={} "
                        + "ledgerHouses={} {} {} blockers={} {}",
                seed, day, city.id, city.population, city.food, ledger == null ? "-" : ledger.foodProduced(),
                ledger == null ? "-" : ledger.foodConsumed(), houses, ledger == null ? List.of() : ledger.causes(),
                ledgerHouses, farms.details(), build, blockers, work);
        var yesterday = history.get(day - 1);
        var before = history.get(day - STALL_DAYS);
        if ((report == null || report.queued() > 0 || houses == 0 || farms.expansionPending())
                && yesterday != null && before != null
                && !reading.advancedFrom(yesterday) && !yesterday.advancedFrom(before)) {
            LOGGER.info("[trial-life] construction-stall seed={} city={} from={} to={} blockers={} {} {} {}",
                    seed, city.id, day - STALL_DAYS, day, blockers, build, farms.details(), work);
        }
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

    private void sampleConstruction(MinecraftServer server, ServerLevel sandbox, City city,
                                    BuildGrowth.City report, int finishedHomes) {
        if (sandbox == null) return;
        var plan = CityBuilder.planOf(server, city.id);
        if (plan == null) return;
        var survey = construction.get(city.id);
        if (survey == null || survey.centerX != city.x || survey.centerZ != city.z) {
            survey = new ConstructionSurvey(city);
            construction.put(city.id, survey);
        }
        survey.follow(plan);
        sampleRoads(server, sandbox, city, survey);
        if (report != null && finishedHomes > 0) sampleHomes(server, sandbox, city, report, survey);
        for (var project : HomeImprovement.get(server).completed(city.id)) {
            if (!plan.houses().contains(project.house())) continue;
            var seen = survey.improvements.computeIfAbsent(project, ignored -> new HashSet<>());
            List<String> changes = new ArrayList<>();
            for (var change : project.changes()) {
                BlockPos pos = change.position();
                if (!seen.contains(pos) && plan.blocks().get(pos.asLong()) == change.replacement()
                        && ownedBlockMatches(server, sandbox, pos, change.replacement())) {
                    seen.add(pos);
                    changes.add(pos.toShortString() + " " + change.expected() + " -> " + change.replacement());
                }
            }
            if (!changes.isEmpty()) {
                var home = project.house();
                LOGGER.info("[trial-life] home-improved seed={} day={} city={} house={},{},{} paidDay={} "
                                + "woodCost={} stoneCost={} verifiedChanges={}/{} changes={}",
                        seed, day, city.id, home.minX(), home.floorY(), home.minZ(), project.day(),
                        project.woodCost(), project.stoneCost(), seen.size(), project.changes().size(), changes);
            }
        }
    }

    private void sampleRoads(MinecraftServer server, ServerLevel sandbox, City city, ConstructionSurvey survey) {
        int added = 0;
        int addedBeyondFirstPlan = 0;
        List<String> firstPlanExamples = new ArrayList<>();
        List<String> expansionExamples = new ArrayList<>();
        for (var roads = survey.pendingRoads.entrySet().iterator(); roads.hasNext(); ) {
            var road = roads.next();
            long key = road.getKey();
            BlockPos pos = BlockPos.of(key);
            if (!ownedBlockMatches(server, sandbox, pos, road.getValue())) continue;
            survey.witnessedRoads.add(key);
            roads.remove();
            added++;
            boolean expansion = !survey.initialRoads.contains(key);
            if (expansion) addedBeyondFirstPlan++;
            var examples = expansion ? expansionExamples : firstPlanExamples;
            if (examples.size() < IDENTITY_EXAMPLES) examples.add(pos.toShortString());
        }
        if (added > 0) {
            LOGGER.info("[trial-life] road-added seed={} day={} city={} tier={} newRoadBlocks={} "
                            + "beyondFirstPlan={} firstPlanExamples={} expansionExamples={}",
                    seed, day, city.id, survey.plan.tier(), added, addedBeyondFirstPlan, firstPlanExamples, expansionExamples);
        }
    }

    private void sampleHomes(MinecraftServer server, ServerLevel sandbox, City city, BuildGrowth.City report,
                             ConstructionSurvey survey) {
        for (var house : survey.plan.houses()) {
            var site = new HouseSite(house.minX(), house.floorY(), house.minZ());
            if (survey.homes.contains(site)) continue;
            var completed = report.houses().stream().filter(built -> built.minX() == house.minX()
                    && built.minZ() == house.minZ() && built.floorY() == house.floorY() && built.size() == house.size()
                    && built.total() > 0 && built.placed() >= built.total()).findFirst().orElse(null);
            if (completed == null) continue;
            var door = new BlockPos(house.doorX(), house.floorY() + 1, house.doorZ());
            var lower = survey.plan.blocks().get(door.asLong());
            var upper = survey.plan.blocks().get(door.above().asLong());
            if (lower == null || !(lower.getBlock() instanceof DoorBlock)
                    || !ownedBlockMatches(server, sandbox, door, lower)
                    || !ownedBlockMatches(server, sandbox, door.above(), upper)) continue;
            survey.homes.add(site);
            LOGGER.info("[trial-life] home-built seed={} day={} city={} foundedDay={} population={} plot={} "
                            + "site={},{},{} size={} door={} structurePlaced={}/{}",
                    seed, day, city.id, city.foundedDay, city.population, house.index(), site.x(), site.y(), site.z(),
                    house.size(), door.toShortString(), completed.placed(), completed.total());
        }
    }

    private static boolean ownedBlockMatches(MinecraftServer server, ServerLevel sandbox, BlockPos pos, BlockState planned) {
        if (planned == null || planned.isAir() || !CityBuilder.ownsBlock(server, pos)) return false;
        var chunk = sandbox.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4);
        return chunk != null && chunk.getBlockState(pos).is(planned.getBlock());
    }

    private FarmSurvey surveyFarms(MinecraftServer server, ServerLevel sandbox, SimControl sim, City city) {
        var fields = CityBuilder.farmSlotsOf(server, city.id);
        int capacity = 0;
        int placed = 0;
        int loaded = 0;
        int planted = 0;
        int mature = 0;
        int finishedExpansions = 0;
        int approved = sim.civic().extraFields(city.id);
        List<String> expansions = new ArrayList<>();
        for (var field : fields) {
            int fieldPlaced = 0;
            int fieldTilled = 0;
            int fieldPlanted = 0;
            capacity += field.cropCapacity();
            for (int x = field.minX() + 1; x < field.maxX(); x++) {
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    var pos = new BlockPos(x, field.cropY(), z);
                    if (!CityBuilder.ownsFarmCrop(server, city.id, pos)) continue;
                    fieldPlaced++;
                    var chunk = sandbox == null ? null : sandbox.getChunkSource().getChunkNow(x >> 4, z >> 4);
                    if (chunk == null) continue;
                    loaded++;
                    var crop = chunk.getBlockState(pos);
                    if (!chunk.getBlockState(pos.below()).is(Blocks.FARMLAND)) continue;
                    fieldTilled++;
                    if (crop.is(Blocks.WHEAT)) {
                        fieldPlanted++;
                        if (((CropBlock) Blocks.WHEAT).isMaxAge(crop)) mature++;
                    }
                }
            }
            placed += fieldPlaced;
            planted += fieldPlanted;
            if (field.index() < 0) {
                if (fieldPlaced == field.cropCapacity()) finishedExpansions++;
                expansions.add(farmLocation(field) + " placed=" + fieldPlaced + "/"
                        + field.cropCapacity() + " farmland=" + fieldTilled + " wheat=" + fieldPlanted);
                if (seenExpansionSites.computeIfAbsent(city.id, ignored -> new HashSet<>()).add(field)) {
                    LOGGER.info("[trial-life] expansion-site seed={} day={} city={} field={} approved={} capacity={} water={}",
                            seed, day, city.id, farmLocation(field), approved, field.cropCapacity(),
                            field.waterSource().toShortString());
                }
                if (fieldTilled == field.cropCapacity()
                        && seenBuiltExpansions.computeIfAbsent(city.id, ignored -> new HashSet<>()).add(field)) {
                    LOGGER.info("[trial-life] expansion-built seed={} day={} city={} field={} farmland={} wheat={}",
                            seed, day, city.id, farmLocation(field), fieldTilled, fieldPlanted);
                }
            }
        }
        return new FarmSurvey(placed, finishedExpansions < approved,
                "farmSlots=" + fields.size() + " cropCellsPlaced=" + placed + "/" + capacity
                + " cropCellsLoaded=" + loaded + " wheat=" + planted + " matureWheat=" + mature
                + " expansionApproved=" + approved + " expansionFinished=" + finishedExpansions
                + " expansionSites=" + expansions);
    }

    private static String constructionBlockers(MinecraftServer server, ServerLevel sandbox, SimControl sim,
                                               City city, BuildGrowth.City report) {
        if (report == null) return "awaiting-site";
        if (report.queued() == 0) return "queue-empty";
        List<String> observed = new ArrayList<>();
        var demand = CityBuilder.materialDemand(server, city.id);
        if (city.wood < demand.wood()) observed.add("wood-shortage");
        if (city.stone < demand.stone()) observed.add("stone-shortage");
        var target = CityBuilder.nextConstruction(server, city.id);
        if (target != null) {
            var pos = target.pos();
            if (sim.civic().reserved(pos.getX(), pos.getZ())) observed.add("target-column-reserved");
            if (sandbox != null && !constructionChunksLoaded(sandbox, pos)) observed.add("target-area-chunks-unloaded");
        }
        if (observed.isEmpty()) observed.add("unidentified");
        return observed + " target=" + (target == null ? "-" : target.pos().toShortString());
    }

    private static boolean constructionChunksLoaded(ServerLevel sandbox, BlockPos pos) {
        var chunks = sandbox.getChunkSource();
        int x = pos.getX() >> 4;
        int z = pos.getZ() >> 4;
        return chunks.getChunkNow(x, z) != null && chunks.getChunkNow(x - 1, z) != null
                && chunks.getChunkNow(x + 1, z) != null && chunks.getChunkNow(x, z - 1) != null
                && chunks.getChunkNow(x, z + 1) != null;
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
        assessCity(capital, followupDays, failures);
        assessCity(secondCity, followupDays, failures);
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

    private void assessCity(int cityId, int followupDays, List<String> failures) {
        var history = cities.getOrDefault(cityId, Map.of());
        var current = history.get(day);
        if (current == null || current.houses() == 0) failures.add("城 #" + cityId + " 日终没有完工住宅");
        for (long date = splitDay + 1; date <= splitDay + followupDays; date++) {
            if (!history.containsKey(date)) {
                failures.add("城 #" + cityId + " 在分城后第 " + (date - splitDay) + " 天缺席");
                break;
            }
        }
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
        LOGGER.info("[trial-life] window seed={} city={} start={} end={} produced={} consumed={} harvest={} complete={}",
                seed, cityId, day - FOOD_WINDOW + 1, day, produced, consumed, harvest, completeLedger);
    }

    static void skipped(long seed) {
        LOGGER.info("[trial-life] skipped seed={} reason=seed-filter", seed);
    }

    static void failure(long seed, Throwable failure) {
        LOGGER.error("[trial-life] failure seed=" + seed, failure);
    }
}
