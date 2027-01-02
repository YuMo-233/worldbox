package com.yumo233.worldbox.entity;

import java.util.Comparator;
import java.util.LinkedHashMap;

import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine")
@PrefixGameTestTemplate(false)
public final class FarHuntGameTest {
    @GameTest(template = "empty", batch = "far_hunt", timeoutTicks = 80)
    public static void far_hunt_retargets_and_deposits_once_after_reload(GameTestHelper helper) {
        ServerLevel level = helper.getLevel();
        var origin = new BlockPos(258, 155, 280);
        int chunkX = origin.getX() >> 4;
        int chunkZ = origin.getZ() >> 4;
        boolean forced = level.setChunkForced(chunkX, chunkZ, true);
        level.getChunk(chunkX, chunkZ);
        helper.runAfterDelay(8, () -> {
            var floor = new LinkedHashMap<BlockPos, BlockState>();
            try {
                for (int x = 0; x <= 11; x++) {
                    var ground = origin.offset(x, -1, 0);
                    floor.put(ground, level.getBlockState(ground));
                    level.setBlockAndUpdate(ground, Blocks.STONE.defaultBlockState());
                }
                checkHunt(helper, level, origin);
            } finally {
                floor.forEach(level::setBlockAndUpdate);
                if (forced) level.setChunkForced(chunkX, chunkZ, false);
            }
            helper.succeed();
        });
    }

    private static void checkHunt(GameTestHelper helper, ServerLevel level, BlockPos origin) {
        var sim = new SandboxSim(56L, 512);
        sim.setTrialFrontier(true);
        int owner = sim.foundPolity("试验王国", 0xff4488ff);
        City city = sim.city(sim.foundCityForce(owner, origin.getX(), origin.getZ(), 20, "试验猎场"));
        city.food = 0;
        var worker = sim.residentsOf(city.id).stream()
                .filter(r -> !r.childAt(sim.day()) && r.job != ResidentJob.CHILD && r.duty == ResidentDuty.CITIZEN)
                .min(Comparator.comparing((com.yumo233.worldbox.sim.Resident r) -> r.job != ResidentJob.HUNTER)
                        .thenComparingInt(r -> r.id)).orElseThrow();
        double startX = origin.getX() + 1.5, z = origin.getZ() + 0.5;
        sim.nearby().moveUnobservedResident(city, worker, startX, origin.getY(), z, ResidentActivity.RESTING);
        var first = sim.addCreature(CreatureSpecies.SHEEP, origin.getX() + 10.5, z);
        var second = sim.addCreature(CreatureSpecies.SHEEP, origin.getX() + 11.5, z);
        FoodOrder.run(level, sim, city, "hunt");
        helper.assertTrue(FoodOrder.busyHunter(sim, worker.id) && sim.nearby().residentEntityId(worker.id) == 0,
                "必须从名册派出没有实体的猎人");
        helper.assertTrue(FoodOrder.run(level, sim, city, "hunt").contains("未重复派人"), "同城不得重复发派");
        advance(level, sim, 40);
        helper.assertTrue(sim.nearby().residentX(city, worker) == startX && sim.creatureById(first.id) == first,
                "暂停时猎人与猎物保持原位");

        sim.removeCreature(first.id, "测试猎物消失");
        sim.setSpeed(1);
        advance(level, sim, 1);
        helper.assertTrue(sim.nearby().residentX(city, worker) > startX && sim.creatureById(second.id) == second
                && city.food == 0, "原猎人应重选附近真实猎物并徒步追赶");
        int preyEntityId = 99;
        helper.assertTrue(sim.nearby().trackCreature(second, preyEntityId, second.x, origin.getY(), second.z, 0),
                "为猎物登记模拟的实体占用，猎人继续用名册推进。");
        advance(level, sim, 80);
        helper.assertTrue(sim.nearby().residentX(city, worker) > second.x - 4
                && sim.creatureById(second.id) == second && sim.civic().huntCargo(city.id) == null,
                "猎物有实体时，远景猎人应走进射程继续接近，由真身接管射击。");
        sim.nearby().releaseCreature(second.id, preyEntityId);
        for (int i = 0; i < 160 && sim.civic().huntCargo(city.id) == null; i++) advance(level, sim, 1);
        var cargo = sim.civic().huntCargo(city.id);
        helper.assertTrue(cargo != null && cargo.worker() == worker.id && cargo.amount() == 16
                && sim.creatureById(second.id) == null && city.food == 0, "猎物消失后十六份猎获仍在原猎人手中");

        var restored = new SandboxSim(56L, 512);
        restored.restoreState(sim.currentState());
        City restoredCity = restored.city(city.id);
        var carrier = restored.resident(worker.id);
        helper.assertTrue(restored.nearby().residentX(restoredCity, carrier) == cargo.lastX()
                && restored.nearby().residentFeet(carrier) == cargo.lastY(), "读档恢复原猎人的持货脚位");
        restored.setSpeed(1);
        advance(level, restored, 80);
        var deliveries = restored.currentState().deliveries;
        helper.assertTrue(restoredCity.food == 16 && restored.civic().huntCargo(city.id) == null
                && deliveries.size() == 1 && deliveries.getFirst().game() == 16,
                "原猎人到城后只交一次猎获");
        advance(level, restored, 40);
        helper.assertTrue(restoredCity.food == 16, "重复推进不得重复入库");
    }

    private static void advance(ServerLevel level, SandboxSim sim, int ticks) {
        for (int i = 0; i < ticks; i++) {
            sim.pollAdvance();
            FoodOrder.tickHunts(level, sim);
        }
    }
}
