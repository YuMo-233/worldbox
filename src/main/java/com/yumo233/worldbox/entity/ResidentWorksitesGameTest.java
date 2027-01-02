package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.build.CityLayout;
import com.yumo233.worldbox.gametest.EntityTickFixture;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentRoutine;
import com.yumo233.worldbox.sim.SimControl;

import java.util.HashMap;

import net.minecraft.core.BlockPos;
import net.minecraft.core.Direction;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.world.entity.item.ItemEntity;
import net.minecraft.world.item.Items;
import net.minecraft.world.level.block.Block;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.CampfireBlock;
import net.minecraft.world.level.block.CropBlock;
import net.minecraft.world.level.block.DoorBlock;
import net.minecraft.world.level.block.state.BlockState;
import net.minecraft.world.level.block.state.properties.DoubleBlockHalf;
import net.minecraft.world.phys.AABB;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentWorksitesGameTest {
    @GameTest(template = "empty", batch = "resident_home_door", timeoutTicks = 1500)
    public static void resident_walks_through_wooden_door_in_both_directions(GameTestHelper helper) {
        walkDoor(helper, false);
    }

    static void walkDoor(GameTestHelper helper, boolean stairs) {
        var level = helper.getLevel();
        var origin = new BlockPos(296, 158, 280);
        var roomChunk = new net.minecraft.world.level.ChunkPos(origin);
        level.getChunkSource().addRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, roomChunk, 3, roomChunk);
        boolean forced = level.setChunkForced(roomChunk.x, roomChunk.z, true);
        level.getChunk(roomChunk.x, roomChunk.z);
        Runnable unload = () -> {
            level.getChunkSource().removeRegionTicket(RiverFishHabitatGameTest.FISH_TICKET, roomChunk, 3, roomChunk);
            if (forced) level.setChunkForced(roomChunk.x, roomChunk.z, false);
        };
        EntityTickFixture.ready(helper, level, origin, unload, () -> {
            var saved = new HashMap<BlockPos, BlockState>();
            var resident = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            resident.setResidentId(17);
            Runnable cleanup = () -> {
                resident.discard();
                saved.forEach((pos, state) -> level.setBlock(pos, state, Block.UPDATE_CLIENTS));
                unload.run();
            };
            try {
                for (int z = -4; z <= 6; z++) {
                    for (int x = 0; x <= 6; x++) {
                        int floor = stairs && z < 0 ? -2 : 0;
                        for (int y = floor; y <= 3; y++) {
                            BlockPos pos = stairs ? origin.offset(z, y, x) : origin.offset(x, y, z);
                            saved.put(pos, level.getBlockState(pos));
                            boolean wall = z >= 0 && (z == 0 || z == 6 || x == 0 || x == 6);
                            var block = y == floor || z >= 0 && (y == 3 || wall) ? Blocks.STONE : Blocks.AIR;
                            level.setBlock(pos, block.defaultBlockState(), Block.UPDATE_CLIENTS);
                        }
                    }
                }
                var facing = stairs ? Direction.WEST : Direction.NORTH;
                var entrance = stairs ? origin.offset(0, 0, 3) : origin.offset(3, 0, 0);
                var house = new CityLayout.House(0, origin.getX(), origin.getZ(), 7, origin.getY(),
                        entrance.getX(), entrance.getZ(), facing);
                BlockPos outside = stairs ? origin.offset(-3, -1, 3) : origin.offset(3, 1, -3);
                var yard = new SimControl.Point(outside.getX() + 0.5, outside.getZ() + 0.5);
                var address = new ResidentRoutine.Address(house, yard);
                if (stairs) {
                    var stair = Blocks.OAK_STAIRS.defaultBlockState().setValue(
                            net.minecraft.world.level.block.StairBlock.FACING, Direction.EAST);
                    level.setBlock(entrance.west().below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_CLIENTS);
                    level.setBlock(entrance.west(), stair, Block.UPDATE_CLIENTS);
                    level.setBlock(entrance.west(2).below(), stair, Block.UPDATE_CLIENTS);
                    helper.assertTrue(ResidentWorksites.approachFoot(level, entrance.west().above())
                            && !ResidentWorksites.approachFoot(level, entrance.west()), "门前脚位必须在楼梯上方");
                }
                var door = Blocks.OAK_DOOR.defaultBlockState().setValue(DoorBlock.FACING, facing);
                level.setBlock(address.door(), door, Block.UPDATE_CLIENTS);
                level.setBlock(address.door().above(), door.setValue(DoorBlock.HALF, DoubleBlockHalf.UPPER), Block.UPDATE_CLIENTS);
                resident.setPos(outside.getX() + 0.5, outside.getY(), outside.getZ() + 0.5);
                resident.setOnGround(true);
                BlockPos room = ResidentWorksites.homeInterior(level, resident, address);
                BlockPos indoors = address.door().relative(facing.getOpposite(), 4);
                helper.assertTrue(room != null && (stairs ? room.getX() > address.door().getX() : room.getZ() > address.door().getZ())
                        && ResidentWorksites.usableHomeFoot(level, indoors), "门后应有可休息的室内地面");
                helper.assertTrue(level.addFreshEntity(resident), "居民应进入激活区块");
                helper.runAfterDelay(4, () -> {
                    resident.rest(450);
                    resident.setGroundDestination(indoors, ResidentActivity.GOING_HOME);
                    awaitDoorTrip(helper, resident, address.door(), indoors, 180, false,
                            "居民应穿过木门走进住宅", cleanup, () -> {
                                var exit = ResidentWorksites.homeExit(level, resident, address);
                                helper.assertTrue(exit != null && (stairs ? exit.getX() < address.door().getX()
                                        && exit.getZ() == address.door().getZ() : exit.getZ() < address.door().getZ()
                                        && exit.getX() == address.door().getX()), "晨间应能找到门外的落脚点");
                                resident.setGroundDestination(outside, ResidentActivity.SEEKING_WORK);
                                awaitDoorTrip(helper, resident, address.door(), outside, 180, false,
                                        "居民应能开门返岗", cleanup, () -> {
                                            cleanup.run();
                                            helper.succeed();
                                        });
                            });
                });
            } catch (RuntimeException failure) {
                cleanup.run();
                throw failure;
            }
        });
    }

    private static void awaitDoorTrip(GameTestHelper helper, HumanResident resident, BlockPos door,
                                      BlockPos target, int remaining, boolean opened, String failure,
                                      Runnable cleanup, Runnable arrived) {
        helper.runAfterDelay(1, () -> {
            var state = helper.getLevel().getBlockState(door);
            var upper = helper.getLevel().getBlockState(door.above());
            boolean lowerOpen = state.is(Blocks.OAK_DOOR) && state.getValue(DoorBlock.OPEN);
            boolean upperOpen = upper.is(Blocks.OAK_DOOR) && upper.getValue(DoorBlock.OPEN);
            boolean sawOpen = opened || lowerOpen && upperOpen;
            boolean closed = state.is(Blocks.OAK_DOOR) && upper.is(Blocks.OAK_DOOR) && !lowerOpen && !upperOpen;
            boolean atTarget = resident.blockPosition().equals(target) && !resident.hasSimTask()
                    && resident.distanceToSqr(target.getX() + 0.5, target.getY(), target.getZ() + 0.5) <= 0.42 * 0.42;
            if (atTarget && sawOpen && closed) {
                arrived.run();
                return;
            }
            if (remaining > 0) {
                awaitDoorTrip(helper, resident, door, target, remaining - 1, sawOpen, failure, cleanup, arrived);
                return;
            }
            var path = resident.getNavigation().getPath();
            String route = path == null ? "无" : path.getNextNodeIndex() + "/" + path.getNodeCount()
                    + ", reach=" + path.canReach() + ", end=" + path.getEndNode();
            var doorway = new AABB(door).expandTowards(0, 1, 0).inflate(0.08, 0, 0.08);
            var occupants = helper.getLevel().getEntities(resident, doorway, entity -> entity.isAlive())
                    .stream().map(entity -> entity.getType().toShortString()).toList();
            String diagnostic = failure + "：脚位=" + resident.position() + "，目标=" + target
                    + "，实体刻=" + resident.tickCount + "，区段激活="
                    + helper.getLevel().isPositionEntityTicking(resident.blockPosition())
                    + "，在地面=" + resident.onGround() + "，还在赶路=" + resident.hasSimTask()
                    + "，门下半开=" + lowerOpen + "，门上半开=" + upperOpen + "，开过门=" + sawOpen
                    + "，门口实体=" + occupants + "，路径=" + route;
            cleanup.run();
            helper.fail(diagnostic);
        });
    }

    @GameTest(template = "empty", batch = "resident_work_farm")
    public static void harvest_replants_once_without_drops(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos crop = helper.absolutePos(new BlockPos(1, 2, 1));
        CropBlock wheat = (CropBlock) Blocks.WHEAT;
        level.setBlock(crop.below(), Blocks.FARMLAND.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(crop, wheat.getStateForAge(wheat.getMaxAge()), Block.UPDATE_ALL);

        helper.assertTrue(FarmProduction.take(level, crop) == 6, "一株成熟小麦收六份粮");
        helper.assertTrue(level.getBlockState(crop) == wheat.getStateForAge(0), "只留下幼苗");
        helper.assertTrue(FarmProduction.take(level, crop) == 0, "同一株幼苗无法重复收割");
        helper.assertTrue(level.getEntitiesOfClass(ItemEntity.class, new AABB(crop).inflate(1)).isEmpty(),
                "收成入账后无额外掉落");
        helper.succeed();
    }

    @GameTest(template = "empty", batch = "resident_work_farm")
    public static void real_field_yields_after_four_days_and_stops_when_dismantled(GameTestHelper helper) {
        helper.assertTrue(FarmProduction.averageDailyYield(56) == 84, "两块满田的选址估算为日均84粮");
        var level = helper.getLevel();
        BlockPos crop = helper.absolutePos(new BlockPos(1, 2, 1));
        BlockPos water = crop.east().below();
        BlockPos canal = crop.south().below();
        var field = new CityLayout.FarmSlot(0, crop.getX() - 1, crop.getZ() - 1, 3, 5, crop.getY(), water);
        CropBlock wheat = (CropBlock) Blocks.WHEAT;
        level.setBlock(crop.below(), Blocks.FARMLAND.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(crop, wheat.getStateForAge(0), Block.UPDATE_ALL);
        level.setBlock(water, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(canal, Blocks.WATER.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(crop.west(), Blocks.GLOWSTONE.defaultBlockState(), Block.UPDATE_ALL);
        helper.runAfterDelay(4, () -> {
            helper.assertTrue(FarmProduction.waterPresent(level, water), "实际水源已就位");
            boolean canalPresent = FarmProduction.hasCanalWater(level, field, crop.getX(), canal.getZ());
            helper.assertTrue(canalPresent, "现场渠水在作物灌溉范围内");
            level.setBlock(crop, wheat.getStateForAge(0), Block.UPDATE_ALL);
            for (int day = 1; day < 4; day++) {
                helper.assertTrue(FarmProduction.growAndHarvest(level, crop, canalPresent) == 0, "幼苗不能产粮");
                helper.assertTrue(wheat.getAge(level.getBlockState(crop)) == day * 2, "每天推进两级苗龄");
            }
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, canalPresent, false) == 0
                    && wheat.isMaxAge(level.getBlockState(crop)), "第四天日结只让小麦成熟");
            helper.assertTrue(FarmProduction.reap(level, crop) == 6 && level.getBlockState(crop).isAir(),
                    "实体收麦取得六份粮和一个可核对的来源格");
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, canalPresent, false) == 0
                    && FarmProduction.reap(level, crop) == 0, "同一格日结与实体收麦都不能重复入账");
            helper.assertTrue(FarmProduction.plant(level, field, crop), "采过的空田重新播下新麦");
            level.setBlock(canal, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(FarmProduction.waterPresent(level, water), "填渠后天然水源仍存在");
            boolean blockedCanal = FarmProduction.hasCanalWater(level, field, crop.getX(), canal.getZ());
            helper.assertTrue(!blockedCanal && FarmProduction.growAndHarvest(level, crop, blockedCanal) == 0
                    && wheat.getAge(level.getBlockState(crop)) == 0, "填掉全部近处渠水时幼苗不推进");
            level.setBlock(water, Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(!FarmProduction.waterPresent(level, water), "移除水源立即失效");
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, false) == 0
                    && wheat.getAge(level.getBlockState(crop)) == 0, "断水时幼苗不推进");
            level.setBlock(crop.below(), Blocks.STONE.defaultBlockState(), Block.UPDATE_ALL);
            helper.assertTrue(FarmProduction.growAndHarvest(level, crop, true) == 0, "拆毁后无产出");
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "resident_work_cook")
    public static void cooking_spends_surplus_only_after_serving(GameTestHelper helper) {
        var level = helper.getLevel();
        BlockPos fire = helper.absolutePos(new BlockPos(1, 2, 1));
        var stove = Blocks.CAMPFIRE.defaultBlockState();
        level.setBlock(fire.below(), Blocks.OAK_PLANKS.defaultBlockState(), Block.UPDATE_ALL);
        level.setBlock(fire, stove, Block.UPDATE_ALL);
        var city = new City(1, 1, fire.getX(), fire.getZ(), "试验城", 10, 22, 70, 0, 0);
        var site = new ResidentWorksites.Site(fire.east(), fire);

        helper.assertTrue(!ResidentWorksites.cook(level, city, site) && city.food == 22, "两日口粮不得扣除");
        city.food = 26;
        helper.assertTrue(ResidentWorksites.cook(level, city, site) && city.food == 23, "出炉后扣三份余粮");
        var servings = level.getEntitiesOfClass(ItemEntity.class, new AABB(site.feet()).inflate(1),
                item -> item.getItem().is(Items.BREAD));
        try {
            helper.assertTrue(servings.size() == 1 && servings.getFirst().getItem().getCount() == 1, "只出炉一份面包");
            helper.assertTrue(!ResidentWorksites.cook(level, city, site) && city.food == 23, "未拾取时不能堆第二份");
        } finally {
            servings.forEach(ItemEntity::discard);
        }
        level.setBlock(fire, stove.setValue(CampfireBlock.LIT, false), Block.UPDATE_ALL);
        helper.assertTrue(!ResidentWorksites.cook(level, city, site) && city.food == 23, "灭火后不做饭或扣粮");
        helper.succeed();
    }
}
