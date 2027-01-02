package com.yumo233.worldbox.gametest;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.UUID;

import com.mojang.authlib.GameProfile;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.build.HomeImprovement;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.SimView;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.server.level.ServerPlayer;
import net.minecraft.server.network.CommonListenerCookie;
import net.minecraft.util.datafix.DataFixers;
import net.minecraft.world.level.saveddata.SavedData;
import net.minecraft.world.level.storage.DimensionDataStorage;
import net.neoforged.neoforge.common.IOUtilities;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_improve")
@PrefixGameTestTemplate(false)
public final class LivingImprovementGameTest {
    private static final long SEED = 20261206L;
    private static final int BOARD_SIZE = 1024;
    private static final int CITY_CENTER = BOARD_SIZE / 2 - 256;
    private static final int INITIAL_POPULATION = 9;
    private static final int BUILD_LIMIT = 2400;
    private static final int IMPROVEMENT_LIMIT = 32;

    @GameTest(template = "empty", batch = "living_improve", timeoutTicks = 2400)
    public static void paid_home_improvement_survives_reload_and_replanning(GameTestHelper helper) throws IOException {
        MinecraftServer server = helper.getLevel().getServer();
        var clock = server.getWorldData().overworldData();
        long initialGameTime = clock.getGameTime();
        SandboxParams previous = SandboxParams.get();
        var storage = server.overworld().getDataStorage();
        HomeImprovement original = HomeImprovement.get(server);
        Path dataDir = Files.createTempDirectory("worldbox-home-improvement-");
        HomeImprovement ledger = new HomeImprovement();
        try {
            SandboxParams.set(new SandboxParams(BOARD_SIZE));
            CityBuilder.setPersistenceEnabled(false);
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), "固定测试沙盘应能生成：" + rebuilt.message());
            ServerLevel level = SandboxLevelFixture.get(server);
            helper.assertTrue(level != null, "沙盘维度应已准备好");
            CityBuilder.resetTracking(server);
            CityBuilder.forceActive(server, true);
            storage.set(HomeImprovement.NAME, ledger);
            var sim = SimHost.detachedSandbox(level, SEED, BOARD_SIZE, SandboxParams.SEA_LEVEL);
            sim.setSpeed(1);
            int owner = sim.foundPolity("住宅改善测试国", 0xff228844);
            City city = sim.city(sim.foundCityForce(owner, CITY_CENTER, CITY_CENTER, INITIAL_POPULATION, "住宅改善城"));
            city.wood = city.stone = city.food = 1000;
            CityBuildGameTest.loadConstructionArea(level, city);
            CityBuilder.placeCapital(server, level, sim, city);
            CityLayout.Plan base = finishConstruction(server, level, sim, city);
            helper.assertTrue(base.tier() == 1 && base.house(0) != null, "前置施工应建成低档住宅");
            helper.assertTrue(city.wood < 1000 && city.stone < 1000, "原住宅所在的城市应走真实材料施工");
            helper.assertTrue(!CityBuilder.improveHome(server, level, sim, city.id) && ledger.active(city.id).isEmpty(),
                    "开局当天即使有余料也不应审批改善");

            sim.tick();
            helper.assertTrue(sim.day() > 0, "改善应在至少一个模拟日后才开始");
            city.population = INITIAL_POPULATION;
            city.wood = city.stone = 1000;
            city.food = 0;
            helper.assertTrue(!CityBuilder.improveHome(server, level, sim, city.id) && ledger.active(city.id).isEmpty(),
                    "缺少播种储粮时不应审批改善");
            city.food = 1000;
            city.wood = city.stone = 0;
            helper.assertTrue(!CityBuilder.improveHome(server, level, sim, city.id) && ledger.active(city.id).isEmpty(),
                    "已完工住宅缺木石时不应审批改善");
            city.wood = city.stone = 1000;
            clock.setGameTime(clock.getGameTime() + 40);

            HomeImprovement.Project proposal = ledger.next(base, sim.day(), 1, city.wood, city.stone, key -> {
                BlockPos pos = BlockPos.of(key);
                return CityBuilder.ownsBlock(server, pos) && level.getBlockState(pos) == base.blocks().get(key);
            }).orElseThrow(() -> new AssertionError("第一栋住宅应有可改善的已建方块"));
            helper.assertTrue(proposal.changes().size() >= 2, "改善应涉及多个真实的住宅方块");
            int woodBefore = city.wood;
            int stoneBefore = city.stone;
            helper.assertTrue(CityBuilder.improveHome(server, level, sim, city.id), "审批后第一格应实际落地");
            HomeImprovement.Project paid = ledger.active(city.id).orElseThrow(
                    () -> new AssertionError("本次施工一格后应剩余已付费的工作"));
            helper.assertTrue(paid.equals(proposal), "正式审批应选中同一栋已完工的住宅及其可改方块");
            int woodAfter = woodBefore - paid.woodCost();
            int stoneAfter = stoneBefore - paid.stoneCost();
            helper.assertTrue(paid.woodCost() + paid.stoneCost() > 0 && city.wood == woodAfter && city.stone == stoneAfter,
                    "改善木石应在审批时按项目一次收齐");
            helper.assertTrue(paid.changes().stream().anyMatch(change -> isPlaced(level, change)),
                    "付费后沙盘中应有实际的改善方块");
            var guarded = paid.changes().stream().filter(change -> level.getBlockState(change.position()) == change.expected())
                    .findFirst().orElseThrow(() -> new AssertionError("应有一格待施工，可用于验证避让玩家"));

            HomeImprovement reloaded = saveAndReload(server, dataDir, ledger);
            helper.assertTrue(reloaded != ledger && reloaded.active(city.id).orElseThrow().equals(paid),
                    "重新读取磁盘应还原已付款项目、原方块和替换方块");
            storage.set(HomeImprovement.NAME, reloaded);
            verifyPlayerClearance(helper, level, sim, city, guarded);
            for (int i = 0; i < IMPROVEMENT_LIMIT && reloaded.active(city.id).isPresent(); i++) {
                CityBuilder.improveHome(server, level, sim, city.id);
            }
            helper.assertTrue(reloaded.active(city.id).isEmpty(), "玩家离开后此期改善应能结案");
            helper.assertTrue(isPlaced(level, guarded), "玩家离开后先前避让的方块也应完成施工");
            helper.assertTrue(city.wood == woodAfter && city.stone == stoneAfter, "读档续建不应再次扣木石");
            List<HomeImprovement.Change> placed = paid.changes().stream().filter(change -> isPlaced(level, change)).toList();
            helper.assertTrue(placed.size() >= 2, "续建应在沙盘上留下两格以上真实改善");

            HomeImprovement completed = saveAndReload(server, dataDir, reloaded);
            CityLayout.Plan restored = completed.preserve(base);
            helper.assertTrue(completed.active(city.id).isEmpty() && placed.stream().allMatch(change ->
                            restored.blocks().get(change.position().asLong()) == change.replacement()),
                    "从磁盘重读结案记录应能保留实际落地的改善方块");
            storage.set(HomeImprovement.NAME, completed);
            city.population = INITIAL_POPULATION - 1;
            CityBuilder.setPersistenceEnabled(true);
            CityLayout.Plan replanned = finishConstruction(server, level, sim, city);
            helper.assertTrue(replanned.fingerprint() != base.fingerprint() && replanned.houses().contains(paid.house()),
                    "住房需求改变应触发同档重规划，并保留原改善住宅");
            helper.assertTrue(placed.stream().allMatch(change -> isPlaced(level, change)
                            && replanned.blocks().get(change.position().asLong()) == change.replacement()),
                    "重规划应保留方案和沙盘中的改善方块");
            helper.assertTrue(city.wood == woodAfter && city.stone == stoneAfter, "重规划不应重复扣除改善材料");

            sim.tick();
            city.population = INITIAL_POPULATION - 1;
            city.food = 1000;
            clock.setGameTime(clock.getGameTime() + 40);
            int nextDayWood = city.wood;
            int nextDayStone = city.stone;
            helper.assertTrue(!CityBuilder.improveHome(server, level, sim, city.id) && completed.active(city.id).isEmpty()
                            && city.wood == nextDayWood && city.stone == nextDayStone,
                    "次日仍有木石与储粮时，已改善且仍有人住的第一栋房不应重复立项扣费");
        } finally {
            try {
                CityBuilder.setPersistenceEnabled(false);
                CityBuilder.clearAll(server);
            } finally {
                clock.setGameTime(initialGameTime);
                CityBuilder.forceActive(server, false);
                CityBuilder.setPersistenceEnabled(true);
                SandboxParams.set(previous);
                storage.set(HomeImprovement.NAME, original);
                Files.deleteIfExists(dataDir.resolve(HomeImprovement.NAME + ".dat"));
                Files.deleteIfExists(dataDir);
            }
        }
        helper.succeed();
    }

    private static CityLayout.Plan finishConstruction(MinecraftServer server, ServerLevel level, SimView sim, City city) {
        long expected = CityLayout.fingerprint(city.tier, city.population);
        for (int i = 0; i < BUILD_LIMIT; i++) {
            CityBuilder.tick(server, level, sim);
            CityLayout.Plan plan = CityBuilder.planOf(server, city.id);
            if (plan != null && plan.fingerprint() == expected && CityBuilder.constructionStage(server, city.id) == null) {
                return plan;
            }
        }
        throw new AssertionError("住宅施工未完成，阶段 " + CityBuilder.constructionStage(server, city.id));
    }

    private static HomeImprovement saveAndReload(MinecraftServer server, Path directory, HomeImprovement ledger) {
        var dataFixer = DataFixers.getDataFixer();
        var registries = server.registryAccess();
        var writer = new DimensionDataStorage(directory.toFile(), dataFixer, registries);
        writer.set(HomeImprovement.NAME, ledger);
        writer.save();
        IOUtilities.waitUntilIOWorkerComplete();
        var reader = new DimensionDataStorage(directory.toFile(), dataFixer, registries);
        var factory = new SavedData.Factory<>(HomeImprovement::new, HomeImprovement::load);
        HomeImprovement reloaded = reader.get(factory, HomeImprovement.NAME);
        if (reloaded == null) throw new AssertionError("改善施工账本未写入磁盘或无法读回");
        return reloaded;
    }

    private static void verifyPlayerClearance(GameTestHelper helper, ServerLevel level, SimView sim, City city,
                                              HomeImprovement.Change guarded) {
        var profile = new GameProfile(UUID.randomUUID(), "HomeImprove");
        var cookie = CommonListenerCookie.createInitial(profile, false);
        MinecraftServer server = level.getServer();
        var player = new ServerPlayer(server, level, profile, cookie.clientInformation());
        var pos = guarded.position();
        player.setPos(pos.getX() + 0.5, pos.getY(), pos.getZ() + 0.5);
        level.players().add(player);
        try {
            for (int i = 0; i < IMPROVEMENT_LIMIT; i++) {
                CityBuilder.improveHome(server, level, sim, city.id);
                helper.assertTrue(level.getBlockState(pos) == guarded.expected(), "真实玩家占用的改善格必须保持原方块");
            }
        } finally {
            level.players().remove(player);
        }
    }

    private static boolean isPlaced(ServerLevel level, HomeImprovement.Change change) {
        return level.getBlockState(change.position()) == change.replacement();
    }
}
