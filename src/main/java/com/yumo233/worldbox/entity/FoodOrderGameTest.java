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
    @GameTest(template = "empty", batch = "food_order", timeoutTicks = 80)
    public static void food_order_hunt_waits_for_real_kill(GameTestHelper helper) {
        var level = helper.getLevel();
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);
        level.getChunk(chunk, chunk);
        helper.runAfterDelay(8, () -> {
            try {
                checkHunt(helper, level, new BlockPos(center, 155, center));
            } finally {
                if (forced) level.setChunkForced(chunk, chunk, false);
            }
            helper.succeed();
        });
    }

    private static void checkHunt(GameTestHelper helper, ServerLevel level, BlockPos origin) {
        var sim = new SandboxSim(56L, 512);
        sim.setTrialFrontier(true);
        int polityId = sim.foundPolity("猎场王国", 0xff4488ff);
        City city = sim.city(sim.foundCityForce(polityId, origin.getX(), origin.getZ(), 20, "猎场"));
        city.food = 0;
        var hunter = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        hunter.setCityId(city.id);
        hunter.setResidentId(1);
        hunter.setOutfit(ResidentJob.HUNTER, 1);
        hunter.setPos(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
        hunter.setOnGround(true);
        var sheep = new SheepCreature(CreatureEntityTypes.SHEEP_CREATURE.get(), level);
        try {
            helper.assertTrue(level.addFreshEntity(hunter), "猎人应进入激活区块");
            try {
                FoodOrder.run(level, sim, city, "relief");
                helper.fail("没有成熟农田或猎物时应明确失败");
            } catch (IllegalArgumentException expected) {
                helper.assertTrue(city.food == 0 && sim.currentState().deliveries.isEmpty(), "断粮救急失败不能发空粮");
            }

            double x = origin.getX() + 2.5;
            double z = origin.getZ() + 0.5;
            var source = sim.addCreature(sheep.getSpecies(), x, z);
            sheep.setCreatureId(source.id);
            sheep.setPos(x, origin.getY(), z);
            helper.assertTrue(sheep.claim(sim, source), "派猎前必须先绑定实际猎物名册");
            helper.assertTrue(level.addFreshEntity(sheep), "真羊应进入激活区块");
            String receipt = FoodOrder.run(level, sim, city, "hunt");
            helper.assertTrue(receipt.contains("已派猎人追猎") && sheep.isAlive() && city.food == 0,
                    "实际派猎时，回执只确认派出，不提前报猎获");
            helper.assertTrue(FoodOrder.report(city).contains("还在打猎"), "出猎后还没入库");
            long now = level.getGameTime();
            hunter.behaviourGoal().decide(level, sim, now + 12);
            helper.assertTrue(FoodOrder.report(city).contains("入库 16 份"), "只能回报这一次实际猎获");
            var deliveries = sim.currentState().deliveries;
            helper.assertTrue(!sheep.isAlive() && sim.creatureById(source.id) == null && city.food == 16
                    && deliveries.size() == 1 && deliveries.getFirst().game() == 16,
                    "羊在居民行为中真正被击毙后才入库十六份");
        } finally {
            hunter.discard();
            sheep.discard();
        }
    }

    @GameTest(template = "empty", batch = "food_order_farm", timeoutTicks = 900)
    public static void food_order_farm_repairs_and_relief_harvests(GameTestHelper helper) {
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
            FoodOrder.run(level, sim, city, "farm");
            helper.assertTrue(wheat.getAge(level.getBlockState(mature)) == 1, "照料应使有水有光的麦苗长一阶");
            helper.assertTrue(level.getBlockState(bare).is(Blocks.WHEAT)
                    && level.getBlockState(bare.below()).is(Blocks.FARMLAND) && city.food == 0,
                    "农业增产应补回实际的麦苗和耕地，幼苗不能入库");
            try {
                FoodOrder.run(level, sim, city, "farm");
                helper.fail("同一模拟日的重复指令不能凭空加速");
            } catch (IllegalArgumentException expected) {
                helper.assertTrue(wheat.getAge(level.getBlockState(mature)) == 1 && city.food == 0,
                        "重复照料不能继续改变小麦年龄或粮库");
            }

            level.setBlock(mature, wheat.getStateForAge(wheat.getMaxAge()), flags);
            FoodOrder.run(level, sim, city, "relief");
            helper.assertTrue(wheat.getAge(level.getBlockState(mature)) == 0 && city.food == 6
                    && sim.currentState().deliveries.getFirst().crops() == 6,
                    "断粮时应真正收割成熟麦子并登记粮库");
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
