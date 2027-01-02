package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.Creature;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder(WorldBoxMod.MODID)
@PrefixGameTestTemplate(false)
public final class ResidentHuntGameTest {
    @GameTest(template = "empty", batch = "resident_hunt", timeoutTicks = 1080)
    public static void hunter_delivers_food_once_per_real_kill(GameTestHelper helper) {
        var level = helper.getLevel();
        // 用固定尺寸的本地模拟与同一强载区块内的实体，避免测试模板摆放坐标影响寻猎范围。
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);
        level.getChunk(chunk, chunk);
        com.yumo233.worldbox.gametest.EntityTickFixture.ready(helper, level, new BlockPos(center, 155, center),
                () -> { if (forced) level.setChunkForced(chunk, chunk, false); }, () -> {
            try {
                checkHunt(helper, new BlockPos(center, 155, center));
            } finally {
                if (forced) level.setChunkForced(chunk, chunk, false);
            }
            helper.succeed();
        });
    }

    @GameTest(template = "empty", batch = "resident_hunt_ordinary", timeoutTicks = 1080)
    public static void ordinary_hunt_keeps_immediate_food_and_storage_limit(GameTestHelper helper) {
        var level = helper.getLevel();
        var origin = new BlockPos(261, 155, 301);
        int chunkX = origin.getX() >> 4, chunkZ = origin.getZ() >> 4;
        boolean forced = level.setChunkForced(chunkX, chunkZ, true);
        level.getChunk(chunkX, chunkZ);
        com.yumo233.worldbox.gametest.EntityTickFixture.ready(helper, level, origin,
                () -> { if (forced) level.setChunkForced(chunkX, chunkZ, false); }, () -> {
            var sim = new SandboxSim(56L, 512);
            int owner = sim.foundPolity("试验王国", 0xff4488ff);
            City city = sim.city(sim.foundCityForce(owner, origin.getX(), origin.getZ(), 20, "普通猎场"));
            city.food = 0;
            var hunter = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
            var resident = sim.residentsOf(city.id).getFirst();
            hunter.setCityId(city.id);
            hunter.setResidentId(resident.id);
            hunter.bindPosition(resident, () -> true, () -> {});
            hunter.setOutfit(ResidentJob.HUNTER, 1);
            hunter.setPos(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
            hunter.setOnGround(true);
            var first = new SheepCreature(CreatureEntityTypes.SHEEP_CREATURE.get(), level);
            var second = new SheepCreature(CreatureEntityTypes.SHEEP_CREATURE.get(), level);
            BlockPos ground = origin.below();
            var original = level.getBlockState(ground);
            try {
                level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState());
                helper.assertTrue(level.addFreshEntity(hunter), "普通猎人应进入激活区块");
                spawn(helper, level, sim, first, origin.east());
                long now = level.getGameTime();
                var hunt = startHunt(level, hunter, sim, city, now);
                hunt.advance(level, sim, now);
                hunt.advance(level, sim, now + ResidentWork.HUNT_WINDUP);
                helper.assertTrue(!first.isAlive() && city.food == 1 && sim.civic().huntCargo(city.id) == null,
                        "普通沙盘击杀真羊直接入库一份");

                int full = city.population * com.yumo233.worldbox.sim.SimRules.FOOD_STORE_MAX_DAYS;
                city.food = full;
                spawn(helper, level, sim, second, origin.east());
                hunt = startHunt(level, hunter, sim, city, now + 20);
                hunt.advance(level, sim, now + 20);
                hunt.advance(level, sim, now + 20 + ResidentWork.HUNT_WINDUP);
                helper.assertTrue(!second.isAlive() && city.food == full && sim.civic().huntCargo(city.id) == null,
                        "普通沙盘满仓后击杀仍不超过库存上限");
            } finally {
                hunter.discard();
                first.discard();
                second.discard();
                level.setBlockAndUpdate(ground, original);
                if (forced) level.setChunkForced(chunkX, chunkZ, false);
            }
            helper.succeed();
        });
    }

    private static void checkHunt(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        var sim = new SandboxSim(56L, 512);
        sim.setTrialFrontier(true);
        sim.setSpeed(1);
        int polityId = sim.foundPolity("试验王国", 0xff4488ff);
        City city = sim.city(sim.foundCityForce(polityId, origin.getX(), origin.getZ(), 20, "试验猎场"));
        city.food = 0;
        var town = sim.civic().manage(city);
        BlockPos ground = origin.below();
        var oldGround = level.getBlockState(ground);
        level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState());

        var hunter = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        hunter.setCityId(city.id);
        var originalHunter = sim.residentsOf(city.id).getFirst();
        hunter.setResidentId(originalHunter.id);
        hunter.bindPosition(originalHunter, () -> true, () -> {});
        hunter.setOutfit(ResidentJob.HUNTER, 1);
        hunter.setPos(origin.getX() + 0.5, origin.getY(), origin.getZ() + 0.5);
        hunter.setOnGround(true);
        var wolf = new WolfCreature(CreatureEntityTypes.WOLF_CREATURE.get(), level);
        var sheep = new SheepCreature(CreatureEntityTypes.SHEEP_CREATURE.get(), level);
        var rat = new RatCreature(CreatureEntityTypes.RAT_CREATURE.get(), level);
        try {
            helper.assertTrue(level.addFreshEntity(hunter), "猎人应进入激活区块");
            Creature wolfSource = spawn(helper, level, sim, wolf, origin.east());
            long now = level.getGameTime();
            ResidentWork noPrey = ResidentWork.prepareHunt(level, hunter, sim, city);
            helper.assertTrue(!noPrey.hasHuntPrey() && wolf.isAlive() && wolf.getHealth() == wolf.getMaxHealth()
                    && sim.creatureById(wolfSource.id) == wolfSource && city.food == 0,
                    "狼是威胁，猎人不会把它当猎物");
            helper.assertTrue(!noPrey.advance(level, sim, now), "没有猎物和巡逻点的空单应安全结束");

            Creature sheepSource = spawn(helper, level, sim, sheep, origin.east(5));
            ResidentWork pursuit = ResidentWork.prepareHunt(level, hunter, sim, city);
            helper.assertTrue(pursuit.advance(level, sim, now) && hunter.hasSimTask(),
                    "发现五格外的真羊后应设置追赶路线");
            advanceHunt(level, sim, pursuit, now, 16);
            helper.assertTrue(sheep.getHealth() == sheep.getMaxHealth() && sim.civic().huntCargo(city.id) == null,
                    "五格外不能隔空伤羊或领取猎获");

            checkCover(helper, level, sim, city, hunter, sheep, origin, now + 18);

            sheep.setPos(origin.getX() + 1.5, origin.getY(), origin.getZ() + 0.5);
            sheep.setInvulnerable(true);
            ResidentWork miss = ResidentWork.prepareHunt(level, hunter, sim, city);
            helper.assertTrue(miss.advance(level, sim, now + 20), "贴近真羊后应举手准备攻击");
            advanceHunt(level, sim, miss, now + 20, ResidentWork.HUNT_WINDUP);
            helper.assertTrue(sheep.isAlive() && sim.creatureById(sheepSource.id) == sheepSource && city.food == 0,
                    "生效伤害缺失时没有猎获");

            sheep.setInvulnerable(false);
            ResidentWork hit = ResidentWork.prepareHunt(level, hunter, sim, city);
            helper.assertTrue(hit.advance(level, sim, now + 40) && city.food == 0, "举手时没有猎获");
            helper.assertTrue(!advanceHunt(level, sim, hit, now + 40, ResidentWork.HUNT_WINDUP) && !sheep.isAlive()
                    && sim.creatureById(sheepSource.id) == null && city.food == 0
                    && sim.civic().huntCargo(city.id).worker() == hunter.getResidentId(), "击毙羊后只确认猎获在途");
            helper.assertTrue(FoodOrder.advanceCargo(level, sim, hunter, true) && city.food == 16
                    && town.game == 16, "原猎人在交粮点核实入库十六份");
            helper.assertTrue(!FoodOrder.advanceCargo(level, sim, hunter, true) && city.food == 16,
                    "同一份猎获只能交一次");

            Creature ratSource = spawn(helper, level, sim, rat, origin);
            rat.setPos(origin.getX() + 1.1, origin.getY(), origin.getZ() + 0.5);
            ResidentWork smallGame = ResidentWork.prepareHunt(level, hunter, sim, city);
            helper.assertTrue(smallGame.advance(level, sim, now + 60), "贴身鼠也可以作为试玩猎物");
            helper.assertTrue(!advanceHunt(level, sim, smallGame, now + 60, ResidentWork.HUNT_WINDUP) && !rat.isAlive()
                    && sim.creatureById(ratSource.id) == null && city.food == 16, "击毙鼠后还未入库");
            helper.assertTrue(FoodOrder.advanceCargo(level, sim, hunter, true) && city.food == 18
                    && town.game == 18, "原猎人交回鼠的两份猎获");
            var deliveries = sim.currentState().deliveries;
            helper.assertTrue(deliveries.size() == 1 && deliveries.getFirst().cityId() == city.id
                    && deliveries.getFirst().game() == 18 && deliveries.getFirst().crops() == 0,
                    "十八份粮都应记入本城狩猎账");
        } finally {
            hunter.discard();
            wolf.discard();
            sheep.discard();
            rat.discard();
            level.setBlockAndUpdate(ground, oldGround);
        }
    }

    private static void checkCover(GameTestHelper helper, ServerLevel level, SimControl sim, City city,
                                   AbstractResident hunter, CreatureEntity sheep, BlockPos origin, long now) {
        BlockPos screen = origin.east();
        var footBlock = level.getBlockState(screen);
        var headBlock = level.getBlockState(screen.above());
        double z = origin.getZ() + 0.5;
        hunter.setPos(origin.getX() + 1.0, origin.getY(), z);
        hunter.setOnGround(true);
        sheep.setPos(origin.getX() + 2.04, origin.getY(), z);
        level.setBlockAndUpdate(screen, Blocks.IRON_BARS.defaultBlockState());
        level.setBlockAndUpdate(screen.above(), Blocks.IRON_BARS.defaultBlockState());
        try {
            ResidentWork blocked = ResidentWork.prepareHunt(level, hunter, sim, city);
            helper.assertTrue(blocked.advance(level, sim, now), "栏杆后贴身猎物仍可尝试绕行追赶");
            advanceHunt(level, sim, blocked, now, 16);
            helper.assertTrue(sheep.getHealth() == sheep.getMaxHealth() && sim.civic().huntCargo(city.id) == null,
                    "跨栏杆的贴身挥击不能穿过碰撞遮挡");
        } finally {
            level.setBlockAndUpdate(screen.above(), headBlock);
            level.setBlockAndUpdate(screen, footBlock);
            hunter.setPos(origin.getX() + 0.5, origin.getY(), z);
            hunter.setOnGround(true);
        }
    }

    private static boolean advanceHunt(ServerLevel level, SimControl sim, ResidentWork hunt, long start, int ticks) {
        for (int tick = 0; tick < ticks; tick++) sim.pollAdvance();
        return hunt.advance(level, sim, start + ticks);
    }

    private static Creature spawn(GameTestHelper helper, ServerLevel level, SimControl sim,
                                  CreatureEntity animal, BlockPos position) {
        double x = position.getX() + 0.5;
        double z = position.getZ() + 0.5;
        Creature source = sim.addCreature(animal.getSpecies(), x, z);
        animal.setCreatureId(source.id);
        animal.setPos(x, position.getY(), z);
        helper.assertTrue(animal.claim(sim, source), "测试动物应绑定名册");
        helper.assertTrue(level.addFreshEntity(animal), "测试动物应进入激活区块");
        return source;
    }

    private static ResidentWork startHunt(ServerLevel level, AbstractResident hunter, SimControl sim, City city, long now) {
        var lookout = new SimControl.Point(hunter.getX(), hunter.getZ());
        return ResidentWork.start(level, hunter, sim, city, lookout, now, new SimControl.BehaviourRandom(56L));
    }
}
