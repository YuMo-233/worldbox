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
    @GameTest(template = "empty", batch = "resident_hunt", timeoutTicks = 80)
    public static void hunter_delivers_food_once_per_real_kill(GameTestHelper helper) {
        var level = helper.getLevel();
        // 用固定尺寸的本地模拟与同一强载区块内的实体，避免测试模板摆放坐标影响寻猎范围。
        int center = 256 + 5;
        int chunk = center >> 4;
        boolean forced = level.setChunkForced(chunk, chunk, true);
        level.getChunk(chunk, chunk);
        helper.runAfterDelay(8, () -> {
            try {
                checkHunt(helper, new BlockPos(center, 155, center));
            } finally {
                if (forced) level.setChunkForced(chunk, chunk, false);
            }
            helper.succeed();
        });
    }

    private static void checkHunt(GameTestHelper helper, BlockPos origin) {
        var level = helper.getLevel();
        var sim = new SandboxSim(56L, 512);
        sim.setTrialFrontier(true);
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
            ResidentWork noPrey = startHunt(level, hunter, sim, city, now);
            noPrey.advance(level, sim, now);
            noPrey.advance(level, sim, now + 12);
            helper.assertTrue(wolf.isAlive() && wolf.getHealth() == wolf.getMaxHealth()
                    && sim.creatureById(wolfSource.id) == wolfSource && city.food == 0,
                    "狼是威胁，猎人不会把它当猎物");

            Creature sheepSource = spawn(helper, level, sim, sheep, origin.east(2));
            sheep.setInvulnerable(true);
            ResidentWork miss = startHunt(level, hunter, sim, city, now + 20);
            helper.assertTrue(miss.advance(level, sim, now + 20), "发现真身羊后应开始瞄准");
            miss.advance(level, sim, now + 32);
            helper.assertTrue(sheep.isAlive() && sim.creatureById(sheepSource.id) == sheepSource && city.food == 0,
                    "伤害未命中且羊存活时没有猎获");

            sheep.setInvulnerable(false);
            ResidentWork hit = startHunt(level, hunter, sim, city, now + 40);
            helper.assertTrue(hit.advance(level, sim, now + 40) && city.food == 0, "瞄准时没有猎获");
            helper.assertTrue(!hit.advance(level, sim, now + 52) && !sheep.isAlive()
                    && sim.creatureById(sheepSource.id) == null && city.food == 0
                    && sim.civic().huntCargo(city.id).worker() == hunter.getResidentId(), "击毙羊后只确认猎获在途");
            helper.assertTrue(FoodOrder.advanceCargo(level, sim, hunter, true) && city.food == 16
                    && town.game == 16, "原猎人在交粮点核实入库十六份");
            helper.assertTrue(!FoodOrder.advanceCargo(level, sim, hunter, true) && city.food == 16,
                    "同一份猎获只能交一次");

            Creature ratSource = spawn(helper, level, sim, rat, origin.east(3));
            ResidentWork smallGame = startHunt(level, hunter, sim, city, now + 60);
            helper.assertTrue(smallGame.advance(level, sim, now + 60), "鼠也可以作为试玩猎物");
            helper.assertTrue(!smallGame.advance(level, sim, now + 72) && !rat.isAlive()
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
