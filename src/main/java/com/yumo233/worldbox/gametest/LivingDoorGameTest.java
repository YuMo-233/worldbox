package com.yumo233.worldbox.gametest;

import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.SimHost;
import java.util.function.BooleanSupplier;
import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("living_build")
@PrefixGameTestTemplate(false)
public final class LivingDoorGameTest {
    private static final long SEED = 20261206L;
    private static final int BOARD_SIZE = 1024;
    private static final int CITY_CENTER = BOARD_SIZE / 2 - 256;
    private static final int QUIET_WRITE = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;

    @GameTest(template = "empty", batch = "living_build", timeoutTicks = 2400)
    public static void doors_are_installed_together_and_legacy_halves_are_repaired_with_materials(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var game = GameService.state(server);
        var previousPhase = game.phase();
        var previousTrial = game.trial();
        var previousParams = SandboxParams.get();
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
            int polity = sim.foundPolity("门工序", 0xff228844);
            // 一级是无木门的兽皮帐。二级住宅才有上下两格木门。
            var city = sim.city(sim.foundCityForce(polity, CITY_CENTER, CITY_CENTER, com.yumo233.worldbox.sim.SimRules.TIER2_POPULATION, "门工序城"));
            city.wood = city.stone = 0;
            CityBuildGameTest.loadConstructionArea(level, city);
            CityBuilder.placeTrialCapital(server, level, sim, city);
            tickUntil(() -> {
                var stage = CityBuilder.constructionStage(server, city.id);
                if (stage == CityBuilder.Stage.HOUSE) return true;
                if (stage == CityBuilder.Stage.FARM && city.wood == 0 && city.stone == 0) {
                    city.wood = CityBuilder.Stage.FARM.woodCost;
                    city.stone = CityBuilder.Stage.FARM.stoneCost;
                }
                CityBuilder.tick(server, level, sim);
                return false;
            }, "未进入住房阶段");

            CityLayout.Plan plan = CityBuilder.planOf(server, city.id);
            var first = plan.houses().getFirst();
            BlockPos lower = new BlockPos(first.doorX(), first.floorY() + 1, first.doorZ());
            BlockPos upper = lower.above();
            BlockState lowerState = plan.blocks().get(lower.asLong());
            BlockState upperState = plan.blocks().get(upper.asLong());
            helper.assertTrue(lowerState != null && lowerState.getBlock() instanceof DoorBlock
                    && lowerState.getValue(DoorBlock.HALF) == DoubleBlockHalf.LOWER
                    && upperState != null && upperState.is(lowerState.getBlock())
                    && upperState.getValue(DoorBlock.HALF) == DoubleBlockHalf.UPPER, "首栋规划应包含完整门");

            level.setBlock(upper, Blocks.OBSIDIAN.defaultBlockState(), QUIET_WRITE);
            city.wood = 6;
            city.stone = 2;
            for (int i = 0; i < 64; i++) {
                CityBuilder.tickProduction(server, level, sim);
                helper.assertTrue(!level.getBlockState(lower).is(lowerState.getBlock())
                        && level.getBlockState(upper).is(Blocks.OBSIDIAN), "上格受阻时两格都应暂缓安装");
            }

            level.setBlock(upper, Blocks.AIR.defaultBlockState(), QUIET_WRITE);
            tickUntil(() -> {
                CityBuilder.tickProduction(server, level, sim);
                boolean hasLower = level.getBlockState(lower) == lowerState;
                boolean hasUpper = level.getBlockState(upper) == upperState;
                helper.assertTrue(hasLower == hasUpper, "施工每一帧都应留下完整的一扇门");
                return hasLower;
            }, "门洞腾空后未安装完整门");
            helper.assertTrue(city.wood == 0 && city.stone == 0, "首栋含门应恰好扣木6石2");

            city.wood = city.stone = 1000;
            tickUntil(() -> {
                CityBuilder.tickProduction(server, level, sim);
                return CityBuilder.constructionStage(server, city.id) == null;
            }, "其余营造未完工");
            level.setBlock(upper, Blocks.AIR.defaultBlockState(), QUIET_WRITE);
            city.wood = 1;
            city.stone = 0;
            for (int i = 0; i < 64; i++) CityBuilder.tickProduction(server, level, sim);
            helper.assertTrue(level.getBlockState(lower) == lowerState && level.getBlockState(upper).isAir()
                    && city.wood == 1, "巡检缺石时应保留旧门下半并等待补料");
            city.stone = 1;
            tickUntil(() -> {
                CityBuilder.tickProduction(server, level, sim);
                return level.getBlockState(upper) == upperState;
            }, "补料后旧门缺失的上半未修复");
            helper.assertTrue(level.getBlockState(lower) == lowerState && city.wood == 0 && city.stone == 0,
                    "旧门修完应完整且恰好扣木1石1");

            level.setBlock(upper, Blocks.AIR.defaultBlockState(), QUIET_WRITE);
            level.setBlock(lower, Blocks.AIR.defaultBlockState(), QUIET_WRITE);
            city.wood = city.stone = 1;
            tickUntil(() -> {
                CityBuilder.tickProduction(server, level, sim);
                boolean hasLower = level.getBlockState(lower) == lowerState;
                boolean hasUpper = level.getBlockState(upper) == upperState;
                helper.assertTrue(hasLower == hasUpper, "整扇缺失时，维护也应同一帧恢复上下两格");
                return hasLower;
            }, "整扇缺失的旧门未修复");
            helper.assertTrue(city.wood == 0 && city.stone == 0, "整扇门维修应恰好扣木1石1");
            helper.succeed();
        } finally {
            CityBuilder.clearAll(server);
            CityBuilder.setPersistenceEnabled(true);
            game.setPhase(previousPhase);
            game.setTrial(previousTrial);
            SandboxParams.set(previousParams);
        }
    }

    private static void tickUntil(BooleanSupplier complete, String failure) {
        for (int i = 0; i < 2400; i++) {
            if (complete.getAsBoolean()) return;
        }
        throw new AssertionError(failure);
    }
}
