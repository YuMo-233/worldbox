package com.yumo233.worldbox.gametest;

import static com.yumo233.worldbox.gametest.LivingWorldGameTest.check;

import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Comparator;
import java.util.EnumMap;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeMap;

import com.yumo233.worldbox.ConfigSimSettings;
import com.yumo233.worldbox.build.BuildGrowth;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.entity.FarmProduction;
import com.yumo233.worldbox.entity.ResidentDeaths;
import com.yumo233.worldbox.entity.RiverFish;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.god.DisasterService;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.Polity;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimEventKind;
import com.yumo233.worldbox.sim.SimRules;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** 各组共用同一份逐日证据。 */
final class LivingWorldEvidence implements AutoCloseable {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final int TICKS_PER_MINUTE = 20 * 60;
    private static final int RECENT_PRODUCTION_DAYS = 12;
    private static final List<Integer> MINUTES = List.of(5, 15, 30, 60);

    private final String group;
    private final boolean disasters;
    private final int raidMinDay;
    private final long seed;
    private final int startTick;
    private final long startNanos = System.nanoTime();
    private final ServerTickSamples tickSamples;
    private final LivingWorldRaidEvidence raidEvidence;
    private final Set<ResidentDeaths.Death> seenDeaths;
    private final LivingWorldPopulationEvidence population = new LivingWorldPopulationEvidence();
    private final Map<SimEventKind, Integer> eventsSinceSample = new EnumMap<>(SimEventKind.class);
    private final ArrayDeque<ProductionDay> recentProduction = new ArrayDeque<>();
    private Set<Integer> previousResidents = Set.of();
    private int checkpoint;
    private long day = -1;
    private int firstSettlementTick;
    private int lastSettlementTick;
    private long eventCount;
    private long foodProduced;
    private long foodConsumed;
    private long recordedDeaths;
    private long missingResidents;
    private long disasterEvents;
    private long wildlifeSpawnEvents;
    private long raidWarnings;
    private long raidsStarted;
    private int peakLiveFish;
    private int peakCompletedHomes;
    private long maxAppliedBlocks;

    LivingWorldEvidence(MinecraftServer server, SimControl sim, String group, ConfigSimSettings settings) {
        this.group = group;
        this.disasters = group.equals("disasters");
        this.raidMinDay = settings.banditRaidMinDay();
        this.seed = sim.seed();
        this.startTick = server.getTickCount();
        this.eventCount = sim.eventCount();
        this.seenDeaths = new HashSet<>(ResidentDeaths.get(server).all());
        var state = GameService.state(server);
        LOGGER.info("[living-world] begin case={} autoDisasters={} preset={} terrainSeed={} simSeed={} size={} "
                        + "speed={} dayTicks={} clients={} participants={} aiPolities={} wildlife={} wildlifeCapacity={} wildlifeRespawnPerDay={} "
                        + "automaticRaids={} raidMinDay={} raidIntervalDays={} riverReplenishment=on riverObserver=fixed_creative "
                        + "checkpointClock=server_ticks_at_20TPS",
                group, disasters, state.mapPreset(), state.roundSeed(), seed, sim.size(), sim.speed(),
                SimControl.TRIAL_DAY_TICKS, server.getPlayerList().getPlayerCount(), state.participants().size(),
                sim.polities().stream().filter(polity -> polity.playerUuid.isEmpty()).count(), sim.creatureCount(),
                sim.creatureRosterCap(), settings.creatureRespawnPerDay(), settings.banditRaidEnabled(),
                raidMinDay, settings.banditRaidIntervalDays());
        this.tickSamples = new ServerTickSamples(server);
        this.raidEvidence = new LivingWorldRaidEvidence(LOGGER, server, sim, group, startTick);
    }

    @Override
    public void close() {
        try {
            raidEvidence.close();
        } finally {
            tickSamples.close();
        }
    }

    long day() {
        return day;
    }

    void observeTick(MinecraftServer server, SimControl sim) {
        int elapsedTicks = server.getTickCount() - startTick;
        collectEvents(sim, elapsedTicks);
        raidEvidence.observeTick(elapsedTicks);
        if (sim.day() != day) sampleDay(server, sim, elapsedTicks);
        check(elapsedTicks - lastSettlementTick <= SimControl.TRIAL_DAY_TICKS + 1, "1 倍速未按时日结");
        if (checkpoint >= MINUTES.size()) return;
        int minute = MINUTES.get(checkpoint);
        int checkpointTick = minute * TICKS_PER_MINUTE;
        if (elapsedTicks < checkpointTick) return;
        check(elapsedTicks == checkpointTick, "遗漏 " + minute + " 分钟检查点所在的服务器 tick");
        check(firstSettlementTick > 0 && day == 1L + (checkpointTick - firstSettlementTick) / SimControl.TRIAL_DAY_TICKS,
                "检查点日期与真实日结次数不一致");
        LOGGER.info("[living-world] checkpoint case={} autoDisasters={} seed={} minute={} day={} population={} "
                        + "foodStock={} foodProducedTotal={} foodConsumedTotal={} recordedDeathsTotal={} "
                        + "completedHomesPeak={} buildAppliedPeak={} disasterEventsTotal={} polities={} mails={} "
                        + "wildlife={} wildlifeSpawnEvents={} raidWarnings={} raidsStarted={} {}",
                group, disasters, seed, minute, day, sim.cities().stream().mapToLong(city -> city.population).sum(),
                sim.cities().stream().mapToLong(city -> city.food).sum(), foodProduced, foodConsumed, recordedDeaths,
                peakCompletedHomes, maxAppliedBlocks, disasterEvents, sim.polities().size(), sim.mails().size(),
                sim.creatureCount(), wildlifeSpawnEvents, raidWarnings, raidsStarted,
                runtime(server, elapsedTicks, CityBuilder.stats(server)));
        population.log(LOGGER, group, seed, day, Integer.toString(minute));
        checkpoint++;
    }

    void sampleDay(MinecraftServer server, SimControl sim, int elapsedTicks) {
        long settledDay = sim.day();
        check(settledDay == day + 1, "日结缺页：" + day + " → " + settledDay);
        if (settledDay > 0) {
            int gap = elapsedTicks - lastSettlementTick;
            // 开局回调与第一次模拟轮询位于不同的 tick 阶段，首日允许一帧观测偏移。
            int dayTicks = SimControl.TRIAL_DAY_TICKS;
            check(gap == dayTicks || settledDay == 1 && Math.abs(gap - dayTicks) == 1,
                    "第 " + settledDay + " 日耗时 " + gap + " tick，应按 " + dayTicks + " tick 日结");
            if (settledDay == 1) firstSettlementTick = elapsedTicks;
        }
        day = settledDay;
        lastSettlementTick = elapsedTicks;
        check(!sim.cities().isEmpty() && !sim.polities().isEmpty(), "观察局已无城或无王国");

        var nations = sim.polities().stream().sorted(Comparator.comparingInt(nation -> nation.id)).toList();
        Map<Integer, CityTrend.Day> ledgers = new HashMap<>();
        for (Polity nation : nations) {
            for (CityTrend trend : sim.cityTrends(nation.id)) {
                if (!trend.days().isEmpty() && trend.days().getLast().day() == day) {
                    ledgers.put(trend.cityId(), trend.days().getLast());
                }
            }
        }
        Map<Integer, BuildGrowth.City> sites = new HashMap<>();
        for (BuildGrowth.City site : CityBuilder.growthReport(server).cities()) sites.put(site.cityId(), site);
        var sandbox = server.getLevel(SandboxDimension.KEY);
        check(sandbox != null, "样本缺少实际沙盘维度");
        var phases = new EnumMap<CivicJob.Stage, Integer>(CivicJob.Stage.class);
        Map<Integer, List<WorkOrder>> activeOrders = new HashMap<>();
        for (CivicJob job : sim.civic().jobs()) {
            phases.merge(job.stage, 1, Integer::sum);
            if (job.active()) {
                activeOrders.computeIfAbsent(job.cityId, id -> new ArrayList<>()).add(
                        new WorkOrder(job.id, job.kind, job.stage, job.worker, job.amount, job.reason));
            }
        }
        Set<Integer> residents = new HashSet<>();
        int completedHomes = 0;
        for (var city : sim.cities().stream().sorted(Comparator.comparingInt(value -> value.id)).toList()) {
            var ledger = ledgers.get(city.id);
            check(day == 0 || ledger != null, "地区 #" + city.id + " 缺少第 " + day + " 日正式账目");
            if (ledger != null) {
                foodProduced += ledger.foodProduced();
                foodConsumed += ledger.foodConsumed();
            }
            var site = sites.get(city.id);
            int homes = CityBuilder.finishedHomes(server, city.id);
            completedHomes += homes;
            for (var resident : sim.residentsOf(city.id)) {
                check(residents.add(resident.id), "居民重复出现在收盘名册中 #" + resident.id);
                population.resident(day, resident);
            }
            var fields = CityBuilder.farmSlotsOf(server, city.id);
            var effectiveCrops = FarmProduction.effectiveCropCount(sandbox, city, fields);
            LOGGER.info("[living-world] city case={} autoDisasters={} day={} id={} polity={} population={} stock={} wood={} stone={} "
                            + "settledPopulation={} settledStock={} produced={} consumed={} cityCauses={} "
                            + "completedHomes={} plannedHomes={} housingShortageDays={} site={} placed={} planned={} queue={} "
                            + "farmSlots={} plannedCropCapacity={} effectiveCropCapacity={} activeOrders={} {}",
                    group, disasters, day, city.id, city.polityId, city.population, city.food, city.wood, city.stone,
                    ledger == null ? null : ledger.population(), ledger == null ? null : ledger.food(),
                    ledger == null ? null : ledger.foodProduced(), ledger == null ? null : ledger.foodConsumed(),
                    ledger == null ? List.of() : ledger.causes(), homes, site == null ? 0 : site.houses().size(),
                    sim.life().housingShortageDays(city.id), site == null ? "ABSENT" : site.phase(),
                    site == null ? 0 : site.placed(), site == null ? 0 : site.total(), site == null ? 0 : site.queued(),
                    fields.size(), fields.stream().mapToInt(field -> field.cropCapacity()).sum(),
                    effectiveCrops.isPresent() ? effectiveCrops.getAsInt() : "UNLOADED",
                    activeOrders.getOrDefault(city.id, List.of()), construction(sandbox, sim, city));
        }
        int inTransit = 0;
        for (CivicJob job : sim.civic().jobs()) population.work(day, job);
        if (sim.armies().stream().anyMatch(army -> army.settling)) {
            for (var expedition : sim.currentState().colonyExpeditions) {
                inTransit += expedition.population();
                for (var resident : expedition.residents()) {
                    check(residents.add(resident.id()), "居民同时出现在城市和开拓队名册中 #" + resident.id());
                    population.inTransit(day, resident.id());
                }
            }
        }
        long missingToday = 0;
        for (int id : previousResidents) {
            if (residents.contains(id)) continue;
            population.departed(id);
            missingToday++;
        }
        previousResidents = residents;
        missingResidents += missingToday;
        var deaths = new HashMap<String, Integer>();
        for (ResidentDeaths.Death death : ResidentDeaths.get(server).all()) {
            if (seenDeaths.add(death)) {
                // 按归并死因分桶：实体伤害链与模拟摘名册对同一种环境危害的两种字面量合成一档。
                deaths.merge(death.day() + "/" + death.canonicalCause(), 1, Integer::sum);
                population.death(death);
                recordedDeaths++;
            }
        }

        var build = CityBuilder.stats(server);
        peakCompletedHomes = Math.max(peakCompletedHomes, completedHomes);
        maxAppliedBlocks = Math.max(maxAppliedBlocks, build.totalApplied());
        LOGGER.info("[living-world] day case={} autoDisasters={} seed={} day={} polities={} cities={} namedResidents={} "
                        + "expeditionPopulation={} rosterDepartures={} deathsByDayAndCause={} events={} "
                        + "diplomacy={} mails={} alliances={} completedHomes={} civicJobs={} wildlife={} activeRaid={} "
                        + "autoDisasterPending={} {} {}",
                group, disasters, seed, day, nations.size(), sim.cities().size(), residents.size(), inTransit, missingToday, deaths,
                eventsSinceSample, diplomaticRelations(sim, nations),
                sim.mails().stream().map(mail -> "#" + mail.id + "/" + mail.type + "/" + mail.status).toList(),
                sim.diplomacyAlliances().size(), completedHomes,
                phases, sim.creatureCount(), sim.activeCreatureRaid() != null, sim.autoDisasterPending(),
                DisasterService.status(server), runtime(server, elapsedTicks, build));
        if (day > 0) {
            recentProduction.addLast(new ProductionDay(day, ledgers));
            if (recentProduction.size() > RECENT_PRODUCTION_DAYS) recentProduction.removeFirst();
        }
        eventsSinceSample.clear();
    }

    private static String construction(ServerLevel level, SimControl sim, City city) {
        var server = level.getServer();
        var demand = CityBuilder.materialDemand(server, city.id);
        int missingWood = Math.max(0, demand.wood() - city.wood);
        int missingStone = Math.max(0, demand.stone() - city.stone);
        var stage = CityBuilder.constructionStage(server, city.id);
        var target = CityBuilder.nextConstruction(server, city.id);
        String targetState = "UNAVAILABLE";
        if (target != null) {
            var pos = target.pos();
            if (sim.civic().reserved(pos.getX(), pos.getZ())) targetState = "RESERVED";
            else if (level.getChunkSource().getChunkNow(pos.getX() >> 4, pos.getZ() >> 4) == null) targetState = "UNLOADED";
            else targetState = "LOADED";
        }
        return "buildStage=" + stage + " buildMissingWood=" + missingWood + " buildMissingStone=" + missingStone
                + " buildRelocating=" + sim.relocating(city.id) + " buildTargetState=" + targetState
                + " buildTarget=" + (target == null ? "-" : target.pos().toShortString());
    }

    private void collectEvents(SimControl sim, int elapsedTicks) {
        long added = sim.eventCount() - eventCount;
        if (added == 0) return;
        check(added >= 0 && added <= SimControl.MAX_EVENTS, "事件环无法完整提供本次采样区间的事件，共 " + added + " 条");
        var recent = sim.recentEvents((int) added);
        check(recent.size() == added, "事件数量与生产日志计数不一致");
        eventCount = sim.eventCount();
        for (var event : recent) {
            eventsSinceSample.merge(event.kind(), 1, Integer::sum);
            population.event(LOGGER, group, seed, event);
            raidEvidence.event(event, elapsedTicks);
            switch (event.kind()) {
                case CREATURE_SPAWNED -> wildlifeSpawnEvents++;
                case RAID_WARNED -> raidWarnings++;
                case RAID_STARTED -> raidsStarted++;
                case DISASTER_FIRE, DISASTER_QUAKE, DISASTER_PLAGUE, DISASTER_DROUGHT, DISASTER_FLOOD, DISASTER_SWARM -> {
                    disasterEvents++;
                    LOGGER.info("[living-world] disaster case={} autoDisasters={} seed={} day={} kind={} polity={} x={} z={} values={}",
                            group, disasters, seed, event.day(), event.kind(), event.polityId(), event.x(), event.z(),
                            Arrays.toString(event.params()));
                }
                default -> { }
            }
        }
    }

    private static List<String> diplomaticRelations(SimControl sim, List<Polity> nations) {
        var relations = new ArrayList<String>();
        for (int i = 0; i < nations.size(); i++) {
            int first = nations.get(i).id;
            for (int j = i + 1; j < nations.size(); j++) {
                int second = nations.get(j).id;
                relations.add(first + "/" + second + "=" + sim.stance(first, second));
            }
        }
        return relations;
    }

    private String runtime(MinecraftServer server, int elapsedTicks, CityBuilder.Stats build) {
        var sandbox = server.getLevel(SandboxDimension.KEY);
        check(sandbox != null, "样本缺少实际沙盘维度");
        int entities = 0;
        int liveFish = 0;
        for (var entity : sandbox.getAllEntities()) {
            entities++;
            if (RiverFish.edible(entity)) liveFish++;
        }
        peakLiveFish = Math.max(peakLiveFish, liveFish);
        double wallSeconds = (System.nanoTime() - startNanos) / 1_000_000_000.0;
        var ticks = tickSamples.snapshot();
        check(ticks.ticks() > 0 || elapsedTicks == 0, "服务端性能样本缺少完整 tick 数据");
        return String.format(java.util.Locale.ROOT,
                "elapsedTicks=%d wallSeconds=%.3f observedTicksPerSecond=%.2f fullTickSamples=%d mspt=%.3f "
                + "p95Mspt=%.3f budgetTps=%.2f chunks=%d entities=%d liveHabitatFish=%d buildTickMs=%.3f "
                + "buildPeakTickMs=%.3f buildQueue=%d buildApplied=%d",
                elapsedTicks, wallSeconds, elapsedTicks / wallSeconds, ticks.ticks(), ticks.meanMillis(), ticks.p95Millis(),
                ticks.tps(), sandbox.getChunkSource().getLoadedChunksCount(),
                entities, liveFish, build.lastTickNanos() / 1_000_000.0, build.maxTickNanos() / 1_000_000.0,
                build.queued(), build.totalApplied());
    }

    void verify(int days) {
        check(day == days && checkpoint == MINUTES.size(), "长测缺少连续日结或分钟检查点");
        check(recentProduction.size() == RECENT_PRODUCTION_DAYS, "长测缺少末段 12 天的产耗账目");
        check(foodProduced > 0 && foodConsumed > 0, "实物粮日账没有观测到真实入库和消耗");
        check(peakCompletedHomes > 0 && maxAppliedBlocks > 0, "长测没有观测到真实施工和完工住宅");
        check(wildlifeSpawnEvents > 0, "未观测到野兽自动补种事件");
        check(raidMinDay > days || raidWarnings > 0, "已到生产规则规定的袭城日，但缺少袭城预警");
        check(raidMinDay + SimRules.CREATURE_RAID_WARN_DAYS > days || raidsStarted > 0, "预警期已过但未观测到自动袭城开始");
        check(peakLiveFish > 0, "固定河段未观测到由正式鱼巢补出的活鱼");
        check(disasters ? disasterEvents > 0 : disasterEvents == 0, "分组的灾害落地事件数量异常：" + disasterEvents);
    }

    void logSuccess() {
        logRecentProduction();
        population.log(LOGGER, group, seed, day, "final");
        LOGGER.info("[living-world] PASS case={} autoDisasters={} seed={} days={} checkpoints={} foodProduced={} foodConsumed={} "
                        + "recordedDeaths={} rosterDepartures={} disasterEvents={} completedHomesPeak={} buildAppliedPeak={} "
                        + "wildlifeSpawnEvents={} raidWarnings={} raidsStarted={} liveHabitatFishPeak={}",
                group, disasters, seed, day, MINUTES, foodProduced, foodConsumed, recordedDeaths, missingResidents, disasterEvents,
                peakCompletedHomes, maxAppliedBlocks, wildlifeSpawnEvents, raidWarnings, raidsStarted, peakLiveFish);
    }

    private void logRecentProduction() {
        Map<Integer, List<FoodDay>> byCity = new TreeMap<>();
        for (var sample : recentProduction) {
            sample.ledgers().forEach((city, ledger) -> byCity.computeIfAbsent(city, id -> new ArrayList<>())
                    .add(new FoodDay(sample.day(), ledger.foodProduced(), ledger.foodConsumed())));
        }
        byCity.forEach((city, days) -> LOGGER.info("[living-world] recent-production case={} seed={} city={} fromDay={} toDay={} "
                        + "produced={} consumed={} daily={}", group, seed, city, recentProduction.getFirst().day(),
                recentProduction.getLast().day(), days.stream().mapToLong(FoodDay::produced).sum(),
                days.stream().mapToLong(FoodDay::consumed).sum(), days));
    }

    static void logFailure(String group, LivingWorldEvidence evidence, Throwable failure) {
        if (evidence != null) evidence.logRecentProduction();
        LOGGER.error("[living-world] FAIL case=" + group + " observedDay="
                + (evidence == null ? "unavailable" : evidence.day()) + " checkpoints="
                + (evidence == null ? 0 : evidence.checkpoint), failure);
    }

    private record ProductionDay(long day, Map<Integer, CityTrend.Day> ledgers) {}
    private record FoodDay(long day, int produced, int consumed) {}
    private record WorkOrder(int id, CivicJob.Kind kind, CivicJob.Stage stage, int worker, int cargo, String reason) {}
}
