package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.entity.FarmProduction;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.far.SandboxHeightmapFactory;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.TicketType;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.neoforged.neoforge.common.util.FakePlayer;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/** Runs populated cities through the registered simulation and resident entity ticks. */
@GameTestHolder("living_load")
@PrefixGameTestTemplate(false)
public class PopulationLoadGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final String POPULATION_PROPERTY = "worldbox.living.population";
    private static final int BOARD_SIZE = 512;
    private static final int CITY_COUNT = 16;
    private static final int SITE_MARGIN = 16;
    private static final int SITE_STEP = 4;
    private static final int SPEED = 4;
    private static final int WARMUP_TICKS = 80;
    private static final double MAX_P95_MILLIS = 50.0;
    private static final double MIN_TPS = 19.0;
    private static final int FORMULA_MEASURED_TICKS = 200;
    private static final int PHYSICAL_MEASURED_TICKS =
            (SimRules.AI_DIPLOMACY_PERIOD * SimControl.TRIAL_DAY_TICKS + SPEED - 1) / SPEED;
    private static final int TIMEOUT_TICKS = WARMUP_TICKS + PHYSICAL_MEASURED_TICKS + 20;
    private static final int OPENING_RATION_DAYS = SimRules.AI_DIPLOMACY_PERIOD + 3;
    private static final TicketType<ChunkPos> OBSERVER_TICKET =
            TicketType.create("living_load_observer", Comparator.comparingLong(ChunkPos::toLong));

    @GameTest(template = "empty", batch = "living_load_0100", timeoutTicks = TIMEOUT_TICKS)
    public static void population100(GameTestHelper helper) {
        run(helper, 100);
    }

    @GameTest(template = "empty", batch = "living_load_1000", timeoutTicks = TIMEOUT_TICKS)
    public static void population1000(GameTestHelper helper) {
        run(helper, 1_000);
    }

    @GameTest(template = "empty", batch = "living_load_10000", timeoutTicks = TIMEOUT_TICKS)
    public static void population10000(GameTestHelper helper) {
        run(helper, 10_000);
    }

    private static void run(GameTestHelper helper, int target) {
        String selected = System.getProperty(POPULATION_PROPERTY);
        boolean physical = selected == null || !selected.equals("formula") && !selected.startsWith("formula:");
        if (!physical) selected = selected.equals("formula") ? null : selected.substring("formula:".length());
        if (selected != null && !List.of("100", "1000", "10000").contains(selected)) {
            helper.fail("Invalid " + POPULATION_PROPERTY + ": " + selected);
            return;
        }
        if (selected != null && !selected.equals(Integer.toString(target))) {
            LOGGER.info("[living-load] target={} skipped selected={}", target, selected);
            helper.succeed();
            return;
        }

        Scenario scenario = new Scenario(helper.getLevel().getServer(), target, physical);
        step(helper, scenario, () -> {
            scenario.open();
            helper.runAfterDelay(WARMUP_TICKS + 1, () -> step(helper, scenario, () -> {
                scenario.beginMeasurement();
                helper.runAfterDelay(scenario.measuredTicks + 1, () -> step(helper, scenario, () -> {
                    scenario.report();
                    scenario.close();
                    helper.succeed();
                }));
            }));
        });
    }

    private static void step(GameTestHelper helper, Scenario scenario, Runnable action) {
        try {
            action.run();
        } catch (RuntimeException | AssertionError failure) {
            try {
                scenario.close();
            } catch (RuntimeException cleanupFailure) {
                failure.addSuppressed(cleanupFailure);
            }
            LOGGER.error("[living-load] target={} failed", scenario.target, failure);
            helper.fail(failure.toString());
        }
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }

    // GameTestServer 不等待下一刻，同时核对完整刻处理能力和包含刻间开销的持续速率。
    static boolean meetsTarget(ServerTickSamples.Stats stats, long wallNanos) {
        return stats.p95Millis() > 0 && stats.p95Millis() <= MAX_P95_MILLIS
                && stats.sustainedTps(wallNanos) >= MIN_TPS;
    }

    private static final class Scenario implements AutoCloseable {
        private final MinecraftServer server;
        private final int target;
        private final boolean physical;
        private final int measuredTicks;
        private final SandboxParams previous = SandboxParams.get();
        private ServerLevel level;
        private SandboxSim sim;
        private FakePlayer observer;
        private ChunkPos observerChunk;
        private int observerDistance;
        private ServerTickSamples samples;
        private Population measuredStart;
        private long wallStartNanos;

        private Scenario(MinecraftServer server, int target, boolean physical) {
            this.server = server;
            this.target = target;
            this.physical = physical;
            this.measuredTicks = physical ? PHYSICAL_MEASURED_TICKS : FORMULA_MEASURED_TICKS;
        }

        private void open() {
            GameService.resetForTesting(server);
            SandboxParams.set(new SandboxParams(BOARD_SIZE));
            SandboxLevelFixture.resetTerrain(server);
            level = SandboxLevelFixture.get(server);
            check(level != null, "Sandbox dimension is missing");
            SimHost.clearSaved(server);
            SimHost.reset(server);
            sim = SimHost.startEmpty(server);
            check(sim != null && sim.size() == BOARD_SIZE, "Expected a 512-block sandbox");
            if (physical) {
                var game = GameService.state(server);
                game.setTrial(true);
                game.setPhase(GamePhase.RUNNING);
                sim.setTrialFrontier(true);
                checkPhysicalMode();
            }

            City watchCity = seedCities();
            var ids = new HashSet<Integer>();
            for (City city : sim.cities()) {
                for (var resident : sim.residentsOf(city.id)) ids.add(resident.id);
            }
            check(ids.size() == target && sim.residentCount() == target,
                    "Expected " + target + " unique resident records, found " + ids.size());
            if (physical) watchCity = openTrialCapital();
            observe(watchCity);
            LOGGER.info("[living-load] target={} mode={} autonomous={} seeded={} cities={} seed={} speed={} radius={} entityCap={} "
                            + "worldSeed={} buildBudgetMs={} observerX={} observerZ={} observerTicketDistance={}",
                    target, mode(), sim.autonomousRealm(), ids.size(), sim.cities().size(), sim.seed(), SPEED,
                    Config.RESIDENT_ENTITY_RADIUS.get(), Config.RESIDENT_ENTITY_CAP.get(),
                    server.getWorldData().worldGenOptions().seed(), Config.BUILD_TICK_BUDGET_MILLIS.get(),
                    watchCity.x, watchCity.z, observerDistance);
            sim.setSpeed(SPEED);
            samples = new ServerTickSamples(server, Math.max(WARMUP_TICKS, measuredTicks));
            wallStartNanos = System.nanoTime();
        }

        private int residentsFor(int index) {
            return target / CITY_COUNT + (index < target % CITY_COUNT ? 1 : 0);
        }

        private City seedCities() {
            int[] kingdoms = {
                    sim.foundPolity("Load North", 0xFF4FA3FF),
                    sim.foundPolity("Load South", 0xFFE1B34D),
                    sim.foundPolity("Load West", 0xFF7CBD79)
            };
            int spacing = sim.settleMinDistance();
            check(spacing > 0, "Expected a positive settlement spacing, found " + spacing);
            int capitalResidents = residentsFor(0);
            int capitalId = sim.nextCityId();
            int capitalTier = SimRules.tierForPopulation(capitalResidents);
            // 先按真实下一城编号和实际人口取试玩候选首都；此时还没有城，试算用的编号就是首都落位后的编号。
            var choices = SetupService.trialCapitalChoices(server, capitalResidents, capitalId);
            var map = SandboxHeightmapFactory.baseMap(level, sim.size(), SandboxParams.get().seaLevel());
            Site capital = null;
            var rejected = new StringBuilder();
            for (var start : choices.starts()) {
                if (!SetupService.homesteadCenter(level, start.x(), start.z(), capitalResidents)) {
                    rejected.append(' ').append(start.id()).append('@').append(start.x()).append(',').append(start.z())
                            .append(":center");
                    continue;
                }
                var site = CityLayout.trialSite(sim.seed(), capitalId, start.x(), start.z(), capitalTier,
                        capitalResidents, SimControl.TRIAL_DAY_TICKS, map);
                if (site.oneDayCropCapacity() > 0) {
                    capital = new Site(start.x(), start.z());
                    LOGGER.info("[living-load] target={} capitalStart={} at={},{} population={} tier={} starterCrops={} oneDayCrops={} homes={} choices={}",
                            target, start.id(), start.x(), start.z(), capitalResidents, capitalTier,
                            site.cropCapacity(), site.oneDayCropCapacity(), site.homePlots(), choices.starts().size());
                    break;
                }
                rejected.append(' ').append(start.id()).append('@').append(start.x()).append(',').append(start.z())
                        .append(":crops=").append(site.cropCapacity()).append(",oneDay=").append(site.oneDayCropCapacity());
            }
            check(capital != null, "No trial capital start has a one-day starter field for " + capitalResidents
                    + " residents at city #" + capitalId + "; rejected=" + rejected);

            List<Site> candidates = spacedCandidates(residentsFor(0));
            List<Site> taken = new ArrayList<>();
            int cityId = sim.foundCityForce(kingdoms[0], capital.x(), capital.z(), capitalResidents, "Load City 1");
            check(cityId == capitalId, "Expected the trial capital to take city #" + capitalId + ", found #" + cityId);
            City watchCity = sim.city(cityId);
            if (physical) watchCity.food = OPENING_RATION_DAYS * CivicFood.dailyNeed(watchCity);
            taken.add(capital);
            LOGGER.info("[living-load] target={} spacing={} candidates={} city=1 x={} z={} population={} tier={}",
                    target, spacing, candidates.size(), capital.x(), capital.z(), capitalResidents, capitalTier);
            for (int index = 1; index < CITY_COUNT; index++) {
                int residents = residentsFor(index);
                Site site = nextSpacedSite(candidates, taken, spacing, residents);
                check(site != null, "Could not place load city #" + (index + 1) + " at least " + spacing
                        + " blocks from " + taken.size() + " cities");
                int id = sim.foundCityForce(kingdoms[index % kingdoms.length], site.x(), site.z(), residents,
                        "Load City " + (index + 1));
                City city = sim.city(id);
                if (physical) city.food = OPENING_RATION_DAYS * CivicFood.dailyNeed(city);
                long nearest = nearestSquared(taken, site);
                taken.add(site);
                LOGGER.info("[living-load] target={} spacing={} city={} x={} z={} population={} tier={} nearest={}",
                        target, spacing, index + 1, site.x(), site.z(), residents, city.tier,
                        (int) Math.round(Math.sqrt(nearest)));
            }
            check(taken.size() == CITY_COUNT, "Expected " + CITY_COUNT + " populated sites, found " + taken.size());
            return watchCity;
        }

        /** 与正式建城同一口径：地形可建、地力承载得起最大一份人口。 */
        private List<Site> spacedCandidates(int residents) {
            List<Site> candidates = new ArrayList<>();
            int size = sim.size();
            for (int z = SITE_MARGIN; z <= size - SITE_MARGIN; z += SITE_STEP) {
                for (int x = SITE_MARGIN; x <= size - SITE_MARGIN; x += SITE_STEP) {
                    if (!sim.isSettleable(x, z)) continue;
                    if (SimRules.capacityFor(sim.foodYieldAt(x, z)) >= residents) candidates.add(new Site(x, z));
                }
            }
            return candidates;
        }

        /** 在可承载且离每座已选城市都不小于 spacing 的候选里取最远的一个，把其余 15 城铺开。 */
        private Site nextSpacedSite(List<Site> candidates, List<Site> taken, int spacing, int residents) {
            long minimum = (long) spacing * spacing;
            Site best = null;
            long bestSquared = -1;
            for (Site candidate : candidates) {
                if (SimRules.capacityFor(sim.foodYieldAt(candidate.x(), candidate.z())) < residents) continue;
                long nearest = nearestSquared(taken, candidate);
                if (nearest >= minimum && nearest > bestSquared) {
                    best = candidate;
                    bestSquared = nearest;
                }
            }
            return best;
        }

        private static long nearestSquared(List<Site> sites, Site point) {
            long nearest = Long.MAX_VALUE;
            for (Site site : sites) {
                long dx = (long) point.x() - site.x();
                long dz = (long) point.z() - site.z();
                nearest = Math.min(nearest, dx * dx + dz * dz);
            }
            return nearest;
        }

        private City openTrialCapital() {
            var map = SandboxHeightmapFactory.baseMap(level, sim.size(), SandboxParams.get().seaLevel());
            for (City city : sim.cities()) {
                if (!SetupService.homesteadCenter(level, city.x, city.z, city.population)) continue;
                var site = CityLayout.trialSite(sim.seed(), city.id, city.x, city.z, city.tier, city.population,
                        SimControl.TRIAL_DAY_TICKS, map);
                if (site.oneDayCropCapacity() == 0) continue;
                LOGGER.info("[living-load] target={} trialCapital={} x={} z={} tier={} starterCrops={} oneDayCrops={}",
                        target, city.id, city.x, city.z, city.tier, site.cropCapacity(), site.oneDayCropCapacity());
                long failures = CityBuilder.setBlockFailures(server);
                CityBuilder.placeTrialCapital(server, level, sim, city);
                check(CityBuilder.placedOf(server, city.id) > 0 && CityBuilder.setBlockFailures(server) == failures,
                        "Could not build the observed trial capital #" + city.id);
                return city;
            }
            throw new AssertionError("No seeded load city has a valid capital center and starter fields; seed=" + sim.seed());
        }

        private void observe(City city) {
            observerChunk = new ChunkPos(city.x >> 4, city.z >> 4);
            // Match HouseholdWatchEvidence: spectator tickets cover the near radius, recycling margin and ticking levels.
            observerDistance = 2 + Math.ceilDiv(Config.RESIDENT_ENTITY_RADIUS.get() + 4, 16);
            level.getChunkSource().addRegionTicket(OBSERVER_TICKET, observerChunk, observerDistance, observerChunk);
            observer = new FakePlayer(level, new GameProfile(new UUID(42L, target), "PopulationWatch"));
            observer.setGameMode(GameType.SPECTATOR);
            observer.setNoGravity(true);
            observer.moveTo(city.x + 0.5, SandboxParams.get().seaLevel() + 32.0, city.z + 0.5, 0, 0);
            level.addNewPlayer(observer);
            check(level.players().contains(observer) && SandboxParams.get().nearEntities(observer.getEyeY()),
                    "Could not add the near-view observer");
        }

        private Population population() {
            int total = sim.residentCount();
            var center = new SimControl.Point(observer.getX(), observer.getZ());
            int near = sim.activeResidentPins(List.of(center), Config.RESIDENT_ENTITY_RADIUS.get(), total).size();
            long real = ResidentEntityService.residentsIn(level).stream().filter(Entity::isAlive)
                    .mapToInt(resident -> resident.getResidentId()).distinct().count();
            return new Population(sim.day(), total, near, total - near, real);
        }

        private void beginMeasurement() {
            long wallNanos = System.nanoTime() - wallStartNanos;
            var warmup = samples.snapshot();
            measuredStart = population();
            log("warmup", warmup, wallNanos, measuredStart);
            if (physical) reportCities("warmup", 0);
            check(warmup.ticks() == WARMUP_TICKS, "Expected " + WARMUP_TICKS + " warmup samples");
            check(measuredStart.near() > 0 && measuredStart.far() > 0 && measuredStart.real() > 0,
                    "Warmup must exercise both near and far rosters and materialize resident entities");
            samples.reset();
            wallStartNanos = System.nanoTime();
        }

        private void report() {
            long wallNanos = System.nanoTime() - wallStartNanos;
            var measured = samples.snapshot();
            var end = population();
            log("measurement", measured, wallNanos, end);
            check(measured.ticks() == measuredTicks && measured.p95Millis() > 0,
                    "Expected " + measuredTicks + " complete timed ticks");
            check(end.day() > measuredStart.day(), "Production simulation did not advance during measurement");
            check(end.near() > 0 && end.far() > 0 && end.real() > 0,
                    "Measurement must retain near and far residents and live resident entities");
            if (physical) {
                var production = reportCities("measurement", measuredStart.day());
                checkPhysicalMode();
                check(end.day() / SimRules.AI_DIPLOMACY_PERIOD > measuredStart.day() / SimRules.AI_DIPLOMACY_PERIOD,
                        "Measurement must span a production AI diplomacy cycle");
                LOGGER.info("[living-load] target={} mode={} rationedResidents={} deliveredMaterialsSinceOpening={}",
                        target, mode(), production.rationed(), production.delivered());
                check(production.rationed() > 0, "Expected actual resident rations from measured daily settlement");
                check(production.delivered() > 0, "Expected at least one autonomous worker delivery");
                check(meetsTarget(measured, wallNanos),
                        "Expected measurement p95 <= " + MAX_P95_MILLIS + " ms and sustained TPS >= " + MIN_TPS
                        + ", got p95=" + measured.p95Millis() + " ms, sustained TPS=" + measured.sustainedTps(wallNanos));
            }
        }

        private Production reportCities(String phase, long rationAfterDay) {
            long rationed = 0;
            long delivered = 0;
            for (City city : sim.cities()) {
                long cityRationed = sim.residentsOf(city.id).stream()
                        .filter(person -> person.lastRationDay() > rationAfterDay).count();
                rationed += cityRationed;
                var book = sim.civic();
                var town = book.town(city.id);
                long cityDelivered = town == null ? 0 : (long) town.grain + town.game + town.wood + town.stone
                        + town.coal + town.iron + town.diamond;
                delivered += cityDelivered;
                var fields = CityBuilder.farmSlotsOf(server, city.id);
                var crops = FarmProduction.effectiveCropCount(level, city, fields);
                var demand = CityBuilder.materialDemand(server, city.id);
                var orders = book.jobs().stream().filter(job -> job.cityId == city.id)
                        .map(Scenario::describeOrder).toList();
                LOGGER.info("[living-load-city] target={} phase={} day={} trialTime={} city={} x={} z={} tier={} "
                                + "population={} rationed={} food={} dailyNeed={} stage={} placed={} homes={} "
                                + "wood={} stone={} requiredWood={} requiredStone={} fields={} usableCrops={} matureLoadedWheat={} "
                                + "delivered={} grainDelivered={} gameDelivered={} hunting={} fishing={} huntCargo={} orders={}",
                        target, phase, sim.day(), sim.trialTime(), city.id, city.x, city.z, city.tier, city.population,
                        cityRationed, city.food, CivicFood.dailyNeed(city), CityBuilder.constructionStage(server, city.id),
                        CityBuilder.placedOf(server, city.id), CityBuilder.finishedHomes(server, city.id),
                        city.wood, city.stone, demand.wood(), demand.stone(), fields.size(),
                        crops.isPresent() ? Integer.toString(crops.getAsInt()) : "unloaded", matureWheat(city, fields),
                        cityDelivered, town == null ? 0 : town.grain, town == null ? 0 : town.game,
                        book.huntPursuit(city.id) != null, book.fishingOrder(city.id) != null,
                        book.huntCargo(city.id) != null, orders);
            }
            return new Production(rationed, delivered);
        }

        private int matureWheat(City city, List<CityLayout.FarmSlot> fields) {
            int mature = 0;
            var crop = new BlockPos.MutableBlockPos();
            for (var field : fields) {
                for (int z = field.minZ() + 1; z < field.maxZ(); z++) {
                    for (int x = field.minX() + 1; x < field.maxX(); x++) {
                        var chunk = level.getChunkSource().getChunkNow(x >> 4, z >> 4);
                        if (chunk == null) continue;
                        crop.set(x, field.cropY(), z);
                        var state = chunk.getBlockState(crop);
                        if (state.is(Blocks.WHEAT) && ((CropBlock) Blocks.WHEAT).isMaxAge(state)
                                && CityBuilder.ownsFarmCrop(server, city.id, crop)) mature++;
                    }
                }
            }
            return mature;
        }

        private static String describeOrder(CivicJob job) {
            return "#%d:%s/%s:%s worker=%d at=%d,%d,%d progress=%d cargo=%d delivered=%d failures=%d wait=%d reason=%s"
                    .formatted(job.id, job.kind, job.preferred, job.stage, job.worker, job.x, job.y, job.z,
                            job.progress, job.amount, job.delivered, job.failures, job.waitTicks, job.reason);
        }

        private void checkPhysicalMode() {
            check(GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.RUNNING
                            && sim.usesPhysicalFood() && sim.autonomousRealm(),
                    "Expected a running autonomous trial with physical food");
        }

        private String mode() {
            return physical ? "physical" : "formula";
        }

        private void log(String phase, ServerTickSamples.Stats stats, long wallNanos, Population population) {
            double wallSeconds = wallNanos / 1_000_000_000.0;
            LOGGER.info("[living-load] target={} mode={} phase={} ticks={} meanMs={} p95Ms={} estimatedTps={} "
                            + "wallSeconds={} wallTps={} "
                            + "day={} roster={} near={} far={} real={} sustainedTps={} meetsTarget={}",
                    target, mode(), phase, stats.ticks(), stats.meanMillis(), stats.p95Millis(), stats.tps(),
                    wallSeconds, stats.ticks() / wallSeconds,
                    population.day(), population.total(), population.near(), population.far(), population.real(),
                    stats.sustainedTps(wallNanos), meetsTarget(stats, wallNanos));
            for (var cadence : ServerTickSamples.Cadence.values()) {
                var group = samples.atCadence(cadence);
                if (group.isEmpty()) continue;
                var timing = ServerTickSamples.summarize(group, group.size());
                var peak = group.stream().max(Comparator.comparingLong(ServerTickSamples.Tick::total)).orElseThrow();
                LOGGER.info("[living-load-time] target={} mode={} phase={} cadence={} ticks={} meanMs={} p95Ms={} "
                                + "over50={} rosterVisits={} meanBeforePostMs={} meanCivicMs={} meanRosterWithinCivicMs={} "
                                + "meanResidentsMs={} meanOtherPostMs={} peakTick={} peakMs={} peakBeforePostMs={} "
                                + "peakCivicMs={} peakRosterWithinCivicMs={} peakResidentsMs={} peakOtherPostMs={}",
                        target, mode(), phase, cadence, group.size(), timing.meanMillis(), timing.p95Millis(),
                        group.stream().filter(t -> t.total() > MAX_P95_MILLIS * 1_000_000).count(),
                        group.stream().mapToLong(ServerTickSamples.Tick::visits).sum(),
                        meanMs(group, ServerTickSamples.Tick::beforePost), meanMs(group, ServerTickSamples.Tick::civic),
                        meanMs(group, ServerTickSamples.Tick::roster), meanMs(group, ServerTickSamples.Tick::residents),
                        meanMs(group, ServerTickSamples.Tick::otherPost), peak.number(), peak.total() / 1e6,
                        peak.beforePost() / 1e6, peak.civic() / 1e6, peak.roster() / 1e6, peak.residents() / 1e6,
                        peak.otherPost() / 1e6);
            }
        }

        private static double meanMs(List<ServerTickSamples.Tick> group,
                                     java.util.function.ToLongFunction<ServerTickSamples.Tick> nanos) {
            return group.stream().mapToLong(nanos).average().orElseThrow() / 1e6;
        }

        @Override
        public void close() {
            try {
                if (samples != null) samples.close();
                if (sim != null) sim.setSpeed(0);
                if (observer != null && level.players().contains(observer)) {
                    level.removePlayerImmediately(observer, Entity.RemovalReason.DISCARDED);
                }
                if (observerChunk != null) {
                    level.getChunkSource().removeRegionTicket(OBSERVER_TICKET, observerChunk, observerDistance, observerChunk);
                }
                SimHost.clearSaved(server);
                SimHost.reset(server);
            } finally {
                if (physical) GameService.resetForTesting(server);
                SandboxParams.set(previous);
            }
        }
    }

    private record Site(int x, int z) {}

    private record Population(long day, int total, int near, int far, long real) {}

    private record Production(long rationed, long delivered) {}
}
