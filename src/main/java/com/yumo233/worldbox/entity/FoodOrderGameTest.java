package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CropBlock;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class FoodOrderGameTest {
    @GameTest(template = "empty", batch = "food_order", timeoutTicks = 240)
    public static void food_order_hunt_waits_for_real_kill(GameTestHelper helper) {
        var level = helper.getLevel();
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);
        level.getChunk(chunk, chunk);
        helper.runAfterDelay(8, () -> checkHunt(helper, level, new BlockPos(center, 155, center),
                () -> { if (forced) level.setChunkForced(chunk, chunk, false); }));
    }

    private static void checkHunt(GameTestHelper helper, ServerLevel level, BlockPos origin, Runnable releaseChunk) {
        var sim = new SandboxSim(56L, 512);
        sim.setTrialFrontier(true);
        sim.setSpeed(1);
        int polityId = sim.foundPolity("猎场王国", 0xff4488ff);
        City city = sim.city(sim.foundCityForce(polityId, origin.getX(), origin.getZ(), 20, "猎场"));
        city.food = 0;
        var town = sim.civic().manage(city);
        var hunter = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        hunter.setCityId(city.id);
        var originalHunter = sim.residentsOf(city.id).getFirst();
        hunter.setResidentId(originalHunter.id);
        hunter.bindPosition(originalHunter, () -> true, () -> {});
        hunter.setOutfit(ResidentJob.HUNTER, 1);
        hunter.setPos(origin.getX() + 8.5, origin.getY(), origin.getZ() + 0.5);
        hunter.setOnGround(true);
        var sheep = new SheepCreature(CreatureEntityTypes.SHEEP_CREATURE.get(), level);
        var floor = new java.util.LinkedHashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        for (int x = 0; x <= 10; x++) {
            for (int z = -1; z <= 1; z++) {
                BlockPos ground = origin.offset(x, -1, z);
                floor.put(ground, level.getBlockState(ground));
                level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState());
            }
        }
        Runnable cleanup = () -> {
            hunter.discard();
            sheep.discard();
            floor.forEach(level::setBlockAndUpdate);
            releaseChunk.run();
        };
        boolean started = false;
        try {
            helper.assertTrue(level.addFreshEntity(hunter), "猎人应进入激活区块");
            double x = origin.getX() + 10.5;
            double z = origin.getZ() + 0.5;
            var source = sim.addCreature(sheep.getSpecies(), x, z);
            sheep.setCreatureId(source.id);
            sheep.setPos(x, origin.getY(), z);
            sheep.setNoAi(true);
            helper.assertTrue(sheep.claim(sim, source), "派猎前必须先绑定实际猎物名册");
            helper.assertTrue(level.addFreshEntity(sheep), "真羊应进入激活区块");
            String receipt = FoodOrder.run(level, sim, city, "hunt");
            helper.assertTrue(receipt.contains("已派猎人追猎") && sheep.isAlive() && city.food == 0,
                    "实际派猎时只确认派出");
            helper.assertTrue(FoodOrder.report(sim, city).contains("还在打猎"), "出猎后尚未入库");
            // 单独的模拟账不挂到全局服务器。推进瞄准，再由后续游戏刻执行原版返程导航。
            for (int tick = 0; tick < 12; tick++) sim.pollAdvance();
            hunter.behaviourGoal().decide(level, sim, level.getGameTime() + 12);
            helper.assertTrue(!sheep.isAlive() && sim.creatureById(source.id) == null
                    && city.food == 0 && town.game == 0 && sim.currentState().deliveries.isEmpty(),
                    "已击毙并摘除真羊，但原猎人还没到交粮点，不能入账");
            helper.assertTrue(FoodOrder.recall(sim, city).contains("已停猎"), "停猎应保留在途猎获");
            awaitDelivery(helper, level, sim, city, hunter, cleanup, 160);
            started = true;
        } finally {
            if (!started) cleanup.run();
        }
    }

    private static void awaitDelivery(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                      AbstractResident hunter, Runnable cleanup, int remaining) {
        helper.runAfterDelay(4, () -> {
            try {
                for (int tick = 0; tick < 4; tick++) sim.pollAdvance();
                FoodOrder.advanceCargo(level, sim, hunter, true);
                if (city.food == 0 && remaining > 0) {
                    awaitDelivery(helper, level, sim, city, hunter, cleanup, remaining - 4);
                    return;
                }
                var deliveries = sim.currentState().deliveries;
                helper.assertTrue(city.food == 16 && sim.civic().town(city.id).game == 16
                        && deliveries.size() == 1 && deliveries.getFirst().game() == 16
                        && sim.civic().huntCargo(city.id) == null
                        && FoodOrder.report(sim, city).contains("入库 16 份"),
                        "原猎人实际回到交粮点后才实收十六份");
                helper.succeed();
            } catch (RuntimeException | Error error) {
                cleanup.run();
                throw error;
            }
            cleanup.run();
        });
    }

    @GameTest(template = "empty", batch = "food_order_farm", timeoutTicks = 900)
    public static void food_order_farm_and_relief_wait_for_resident_work(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(512));
        try {
            long seed = 44620261210L;
            SandboxLevels.rebuild(server, seed);
            var level = SandboxLevels.level(server);
            var sim = SimHost.detachedSandbox(level, seed, 512, SandboxParams.SEA_LEVEL);
            sim.setTrialFrontier(true);
            int polity = sim.foundPolity("试验王国", 0xff008833);
            City city = foundFarmCity(level, sim, polity);
            helper.assertTrue(city != null, "固定种子的沙盘要能找到可种田的落脚点");
            CityBuilder.placeCapital(server, level, sim, city);
            var crops = CityBuilder.farmSlotsOf(server, city.id).stream().flatMap(field ->
                    BlockPos.betweenClosedStream(field.minX() + 1, field.cropY(), field.minZ() + 1,
                            field.maxX() - 1, field.cropY(), field.maxZ() - 1))
                    .filter(pos -> CityBuilder.ownsFarmCrop(server, city.id, pos))
                    .map(BlockPos::immutable).limit(2).toList();
            helper.assertTrue(crops.size() == 2, "施工应铺好实际的小麦和耕地");
            BlockPos bare = crops.getFirst();
            BlockPos mature = crops.getLast();
            var wheat = (CropBlock) Blocks.WHEAT;
            int flags = Block.UPDATE_CLIENTS | Block.UPDATE_KNOWN_SHAPE;
            city.food = 0;
            level.setBlock(bare, Blocks.AIR.defaultBlockState(), flags);
            level.setBlock(bare.below(), Blocks.DIRT.defaultBlockState(), flags);
            level.setBlock(mature, wheat.getStateForAge(wheat.getMaxAge()), flags);
            FoodOrder.run(level, sim, city, "farm");
            FoodOrder.run(level, sim, city, "relief");
            helper.assertTrue(level.getBlockState(bare).isAir()
                    && level.getBlockState(bare.below()).is(Blocks.DIRT)
                    && wheat.getAge(level.getBlockState(mature)) == wheat.getMaxAge()
                    && city.food == 0 && sim.currentState().deliveries.isEmpty(),
                    "下达耕作和救急请求后，须等居民实际劳动，不能当场修田、扫田或入库");
        } finally {
            SandboxParams.set(previous);
            SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        }
        helper.succeed();
    }

    private static City foundFarmCity(ServerLevel level, SandboxSim sim, int polity) {
        for (int z = 64; z < 448; z += 8) {
            for (int x = 64; x < 448; x += 8) {
                if (SetupService.homesteadSuitable(level, sim, x, z, 20) && sim.isSettleable(x, z)) {
                    return sim.city(sim.foundCityForce(polity, x, z, 20, "粮田"));
                }
            }
        }
        return null;
    }
}
