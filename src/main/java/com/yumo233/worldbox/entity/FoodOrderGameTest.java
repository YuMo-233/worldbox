package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;
import java.util.function.BooleanSupplier;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityBuilder;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sandbox.SetupService;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.ResidentDuty;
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
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class FoodOrderGameTest {
    @GameTest(template = "empty", batch = "food_order", timeoutTicks = 1240)
    public static void food_order_hunt_waits_for_real_kill(GameTestHelper helper) {
        var level = helper.getLevel();
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);
        level.getChunk(chunk, chunk);
        var origin = new BlockPos(center, 155, center);
        Runnable release = () -> { if (forced) level.setChunkForced(chunk, chunk, false); };
        com.yumo233.worldbox.gametest.EntityTickFixture.ready(helper, level, origin, release,
                () -> checkHunt(helper, level, origin, release));
    }

    private static void checkHunt(GameTestHelper helper, ServerLevel level, BlockPos origin, Runnable releaseChunk) {
        var sim = new SandboxSim(56L, 512);
        sim.setTrialFrontier(true);
        sim.setSpeed(1);
        int polityId = sim.foundPolity("猎场王国", 0xff4488ff);
        City city = sim.city(sim.foundCityForce(polityId, origin.getX(), origin.getZ(), 20, "猎场"));
        city.food = 0;
        sim.civic().manage(city);
        var hunter = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        hunter.setCityId(city.id);
        var originalHunter = sim.residentsOf(city.id).stream().filter(resident -> !resident.childAt(sim.day()))
                .findFirst().orElseThrow();
        originalHunter.job = ResidentJob.HUNTER;
        originalHunter.duty = ResidentDuty.CITIZEN;
        hunter.setResidentId(originalHunter.id);
        hunter.setOutfit(ResidentJob.HUNTER, 1);
        hunter.setDuty(ResidentDuty.CITIZEN);
        double startX = origin.getX() + 5.5;
        hunter.setPos(startX, origin.getY(), origin.getZ() + 0.5);
        hunter.setOnGround(true);
        hunter.setPersistenceRequired();
        BooleanSupplier reportPosition = () -> sim.nearby().trackResident(originalHunter, city, hunter.getId(),
                hunter.getX(), hunter.getY(), hunter.getZ(), hunter.getYRot(), hunter.getActivity());
        hunter.bindPosition(originalHunter, reportPosition, () -> sim.nearby().releaseResident(originalHunter.id, hunter.getId()));
        var sheep = new SheepCreature(CreatureEntityTypes.SHEEP_CREATURE.get(), level);
        var changed = new LinkedHashMap<BlockPos, BlockState>();
        for (int x = 0; x <= 10; x++) {
            for (int z = -1; z <= 1; z++) {
                for (int y = -1; y <= 2; y++) {
                    BlockPos pos = origin.offset(x, y, z);
                    changed.put(pos, level.getBlockState(pos));
                    level.setBlockAndUpdate(pos, (y == -1 ? Blocks.STONE : Blocks.AIR).defaultBlockState());
                }
            }
        }
        Runnable cleanup = () -> {
            hunter.discard();
            sheep.discard();
            changed.forEach(level::setBlockAndUpdate);
            releaseChunk.run();
        };
        boolean started = false;
        try {
            helper.assertTrue(reportPosition.getAsBoolean() && level.addFreshEntity(hunter), "猎人真身应登记并进入激活区块");
            double x = origin.getX() + 10.5;
            double z = origin.getZ() + 0.5;
            var source = sim.addCreature(sheep.getSpecies(), x, z);
            sheep.setCreatureId(source.id);
            sheep.setPos(x, origin.getY(), z);
            sheep.setNoAi(true);
            sheep.setPersistenceRequired();
            helper.assertTrue(sheep.claim(sim, source), "派猎前必须先绑定实际猎物名册");
            helper.assertTrue(level.addFreshEntity(sheep), "真羊应进入激活区块");
            String receipt = FoodOrder.run(level, sim, city, "hunt");
            helper.assertTrue(receipt.contains("已派猎人追猎") && sheep.isAlive() && city.food == 0,
                    "实际派猎时只确认派出");
            helper.assertTrue(FoodOrder.report(sim, city).contains("还在打猎"), "出猎后尚未入库");
            helper.assertTrue(hunter.distanceToSqr(sheep) >= 25 && sheep.getHealth() == sheep.getMaxHealth(),
                    "五格外派猎应只设置追赶路线");
            awaitKill(helper, level, sim, city, hunter, sheep, source, startX, cleanup, 90);
            started = true;
        } finally {
            if (!started) cleanup.run();
        }
    }

    private static void awaitKill(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                  AbstractResident hunter, CreatureEntity sheep, Creature source,
                                  double startX, Runnable cleanup, int remaining) {
        helper.runAfterDelay(2, () -> {
            try {
                for (int tick = 0; tick < 2; tick++) sim.pollAdvance();
                FoodOrder.tickHunts(level, sim);
                FoodOrder.advanceCargo(level, sim, hunter, true);
                var cargo = sim.civic().huntCargo(city.id);
                helper.assertTrue(city.food == 0 && sim.civic().town(city.id).game == 0
                        && sim.currentState().deliveries.isEmpty(), "猎人尚未回仓，粮食不能入账");
                if (sheep.isAlive()) {
                    helper.assertTrue(cargo == null && sim.creatureById(source.id) == source,
                            "真羊仍活着时不能有猎获在途");
                    helper.assertTrue(remaining > 0, "猎人未能走近并击毙真羊，当前距离 " + hunter.distanceTo(sheep));
                    awaitKill(helper, level, sim, city, hunter, sheep, source, startX, cleanup, remaining - 2);
                    return;
                }
                helper.assertTrue(hunter.getX() > startX + 2 && hunter.distanceToSqr(sheep) <= 2.25
                        && sheep.getLastHurtByMob() == hunter, "原猎人必须实际跑到近身距离并击毙真羊");
                helper.assertTrue(sim.creatureById(source.id) == null && cargo != null
                        && cargo.worker() == hunter.getResidentId() && cargo.amount() == 16,
                        "已击毙并摘除真羊，十六份猎获应在原猎人手中");
                helper.assertTrue(FoodOrder.recall(sim, city).contains("已停猎"), "停猎应保留在途猎获");
                awaitDelivery(helper, level, sim, city, hunter, cleanup, 128);
            } catch (RuntimeException | Error error) {
                cleanup.run();
                throw error;
            }
        });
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
