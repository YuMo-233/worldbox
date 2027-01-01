package com.yumo233.worldbox.entity;

import java.util.List;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.City;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ConstructionWorkerGameTest {
    private ConstructionWorkerGameTest() {}

    @GameTest(template = "empty", timeoutTicks = 80, batch = "resident_age")
    public static void childhood_blocks_construction_until_adulthood(GameTestHelper helper) {
        var person = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), helper.getLevel());
        person.setResidentId(502);
        person.setCityId(1);
        person.setOutfit(com.yumo233.worldbox.sim.ResidentJob.CHILD, 1);
        helper.assertTrue(!person.canWorkConstruction() && Math.abs(person.getScale() - 0.62f) < 0.01,
                "幼儿体型和施工限制应同时生效");
        person.setOutfit(com.yumo233.worldbox.sim.ResidentJob.BUILDER, 3);
        helper.assertTrue(person.canWorkConstruction() && person.getScale() == 1f && person.getCivilizationTier() == 3,
                "成年后应恢复体型并获得本城工种");
        helper.succeed();
    }

    @GameTest(template = "empty", timeoutTicks = 200, batch = "two_home_crews")
    public static void two_crews_wait_for_bystanders(GameTestHelper helper) {
        var level = com.yumo233.worldbox.gametest.SandboxLevelFixture.get(helper.getLevel().getServer());
        // 固定在同一强载区块内部，避免第一个工人站在西侧未激活区块。
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean force = level.setChunkForced(chunk, chunk, true);
        level.getChunk(chunk, chunk);
        helper.runAfterDelay(8, () -> {
            try {
                checkSites(helper, level, center);
            } finally {
                if (force) level.setChunkForced(chunk, chunk, false);
            }
        });
    }

    private static void checkSites(GameTestHelper helper, net.minecraft.server.level.ServerLevel level, int center) {
        BlockPos base = new BlockPos(center, 155, center);
        var centers = List.of(new com.yumo233.worldbox.sim.SimControl.Point(center, center));
        var plank = Blocks.OAK_PLANKS.defaultBlockState();
        var a = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        var b = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        var passer = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        var floor = new java.util.HashMap<BlockPos, net.minecraft.world.level.block.state.BlockState>();
        try {
            for (BlockPos p : BlockPos.betweenClosed(base.offset(-5, -1, -5), base.offset(12, -1, 5))) {
                floor.put(p.immutable(), level.getBlockState(p));
                level.setBlock(p, Blocks.STONE.defaultBlockState(), 2);
            }
            int id = 700;
            for (var person : List.of(a, b, passer)) {
                person.setCityId(person == passer ? 92 : 91);
                person.setResidentId(id++);
                person.setPos(center + (person == a ? -0.5 : person == b ? 9.5 : 0.5), 155, center + 0.5);
                helper.assertTrue(level.addFreshEntity(person), "测试居民入场");
            }
            helper.assertTrue(ResidentEntityService.residentsIn(level).containsAll(List.of(a, b, passer)), "三名居民应进入激活区块");
            helper.assertTrue(!ConstructionCrew.assign(level, 91, 1, base, plank, centers), "路人占位时不能落块");
            ConstructionCrew.assign(level, 91, 2, base.east(8), plank, centers);
            helper.assertTrue(a.onSiteDuty() && b.onSiteDuty() && !passer.onSiteDuty(), "两栋不同工人且不征用外城路人");
            helper.assertTrue(ConstructionCrew.stepAside(level, passer) && passer.hasSimTarget(), "路人应主动离开工位");
            passer.setPos(center + 4.5, 155, center + 3.5);
            helper.assertTrue(ConstructionCrew.assign(level, 91, 1, base, plank, centers), "让路后恢复施工");
            ConstructionCrew.finishTick(level, false);
            helper.assertTrue(!a.onSiteDuty() && !b.onSiteDuty(), "暂停释放两个施工人选");
            a.dailyRoutine(true);
            a.rest(120);
            a.setFallbackTargetIfIdle(center + 10, center);
            helper.assertTrue(a.resting() && !a.hasSimTarget(), "名册更新不打断休息");
        } finally {
            ConstructionCrew.reset(level.getServer());
            a.discard(); b.discard(); passer.discard();
            floor.forEach((pos, block) -> level.setBlock(pos, block, 2));
        }
        helper.succeed();
    }


    @GameTest(template = "empty", timeoutTicks = 900, batch = "worker_ore")
    public static void real_ore_requires_a_worker_and_cannot_be_mined_twice(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        SandboxParams.set(new SandboxParams(512));
        try {
            SandboxLevels.rebuild(server, 44620261210L);
            var level = SandboxLevels.level(server);
            var city = new City(83, 1, 256, 256, "矿场", 25, 120, 80, 0, 1L);
            BlockPos origin = new BlockPos(256, 75, 256);
            for (int x = 13; x <= 19; x++) for (int z = 13; z <= 19; z++) {
                level.getChunk(x, z);
                com.yumo233.worldbox.sandbox.SandboxTreeIndex.queueChunk(level, new net.minecraft.world.level.ChunkPos(x, z));
            }
            BlockPos site = HarvestSite.findOre(level, city, origin, null);
            helper.assertTrue(site != null, "新棋盘真实装饰后应能找到露天矿");
            var before = level.getBlockState(site);
            BlockPos foot = HarvestSite.approach(level, site, origin);
            var miner = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            miner.setCityId(city.id);
            miner.setResidentId(501);
            miner.setPos(256, 75, 256);
            GatherTrip trip = new GatherTrip(miner, GatherTrip.Kind.ORE, site, foot, before, level.getGameTime(), false);
            for (int i = 0; i < 60; i++) trip.advance(level, city, 1);
            helper.assertTrue(miner.getMainHandItem().is(net.minecraft.world.item.Items.STONE_PICKAXE)
                    && level.getBlockState(site) == before && city.coal + city.iron + city.diamond == 0,
                    "赶路期间应拿镐但不得提前入库");
            miner.setPos(foot.getX() + 0.5, foot.getY(), foot.getZ() + 0.5);
            for (int i = 0; i < 50; i++) trip.advance(level, city, 1);
            helper.assertTrue(level.getBlockState(site).is(Blocks.STONE) && city.coal + city.iron + city.diamond == 1,
                    "工人到场后应实际采掉一个矿并入库");
            helper.assertTrue(trip.advance(level, city, 1) == GatherTrip.Result.FAILED && city.coal + city.iron + city.diamond == 1,
                    "已采的矿不能重复产出");
            trip.release();
            helper.assertTrue(!miner.hasSimTask() && miner.getMainHandItem().isEmpty(), "采完放下工具");
            for (int i = 0; i < 8; i++) com.yumo233.worldbox.sandbox.SandboxTreeIndex.processPending();
            var tree = HarvestSite.find(level, city, true, origin);
            helper.assertTrue(tree != null, "原生森林应有能采伐的树");
            var stand = HarvestSite.approach(level, tree, origin);
            int wood = city.wood;
            var trunk = level.getBlockState(tree);
            var chop = new GatherTrip(miner, GatherTrip.Kind.WOOD, tree, stand, trunk, level.getGameTime(), true);
            miner.setPos(stand.getX() + 4.5, stand.getY(), stand.getZ() + 0.5);
            for (int i = 0; i < 40; i++) chop.advance(level, city, 1);
            helper.assertTrue(city.wood == wood && level.getBlockState(tree) == trunk
                    && miner.simTargetX() == stand.getX() + 0.5 && miner.simTargetZ() == stand.getZ() + 0.5,
                    "为住房备木的居民应先走到树边，赶路时保留树和库存");
            miner.setPos(stand.getX() + 0.5, stand.getY(), stand.getZ() + 0.5);
            city.wood = 4096;
            var fullStock = new GatherTrip(miner, GatherTrip.Kind.WOOD, tree, stand, trunk, level.getGameTime(), true);
            for (int i = 0; i < 39; i++) fullStock.advance(level, city, 1);
            helper.assertTrue(fullStock.advance(level, city, 1) == GatherTrip.Result.FAILED
                    && city.wood == 4096 && level.getBlockState(tree) == trunk, "库存满时保留原树");
            fullStock.release();
            city.wood = wood;
            for (int i = 0; i < 39; i++) chop.advance(level, city, 1);
            helper.assertTrue(city.wood == wood && miner.getMainHandItem().is(net.minecraft.world.item.Items.STONE_AXE), "挥斧时不预付木料");
            helper.assertTrue(chop.advance(level, city, 1) == GatherTrip.Result.COLLECTED
                    && city.wood > wood && level.getBlockState(tree).isAir(), "原树消失且木料入库");
            chop.release();
        } finally {
            SandboxParams.set(previous);
            SandboxLevels.rebuild(server, server.getWorldData().worldGenOptions().seed());
        }
        helper.succeed();
    }


    @GameTest(template = "empty", timeoutTicks = 100, batch = "housing_worker")
    public static void walking_and_fallback_leave_the_construction_destination_in_place(GameTestHelper helper) {
        HumanResident worker = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), helper.getLevel());
        BlockPos feet = helper.absolutePos(new BlockPos(1, 1, 1));
        worker.setSimDestination(3.5d, 4.5d, List.of(), 1.0d);
        worker.setConstructionHeldState(Blocks.OAK_PLANKS.defaultBlockState());
        worker.setConstructionDestination(feet);

        worker.setSimDestination(6.5d, 7.5d, List.of(), 1.0d);
        worker.clearSimDestination();
        worker.setFallbackTargetIfIdle(8.5d, 9.5d);
        helper.assertTrue(worker.simTargetX() == feet.getX() + 0.5d && worker.simTargetZ() == feet.getZ() + 0.5d,
                "工人的施工路线应优先于闲逛和名册放置点");
        worker.endTrip();
        helper.assertTrue(worker.hasSimTask(), "到场后仍应保留施工任务");

        worker.interruptConstruction();
        helper.assertTrue(!worker.canWorkConstruction() && worker.getConstructionHeldState().isAir(),
                "险情中应放下施工物品，暂时不接新任务");
        worker.setSimDestination(6.5d, 7.5d, List.of(), 1.0d);
        helper.assertTrue(worker.simTargetX() == 6.5d && worker.simTargetZ() == 7.5d, "工人应能转为逃跑路线");
        helper.succeed();
    }
}
