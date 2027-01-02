package com.yumo233.worldbox.gametest;

import java.util.Set;
import java.util.function.BooleanSupplier;
import java.util.stream.Collectors;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_build")
@PrefixGameTestTemplate(false)
public final class LivingBuildGameTest {
    private static final long SEED = 20261206L;
    private static final int BOARD_SIZE = 1024;
    private static final int CITY_CENTER = BOARD_SIZE / 2 - 256;
    private static final int MAX_CONSTRUCTION_TICKS = 2400;

    @GameTest(template = "empty", batch = "living_build", timeoutTicks = 2400)
    public static void supplied_city_keeps_expanding_and_repairs_homes_and_roads(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxParams previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(BOARD_SIZE));
        CityBuilder.setPersistenceEnabled(false);
        try {
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), "固定测试沙盘应能生成：" + rebuilt.message());
            ServerLevel level = SandboxLevelFixture.get(server);
            helper.assertTrue(level != null, "沙盘维度应已准备好");
            CityBuilder.resetTracking(server);
            CityBuilder.forceActive(server, true);
            SimControl sim = SimHost.detachedSandbox(level, SEED, BOARD_SIZE, SandboxParams.SEA_LEVEL);
            int polity = sim.foundPolity("持续施工测试", 0xff228844);
            City city = sim.city(sim.foundCityForce(polity, CITY_CENTER, CITY_CENTER, 8, "持续施工城"));
            city.wood = city.stone = 1000;
            CityBuildGameTest.loadConstructionArea(level, city);
            CityBuilder.placeCapital(server, level, sim, city);

            CityLayout.Plan previousPlan = null;
            boolean roadsExpanded = false;
            for (int population : new int[]{8, 24, 48}) {
                city.population = population;
                CityLayout.Plan plan = finishConstruction(server, level, sim, city);
                int homes = population / 8 + 1;
                helper.assertTrue(plan.housesRequested() == homes && plan.housesPlaced() == homes,
                        "人口 " + population + " 应实际有 " + homes + " 栋可建住宅");
                helper.assertTrue(plan.rings().isEmpty() && plan.cityPlan().wallLoop().isEmpty(),
                        "扩建后应无城墙");
                Set<BlockPos> oldFloors = previousPlan == null ? Set.of() : previousPlan.houses().stream()
                        .map(LivingBuildGameTest::floorPosition).collect(Collectors.toSet());
                Set<Long> oldRoads = previousPlan == null ? Set.of()
                        : CityBuildGameTest.roadBlocks(previousPlan).keySet();
                helper.assertTrue(plan.houses().stream().map(LivingBuildGameTest::floorPosition)
                        .anyMatch(pos -> !oldFloors.contains(pos) && matches(level, pos, plan.blocks().get(pos.asLong()))),
                        "每轮扩建应落地新住宅");
                var builtRoads = CityBuildGameTest.roadBlocks(plan).entrySet().stream()
                        .filter(entry -> CityBuilder.ownsBlock(server, BlockPos.of(entry.getKey())))
                        .filter(entry -> matches(level, BlockPos.of(entry.getKey()), entry.getValue()))
                        .toList();
                helper.assertTrue(!builtRoads.isEmpty(), "每轮施工后应有实际铺好的路面");
                var roadSample = builtRoads.stream().filter(entry -> !oldRoads.contains(entry.getKey())).findFirst();
                roadsExpanded |= previousPlan != null && roadSample.isPresent();
                var builtRoad = roadSample.orElse(builtRoads.getFirst());
                BlockPos house = floorPosition(plan.house(0));
                BlockPos road = BlockPos.of(builtRoad.getKey());
                verifyRepair(helper, server, level, sim, house, road, plan.blocks().get(house.asLong()), builtRoad.getValue());
                previousPlan = plan;
            }
            helper.assertTrue(roadsExpanded, "住宅扩建期间应实际铺成新增的路段");
            helper.assertTrue(city.wood > 0 && city.wood < 1000 && city.stone > 0 && city.stone < 1000,
                    "持续施工应消耗木石且全程有料");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            CityBuilder.forceActive(server, false);
            CityBuilder.setPersistenceEnabled(true);
            SandboxParams.set(previous);
        }
    }

    @GameTest(template = "empty", batch = "living_build", timeoutTicks = 2400)
    public static void trial_houses_pay_per_building_and_share_one_repair_bill(GameTestHelper helper) {
        MinecraftServer server = helper.getLevel().getServer();
        SandboxParams previous = SandboxParams.get();
        var game = GameService.state(server);
        GamePhase previousPhase = game.phase();
        boolean previousTrial = game.trial();
        SandboxParams.set(new SandboxParams(BOARD_SIZE));
        CityBuilder.setPersistenceEnabled(false);
        try {
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), "固定测试沙盘应能生成：" + rebuilt.message());
            ServerLevel level = SandboxLevelFixture.get(server);
            helper.assertTrue(level != null, "沙盘维度应已准备好");
            CityBuilder.resetTracking(server);
            game.setTrial(true);
            game.setPhase(GamePhase.RUNNING);
            var sim = SimHost.detachedSandbox(level, SEED, BOARD_SIZE, SandboxParams.SEA_LEVEL);
            sim.setTrialFrontier(true);
            sim.setSpeed(1);
            int polity = sim.foundPolity("住房账单测试", 0xff228844);
            City city = sim.city(sim.foundCityForce(polity, CITY_CENTER, CITY_CENTER, 8, "住房账单城"));
            city.wood = city.stone = 0;
            CityBuildGameTest.loadConstructionArea(level, city);
            CityBuilder.placeTrialCapital(server, level, sim, city);
            CityLayout.Plan plan = startHousing(server, level, sim, city);
            helper.assertTrue(plan.houses().size() == 2, "试赛账单场景应恰有两栋待建住宅");
            BlockPos first = floorPosition(plan.houses().getFirst());
            BlockPos second = floorPosition(plan.houses().get(1));
            BlockState firstFloor = plan.blocks().get(first.asLong());
            BlockState secondFloor = plan.blocks().get(second.asLong());
            helper.assertTrue(!CityBuilder.ownsBlock(server, first) && !CityBuilder.ownsBlock(server, second),
                    "投入住房材料前，两栋住宅的地板都应尚未施工");

            city.wood = 6;
            city.stone = 2;
            tickProductionUntil(server, level, sim,
                    () -> CityBuilder.finishedHomes(server, city.id) >= 1, "首栋住宅未完工");
            helper.assertTrue(city.wood == 0 && city.stone == 0, "首栋应恰好扣木6石2");
            helper.assertTrue(CityBuilder.ownsBlock(server, first) && matches(level, first, firstFloor),
                    "最先完工的应是规划首位的住宅");

            city.wood = 2;
            for (int i = 0; i < 32; i++) CityBuilder.tickProduction(server, level, sim);
            helper.assertTrue(city.wood == 2 && city.stone == 0, "缺石时不应先扣第二栋的木料");
            helper.assertTrue(CityBuilder.finishedHomes(server, city.id) == 1 && !CityBuilder.ownsBlock(server, second),
                    "第二栋缺石时应停工，不能沿用首栋已付账单");

            city.stone = 1;
            tickProductionUntil(server, level, sim,
                    () -> CityBuilder.finishedHomes(server, city.id) == 2, "第二栋补料后未完工");
            helper.assertTrue(city.wood == 0 && city.stone == 0, "第二栋应恰好扣木2石1");
            helper.assertTrue(CityBuilder.ownsBlock(server, second) && matches(level, second, secondFloor),
                    "第二栋补料后应实际落地");

            // 道路和附属建筑另外供料，让它们的扣款与住房、维修两笔账隔离。
            city.wood = city.stone = 1000;
            tickProductionUntil(server, level, sim,
                    () -> CityBuilder.constructionStage(server, city.id) == null, "住房之外的工程未排空");
            level.setBlock(first, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            level.setBlock(second, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
            helper.assertTrue(level.getBlockState(first).isAir() && level.getBlockState(second).isAir(),
                    "同一轮巡检前应在两栋住宅各留下一个缺口");
            city.wood = city.stone = 1;
            tickProductionUntil(server, level, sim,
                    () -> matches(level, first, firstFloor) && matches(level, second, secondFloor),
                    "同批的两处住宅缺口未修齐");
            helper.assertTrue(city.wood == 0 && city.stone == 0, "同批维修应一共扣木1石1");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            CityBuilder.setPersistenceEnabled(true);
            game.setPhase(previousPhase);
            game.setTrial(previousTrial);
            SandboxParams.set(previous);
        }
    }

    private static CityLayout.Plan startHousing(MinecraftServer server, ServerLevel level, SimControl sim, City city) {
        for (int i = 0; i < MAX_CONSTRUCTION_TICKS; i++) {
            var stage = CityBuilder.constructionStage(server, city.id);
            if (stage == CityBuilder.Stage.HOUSE) return CityBuilder.planOf(server, city.id);
            if (stage == CityBuilder.Stage.FARM && city.wood == 0 && city.stone == 0) {
                city.wood = CityBuilder.Stage.FARM.woodCost;
                city.stone = CityBuilder.Stage.FARM.stoneCost;
            }
            // 同步准备首田和布局，之后由正式施工帧验证住房与维修扣料。
            CityBuilder.tick(server, level, sim);
        }
        throw new AssertionError("未进入住房阶段，实际阶段 " + CityBuilder.constructionStage(server, city.id));
    }

    private static void tickProductionUntil(MinecraftServer server, ServerLevel level, SimControl sim,
                                            BooleanSupplier completed, String failure) {
        for (int i = 0; i < MAX_CONSTRUCTION_TICKS; i++) {
            if (completed.getAsBoolean()) return;
            CityBuilder.tickProduction(server, level, sim);
        }
        if (!completed.getAsBoolean()) throw new AssertionError(failure);
    }

    private static CityLayout.Plan finishConstruction(MinecraftServer server, ServerLevel level, SimControl sim, City city) {
        long fingerprint = CityLayout.fingerprint(city.tier, city.population);
        for (int i = 0; i < MAX_CONSTRUCTION_TICKS; i++) {
            CityBuilder.tick(server, level, sim);
            CityLayout.Plan plan = CityBuilder.planOf(server, city.id);
            if (plan != null && plan.fingerprint() == fingerprint && CityBuilder.constructionStage(server, city.id) == null) {
                return plan;
            }
        }
        throw new AssertionError("人口 " + city.population + " 施工未完成，阶段 " + CityBuilder.constructionStage(server, city.id));
    }

    private static void verifyRepair(GameTestHelper helper, MinecraftServer server, ServerLevel level, SimControl sim,
                                     BlockPos house, BlockPos road, BlockState floorState, BlockState roadState) {
        helper.assertTrue(matches(level, house, floorState) && matches(level, road, roadState),
                "维修前沙盘里应有实际住宅方块和路面");
        level.setBlock(house, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        level.setBlock(road, Blocks.AIR.defaultBlockState(), Block.UPDATE_CLIENTS);
        helper.assertTrue(level.getBlockState(house).isAir() && level.getBlockState(road).isAir(),
                "应在实际住宅和道路各留下一个缺口");
        for (int i = 0; i < MAX_CONSTRUCTION_TICKS; i++) {
            CityBuilder.tick(server, level, sim);
            if (matches(level, house, floorState) && matches(level, road, roadState)) return;
        }
        throw new AssertionError("巡检未修齐，住宅 " + house + " 实际 " + level.getBlockState(house)
                + "，道路 " + road + " 实际 " + level.getBlockState(road)
                + "，阶段 " + CityBuilder.constructionStage(server, sim.cities().iterator().next().id));
    }

    private static BlockPos floorPosition(CityLayout.House house) {
        return new BlockPos(house.centerX(), house.floorY(), house.centerZ());
    }

    private static boolean matches(ServerLevel level, BlockPos pos, BlockState expected) {
        return expected != null && !expected.isAir() && level.getBlockState(pos).is(expected.getBlock());
    }
}
