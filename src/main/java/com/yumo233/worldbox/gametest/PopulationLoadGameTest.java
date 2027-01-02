package com.yumo233.worldbox.gametest;

import java.util.ArrayList;
import java.util.HashSet;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.entity.ResidentEntityService;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.CivicFood;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.entity.Entity;
import net.minecraft.world.level.ChunkPos;
import net.minecraft.world.level.GameType;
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
    private static final int SPEED = 4;
    private static final int WARMUP_TICKS = 80;
    private static final int FORMULA_MEASURED_TICKS = 200;
    private static final int PHYSICAL_MEASURED_TICKS =
            (SimRules.AI_DIPLOMACY_PERIOD * SimControl.TRIAL_DAY_TICKS + SPEED - 1) / SPEED;
    private static final int TIMEOUT_TICKS = WARMUP_TICKS + PHYSICAL_MEASURED_TICKS + 20;
    private static final int OPENING_RATION_DAYS = SimRules.AI_DIPLOMACY_PERIOD + 3;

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

    private static final class Scenario implements AutoCloseable {
        private final MinecraftServer server;
        private final int target;
        private final boolean physical;
        private final int measuredTicks;
        private final SandboxParams previous = SandboxParams.get();
        private final List<ChunkPos> forcedChunks = new ArrayList<>();
        private ServerLevel level;
        private SandboxSim sim;
        private FakePlayer observer;
        private ServerTickSamples samples;
        private Population measuredStart;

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
            observe(watchCity);
            LOGGER.info("[living-load] target={} mode={} autonomous={} seeded={} cities={} seed={} speed={} radius={} entityCap={} "
                            + "observerX={} observerZ={}",
                    target, mode(), sim.autonomousRealm(), ids.size(), sim.cities().size(), sim.seed(), SPEED,
                    Config.RESIDENT_ENTITY_RADIUS.get(), Config.RESIDENT_ENTITY_CAP.get(), watchCity.x, watchCity.z);
            sim.setSpeed(SPEED);
            samples = new ServerTickSamples(server);
        }

        private City seedCities() {
            int[] kingdoms = {
                    sim.foundPolity("Load North", 0xFF4FA3FF),
                    sim.foundPolity("Load South", 0xFFE1B34D),
                    sim.foundPolity("Load West", 0xFF7CBD79)
            };
            int created = 0;
            City watchCity = null;
            for (int z = 40; z < BOARD_SIZE - 32 && created < CITY_COUNT; z += 72) {
                for (int x = 40; x < BOARD_SIZE - 32 && created < CITY_COUNT; x += 72) {
                    int residents = target / CITY_COUNT + (created < target % CITY_COUNT ? 1 : 0);
                    Site site = settleableSite(x, z, residents);
                    if (site == null) continue;
                    int cityId = sim.foundCityForce(kingdoms[created % kingdoms.length], site.x(), site.z(),
                            residents, "Load City " + (created + 1));
                    City city = sim.city(cityId);
                    if (physical) city.food = OPENING_RATION_DAYS * CivicFood.dailyNeed(city);
                    if (watchCity == null) watchCity = city;
                    created++;
                }
            }
            check(created == CITY_COUNT, "Expected " + CITY_COUNT + " populated sites, found " + created);
            return watchCity;
        }

        private Site settleableSite(int centerX, int centerZ, int residents) {
            Site best = null;
            double bestYield = 0;
            for (int z = centerZ - 16; z <= centerZ + 16; z += 4) {
                for (int x = centerX - 16; x <= centerX + 16; x += 4) {
                    if (!sim.isSettleable(x, z)) continue;
                    double yield = sim.foodYieldAt(x, z);
                    if (yield > bestYield && SimRules.capacityFor(yield) >= residents) {
                        bestYield = yield;
                        best = new Site(x, z);
                    }
                }
            }
            return best;
        }

        private void observe(City city) {
            var home = new ChunkPos(city.x >> 4, city.z >> 4);
            for (int z = home.z - 1; z <= home.z + 1; z++) {
                for (int x = home.x - 1; x <= home.x + 1; x++) {
                    if (level.setChunkForced(x, z, true)) forcedChunks.add(new ChunkPos(x, z));
                    level.getChunk(x, z);
                }
            }
            observer = new FakePlayer(level, new GameProfile(new UUID(42L, target), "PopulationWatch"));
            observer.setGameMode(GameType.SPECTATOR);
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
            measuredStart = population();
            var warmup = samples.snapshot();
            log("warmup", warmup, measuredStart);
            check(warmup.ticks() == WARMUP_TICKS, "Expected " + WARMUP_TICKS + " warmup samples");
            check(measuredStart.near() > 0 && measuredStart.far() > 0 && measuredStart.real() > 0,
                    "Warmup must exercise both near and far rosters and materialize resident entities");
            samples.reset();
        }

        private void report() {
            var end = population();
            var measured = samples.snapshot();
            log("measurement", measured, end);
            check(measured.ticks() == measuredTicks && measured.p95Millis() > 0,
                    "Expected " + measuredTicks + " complete timed ticks");
            check(end.day() > measuredStart.day(), "Production simulation did not advance during measurement");
            check(end.near() > 0 && end.far() > 0 && end.real() > 0,
                    "Measurement must retain near and far residents and live resident entities");
            if (physical) {
                checkPhysicalMode();
                check(end.day() / SimRules.AI_DIPLOMACY_PERIOD > measuredStart.day() / SimRules.AI_DIPLOMACY_PERIOD,
                        "Measurement must span a production AI diplomacy cycle");
                long rationed = 0;
                long delivered = 0;
                for (City city : sim.cities()) {
                    rationed += sim.residentsOf(city.id).stream()
                            .filter(person -> person.lastRationDay() > measuredStart.day()).count();
                    var town = sim.civic().town(city.id);
                    if (town != null) {
                        delivered += (long) town.grain + town.game + town.wood + town.stone
                                + town.coal + town.iron + town.diamond;
                    }
                }
                LOGGER.info("[living-load] target={} mode={} rationedResidents={} deliveredMaterialsSinceOpening={}",
                        target, mode(), rationed, delivered);
                check(rationed > 0, "Expected actual resident rations from measured daily settlement");
                check(delivered > 0, "Expected at least one autonomous worker delivery");
            }
        }

        private void checkPhysicalMode() {
            check(GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.RUNNING
                            && sim.usesPhysicalFood() && sim.autonomousRealm(),
                    "Expected a running autonomous trial with physical food");
        }

        private String mode() {
            return physical ? "physical" : "formula";
        }

        private void log(String phase, ServerTickSamples.Stats stats, Population population) {
            LOGGER.info("[living-load] target={} mode={} phase={} ticks={} meanMs={} p95Ms={} estimatedTps={} "
                            + "day={} roster={} near={} far={} real={}",
                    target, mode(), phase, stats.ticks(), stats.meanMillis(), stats.p95Millis(), stats.tps(),
                    population.day(), population.total(), population.near(), population.far(), population.real());
        }

        @Override
        public void close() {
            try {
                if (samples != null) samples.close();
                if (sim != null) sim.setSpeed(0);
                if (observer != null && level.players().contains(observer)) {
                    level.removePlayerImmediately(observer, Entity.RemovalReason.DISCARDED);
                }
                for (ChunkPos chunk : forcedChunks) level.setChunkForced(chunk.x, chunk.z, false);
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
}
