package com.yumo233.worldbox.gametest;

import java.util.List;
import java.util.UUID;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.far.SandboxHeightmapSender;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;
import com.yumo233.worldbox.game.TrialOpening;
import com.yumo233.worldbox.sandbox.SandboxHeightmap;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sandbox.SetupSites;
import com.yumo233.worldbox.sandbox.TerrainPalette;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.worldgen.SandboxBoardTerrain;
import com.yumo233.worldbox.worldgen.SandboxChunkGenerator;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.gametest.framework.GameTestServer;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.world.entity.animal.AbstractFish;
import net.minecraft.world.entity.animal.Animal;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

/** 河湖棋盘的干旱基线，沿用开局口粮和生产派工。 */
@GameTestHolder("realm_desert")
@PrefixGameTestTemplate(false)
public final class RealmDesertGameTest {
    private static final Logger LOGGER = LoggerFactory.getLogger("worldbox-gametest");
    private static final long SEED = -3494143369340598645L;
    private static final int SIZE = 1024;
    private static final int POPULATION = 80;
    private static final int INITIAL_FOOD = 400;
    // 盖住二级首都与外猎的 78 格范围，以及 88 格捕鱼搜索范围。
    private static final int DRY_RADIUS = 96;
    private static final int END_DAY = 12;
    private static final int MAX_TICKS = (END_DAY + 2) * SimControl.TRIAL_DAY_TICKS;

    @GameTest(template = "empty", timeoutTicks = MAX_TICKS, batch = "realm_desert")
    public static void realm_desert_river_lakes(GameTestHelper helper) {
        if (!(helper.getLevel().getServer() instanceof GameTestServer server)) {
            helper.fail("沙漠验收只允许在独立 GameTest 服务器运行");
            return;
        }
        var previous = SandboxParams.get();
        var opening = new TrialOpening();
        SandboxParams.set(new SandboxParams(SIZE));
        try {
            GameService.resetForTesting(server);
            ServerLevel fixtureLevel = SandboxLevelFixture.get(server);
            check(fixtureLevel != null, "沙盘维度未就绪");
            SimHost.clearSaved(server);
            SimHost.reset(server);
            check(SimHost.startEmpty(server) != null, "无法准备选图前的空模拟");

            UUID id = new UUID(0L, SEED);
            var profile = new GameProfile(id, "RealmDesert");
            var cookie = CommonListenerCookie.createInitial(profile, false);
            var host = new ServerPlayer(server, fixtureLevel, profile, cookie.clientInformation());
            var lobby = new TrialLobby(id, RealmMapPreset.RIVER_LAKES, 0);
            check(lobby.upsertPlayer(id, profile.getName()), "房主未能报名");
            checkOutcome(opening.open(host, lobby));
            check(lobby.chooseRole(id, TrialLobby.Role.PARTICIPANT), "房主未能参战");
            opening.refreshStarts(server, lobby);

            var state = GameService.state(server);
            var sandbox = SandboxLevels.level(server);
            check(sandbox != null && sandbox.getChunkSource().getGenerator() instanceof SandboxChunkGenerator,
                    "未使用河湖区块生成器");
            var board = ((SandboxChunkGenerator) sandbox.getChunkSource().getGenerator()).boardTerrain();
            check(state.phase() == GamePhase.PLACING && state.roundSeed() == SEED && state.boardSize() == SIZE
                            && board != null && board.seed() == SEED && board.size() == SIZE,
                    "正式选图应使用固定种子的 1024 格河湖棋盘");
            var sim = SimHost.control(server);
            check(sim != null && sim.size() == SIZE && sim.seed() == SimHost.seedOf(server), "模拟棋盘尺寸或种子有误");
            var map = SandboxHeightmapSender.mapWithoutWorldReads(sandbox);
            check(map != null && map.size() == SIZE, "河湖高度图未就绪");
            var start = selectSite(sandbox, sim, lobby, board, map);
            int tier = SimRules.tierForPopulation(POPULATION);
            var layout = CityLayout.trialSite(sim.seed(), sim.nextCityId(), start.x(), start.z(), tier, POPULATION,
                    SimControl.TRIAL_DAY_TICKS, map);
            int nearestWater = nearestDistance(map, start, false);
            int nearestSoil = nearestDistance(map, start, true);
            LOGGER.info("[realm-desert] site seed={} simSeed={} start={} dryRadius={} nearestWater={} nearestSoil={} "
                            + "plannedCropCells={} wildlifeOnMap={} autoDisasters={}",
                    SEED, sim.seed(), start, DRY_RADIUS, nearestWater, nearestSoil, layout.cropCapacity(),
                    sim.creatureCount(), SimHost.autoDisastersEnabled(server));
            check(nearestWater > DRY_RADIUS && nearestSoil > DRY_RADIUS && layout.cropCapacity() == 0,
                    "选定沙地仍然有近水、可耕地或可达农田");
            var ground = new BlockPos(start.x(), board.topSolidAt(start.x(), start.z()), start.z());
            check(sandbox.getBlockState(ground).is(Blocks.SAND), "落城前的真实地表不是沙块 " + ground);

            check(lobby.updateProfile(id, "沙漠王国", "沙漠首都", lobby.snapshot().flagColors().getFirst()), "无法设置王国资料");
            check(lobby.chooseStart(id, start.id()) && lobby.setReady(id, true), "无法选定沙地或确认准备");
            check(lobby.tick(1L).isEmpty(), "试玩倒数提前结束");
            checkOutcome(opening.start(server, lobby.tick(1L + TrialLobby.COUNTDOWN_MILLIS).orElseThrow()));
            check(lobby.completeStart(), "试玩大厅未确认开跑");
            check(SimHost.peek(server) == sim && GameService.isTrial(server) && state.phase() == GamePhase.RUNNING
                            && sim.day() == 0 && sim.usesPhysicalFood() && sim.speed() == 1 && sim.marchSpeed() == 4,
                    "河湖试玩未从第 0 日按正式实物粮模式开跑");
            int owner = sim.playerPolityId(id.toString());
            check(owner > 0 && sim.polities().size() == 1 && sim.cities().size() == 1, "沙漠测试应独城开局，没有邻国补给");
            var capital = sim.cities().iterator().next();
            check(capital.polityId == owner && capital.x == start.x() && capital.z == start.z()
                            && capital.population == POPULATION && capital.food == INITIAL_FOOD,
                    "首都未按正常规则从 80 人、400 粮开局");
            observe(helper, sandbox, sim, capital, opening, previous);
        } catch (RuntimeException | AssertionError failure) {
            finish(helper, server, opening, previous, failure);
        }
    }

    private static TrialLobby.Start selectSite(ServerLevel level, SimControl sim, TrialLobby lobby,
                                               SandboxBoardTerrain board, SandboxHeightmap map) {
        int[][] resources = resourceSums(map);
        for (var start : lobby.snapshot().starts()) {
            if (isDrySite(board, resources, start.x(), start.z())) return start;
        }
        // 正式风险点偏好可以容纳邻国的地点，单国基线在同一张棋盘上另选离水和耕地足够远的合法起点。
        TrialLobby.Start best = null;
        long bestDistance = Long.MAX_VALUE;
        int[] noOtherCities = {};
        for (int z = SetupSites.SAMPLE_STEP; z < SIZE; z += SetupSites.SAMPLE_STEP) {
            for (int x = SetupSites.SAMPLE_STEP; x < SIZE; x += SetupSites.SAMPLE_STEP) {
                long distance = distanceSquared(x, z, SIZE / 2, SIZE / 2);
                if (distance >= bestDistance || !isDrySite(board, resources, x, z)
                        || SetupSites.classify(x, z, SIZE, map.seaLevel(), sim.settleMinDistance(), map::topSolidAt, noOtherCities)
                                != SetupSites.Reason.OK
                        || !sim.isSettleable(x, z) || !SetupService.homesteadCenter(level, x, z, POPULATION)) continue;
                bestDistance = distance;
                best = new TrialLobby.Start("desert-baseline", x, z);
            }
        }
        check(best != null, "河湖真实棋盘没有同时远离水和耕地的合法沙地");
        check(lobby.setStarts(List.of(best)), "无法登记真实沙地候选 " + best);
        return best;
    }

    private static int[][] resourceSums(SandboxHeightmap map) {
        int[][] sums = new int[SIZE + 1][SIZE + 1];
        for (int z = 0; z < SIZE; z++) {
            int row = 0;
            for (int x = 0; x < SIZE; x++) {
                if (water(map, x, z) || soil(map, x, z)) row++;
                sums[z + 1][x + 1] = sums[z][x + 1] + row;
            }
        }
        return sums;
    }

    private static boolean isDrySite(SandboxBoardTerrain board, int[][] sums, int x, int z) {
        int top = board.topSolidAt(x, z);
        if (board.biomeAtQuart(x >> 2, z >> 2) != SandboxBoardTerrain.Biome.DESERT
                || board.colorAt(x, z, top) != TerrainPalette.SAND) return false;
        int left = Math.max(0, x - DRY_RADIUS);
        int right = Math.min(SIZE, x + DRY_RADIUS + 1);
        int north = Math.max(0, z - DRY_RADIUS);
        int south = Math.min(SIZE, z + DRY_RADIUS + 1);
        return sums[south][right] - sums[south][left] - sums[north][right] + sums[north][left] == 0;
    }

    private static boolean water(SandboxHeightmap map, int x, int z) {
        return map.topSolidAt(x, z) < map.seaLevel();
    }

    private static boolean soil(SandboxHeightmap map, int x, int z) {
        int color = map.colorAt(x, z);
        return color == TerrainPalette.GRASS || color == TerrainPalette.FOREST;
    }

    private static int nearestDistance(SandboxHeightmap map, TrialLobby.Start start, boolean fertileSoil) {
        long best = Long.MAX_VALUE;
        for (int z = 0; z < SIZE; z++) {
            for (int x = 0; x < SIZE; x++) {
                long distance = distanceSquared(x, z, start.x(), start.z());
                if (distance < best && (fertileSoil ? soil(map, x, z) : water(map, x, z))) best = distance;
            }
        }
        check(best < Long.MAX_VALUE, "河湖棋盘未生成" + (fertileSoil ? "可耕地" : "水源"));
        return (int) Math.ceil(Math.sqrt(best));
    }

    private static long distanceSquared(int x, int z, int centerX, int centerZ) {
        long dx = (long) x - centerX;
        long dz = (long) z - centerZ;
        return dx * dx + dz * dz;
    }

    private static void observe(GameTestHelper helper, ServerLevel level, SimControl sim, City city,
                                TrialOpening opening, SandboxParams previous) {
        var server = level.getServer();
        var evidence = new Evidence(level, city);
        evidence.sample(sim, city, null);
        helper.startSequence().thenExecuteFor(MAX_TICKS - 1, () -> {
            try {
                check(SimHost.peek(server) == sim && GameService.isTrial(server)
                        && GameService.state(server).phase() == GamePhase.RUNNING, "观察中试玩或模拟实例发生变化");
                check(sim.speed() == 1 && sim.pendingJumpDays() == 0, "观察中出现变速或跳日");
                evidence.tick(sim, city);
                if (evidence.day != END_DAY) return;
                evidence.verify(city);
            } catch (RuntimeException | AssertionError failure) {
                finish(helper, server, opening, previous, failure);
                return;
            }
            finish(helper, server, opening, previous, null);
        }).thenExecute(() -> finish(helper, server, opening, previous,
                new AssertionError("观察超时，最后日期 " + evidence.day)));
    }

    private static final class Evidence {
        private final ServerLevel level;
        private final AABB grounds;
        private final int owner;
        private final int x;
        private final int z;
        private long day;
        private int lastStock = INITIAL_FOOD;
        private int previousPopulation = POPULATION;
        private long firstFamine = -1;
        private int famineDays;
        private int populationLossOnFamineDays;
        private String firstProblem;

        Evidence(ServerLevel level, City city) {
            this.level = level;
            owner = city.polityId;
            x = city.x;
            z = city.z;
            grounds = new AABB(x - DRY_RADIUS, level.getMinBuildHeight(), z - DRY_RADIUS,
                    x + DRY_RADIUS + 1, level.getMaxBuildHeight(), z + DRY_RADIUS + 1);
        }

        void tick(SimControl sim, City city) {
            check(sim.city(city.id) == city && city.polityId == owner && city.x == x && city.z == z,
                    "沙漠首都在第 " + sim.day() + " 天消失、易主或迁走，先前日账见日志");
            if (sim.day() == day) {
                expect(city.food <= lastStock, "日内库存无补给凭据却从 " + lastStock + " 增至 " + city.food);
            } else {
                check(sim.day() == day + 1, "日账缺页：" + day + " → " + sim.day());
                day = sim.day();
                var ledger = sim.cityTrends(owner).stream().filter(trend -> trend.cityId() == city.id)
                        .flatMap(trend -> trend.days().stream()).filter(entry -> entry.day() == day).findFirst()
                        .orElseThrow(() -> new AssertionError("首都缺少第 " + day + " 日结算"));
                sample(sim, city, ledger);
                expect(ledger.foodProduced() == 0 && ledger.foodConsumed() > 0,
                        "产粮或口粮日账不符，产粮 " + ledger.foodProduced() + "，口粮 " + ledger.foodConsumed());
                expect(ledger.causes().contains(CityTrend.Cause.NO_HARVEST), "缺少无收获日账");
                expect(ledger.food() <= Math.max(0, lastStock) - ledger.foodConsumed() && city.food <= ledger.food(),
                        "库存超出扣除口粮后的余额，前一刻 " + lastStock + "，日耗 " + ledger.foodConsumed());
                boolean famine = ledger.causes().contains(CityTrend.Cause.FAMINE);
                expect(famine == (ledger.food() < 0), "饥荒原因和口粮缺口不相符");
                if (famine) {
                    if (firstFamine < 0) firstFamine = day;
                    famineDays++;
                    populationLossOnFamineDays += Math.max(0, previousPopulation - ledger.population());
                }
                previousPopulation = ledger.population();
            }
            lastStock = city.food;
        }

        void sample(SimControl sim, City city, CityTrend.Day ledger) {
            var server = level.getServer();
            var town = sim.civic().town(city.id);
            int wheat = town == null ? 0 : town.grain;
            int game = town == null ? 0 : town.game;
            int fields = CityBuilder.farmSlotsOf(server, city.id).size();
            int animals = sim.creaturePins(species -> true, x + 0.5, z + 0.5, DRY_RADIUS, sim.creatureRosterCap()).size();
            int vanillaAnimals = level.getEntitiesOfClass(Animal.class, grounds, Animal::isAlive).size();
            int liveFish = level.getEntitiesOfClass(AbstractFish.class, grounds, AbstractFish::isAlive).size();
            LOGGER.info("[realm-desert] day={} city={} population={} liveStock={} stored={} unmet={} produced={} consumed={} "
                            + "wheatIn={} gameIn={} farms={} wildlife={} vanillaAnimals={} liveFish={} causes={} issue={}",
                    day, city.id, city.population, city.food, Math.max(0, city.food), Math.max(0, -city.food),
                    ledger == null ? 0 : ledger.foodProduced(), ledger == null ? 0 : ledger.foodConsumed(),
                    wheat, game, fields, animals, vanillaAnimals, liveFish, ledger == null ? List.of() : ledger.causes(),
                    town == null ? "-" : town.issue);
            expect(wheat == 0 && game == 0, "发现麦粮或猎获入仓 " + wheat + "/" + game);
            expect(fields == 0 && animals == 0 && vanillaAnimals == 0 && liveFish == 0, "沙漠观察区出现农田或活体食物来源");
        }

        private void expect(boolean condition, String detail) {
            if (!condition && firstProblem == null) {
                firstProblem = "第 " + day + " 日 " + detail;
                LOGGER.warn("[realm-desert] first divergence {}", firstProblem);
            }
        }

        void verify(City city) {
            LOGGER.info("[realm-desert] summary days={} firstFamine={} famineDays={} populationLossOnFamineDays={} "
                            + "population={} liveStock={} problem={}",
                    day, firstFamine, famineDays, populationLossOnFamineDays, city.population, city.food, firstProblem);
            check(firstProblem == null, firstProblem);
            check(firstFamine > 0 && famineDays == day - firstFamine + 1
                            && city.food < 0 && populationLossOnFamineDays > 0,
                    "未记录到实仓用尽后持续饥荒及人口减少");
        }
    }

    private static void finish(GameTestHelper helper, MinecraftServer server, TrialOpening opening,
                               SandboxParams previous, Throwable failure) {
        try {
            opening.close(server);
            if (GameService.isTrial(server)) checkOutcome(GameService.end(server));
        } catch (RuntimeException | AssertionError cleanupFailure) {
            if (failure == null) failure = cleanupFailure;
            else failure.addSuppressed(cleanupFailure);
        } finally {
            GameService.resetForTesting(server);
            CityBuilder.forceActive(server, false);
            SimHost.clearSaved(server);
            SimHost.reset(server);
            SandboxParams.set(previous);
        }
        if (failure == null) helper.succeed();
        else {
            LOGGER.error("[realm-desert] failure seed=" + SEED, failure);
            helper.fail("河湖沙漠基线：" + failure.getMessage());
        }
    }

    private static void checkOutcome(GameService.Outcome outcome) {
        check(outcome.ok(), outcome.message());
    }

    private static void check(boolean condition, String message) {
        if (!condition) throw new AssertionError(message);
    }
}
