package com.yumo233.worldbox.entity;

import java.util.LinkedHashMap;

import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicStrategy.Action;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.block.state.BlockState;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine_works")
@PrefixGameTestTemplate(false)
public final class HuntFollowUpGameTest {
    @GameTest(template = "empty", batch = "hunt_follow_up", timeoutTicks = 80)
    public static void hunt_follow_up_requires_full_delivery_and_survives_reload(GameTestHelper helper) {
        var level = SandboxLevels.level(helper.getLevel().getServer());
        var origin = new BlockPos(258, 155, 284);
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
                checkDelivery(helper, level, origin);
            } finally {
                floor.forEach(level::setBlockAndUpdate);
                if (forced) level.setChunkForced(chunkX, chunkZ, false);
            }
            helper.succeed();
        });
    }

    private static void checkDelivery(GameTestHelper helper, ServerLevel level, BlockPos origin) {
        var original = new SandboxSim(56L, 512);
        original.setTrialFrontier(true);
        original.setSpeed(1);
        int owner = original.foundPolity("猎场王国", 0xff4488ff);
        var originalCity = original.city(original.foundCityForce(owner, origin.getX(), origin.getZ(), 20, "试验猎场"));
        var adults = original.residentsOf(originalCity.id).stream()
                .filter(r -> !r.childAt(original.day()) && r.job != ResidentJob.CHILD && r.duty == ResidentDuty.CITIZEN)
                .toList();
        for (var adult : adults) {
            original.nearby().moveUnobservedResident(originalCity, adult, origin.getX() + 1.5, origin.getY(), origin.getZ() + 0.5,
                    ResidentActivity.RESTING);
        }
        originalCity.food = 0;
        original.addCreature(CreatureSpecies.SHEEP, origin.getX() + 10.5, origin.getZ() + 0.5);
        helper.assertTrue(!HuntFollowUp.start(level, original, originalCity, "harvest", true).accepted()
                && !FoodOrder.hunting(original, originalCity), "只等已出发猎人时不能另派");
        var newOrder = new SandboxSim(56L, 512);
        newOrder.restoreState(original.currentState());
        newOrder.setSpeed(1);
        var newOrderCity = newOrder.city(originalCity.id);
        helper.assertTrue(HuntFollowUp.start(level, newOrder, newOrderCity, "farm").accepted()
                && FoodOrder.activeHunt(newOrderCity) != null && newOrder.civic().sites.waiting(newOrderCity.id).prey > 0,
                "明确先派猎的安排应记录新猎单");
        var dispatch = FoodOrder.hunt(level, original, originalCity, false);
        helper.assertTrue(HuntFollowUp.start(level, original, originalCity, "harvest", true).accepted(), "应绑定同城已出发的猎人");
        var waiting = original.civic().sites.waiting(originalCity.id);
        helper.assertTrue(waiting != null && waiting.worker == dispatch.worker() && waiting.prey > 0 && waiting.deadline > 0
                && FoodOrder.busyHunter(original, waiting.worker), "等待应记录原猎人、猎物和截止时间");

        var sim = new SandboxSim(56L, 512);
        sim.restoreState(original.currentState());
        sim.setSpeed(1);
        var city = sim.city(originalCity.id);
        helper.assertTrue(!FoodOrder.huntingOrder(city), "读档后的城尚未重建运行中的追猎");
        advance(level, sim);
        HuntFollowUp.tick(level, sim);
        var active = FoodOrder.activeHunt(city);
        helper.assertTrue(active != null && active.worker() == waiting.worker && active.prey() == waiting.prey
                && active.deadline() == waiting.deadline && sim.civic().jobs().isEmpty(), "取货前读档应恢复原猎人和原猎物的原截止时间");
        helper.assertTrue(HuntFollowUp.start(level, sim, city, "harvest", true).accepted()
                && active.equals(FoodOrder.activeHunt(city)), "重提等待必须沿用读档恢复的猎单");
        checkExpired(helper, level, original, originalCity.id);
        checkPreyLost(helper, level, origin, original, originalCity.id, waiting.prey);
        for (int i = 0; i < 160 && sim.civic().huntCargo(city.id) == null; i++) {
            advance(level, sim);
            HuntFollowUp.tick(level, sim);
        }
        var cargo = sim.civic().huntCargo(city.id);
        helper.assertTrue(cargo != null && cargo.worker() == waiting.worker && city.food == 0
                && sim.civic().jobs().isEmpty(), "取得猎获途中不能派农务");
        checkInterrupted(helper, level, sim, city.id, cargo.worker());

        var restored = new SandboxSim(56L, 512);
        restored.restoreState(sim.currentState());
        restored.setSpeed(1);
        var restoredCity = restored.city(city.id);
        restoredCity.food = restoredCity.population * SimRules.FOOD_STORE_MAX_DAYS - 1;
        for (int i = 0; i < 80; i++) {
            advance(level, restored);
            HuntFollowUp.tick(level, restored);
        }
        var remainder = restored.civic().huntCargo(city.id);
        helper.assertTrue(remainder != null && remainder.amount() == cargo.amount() - 1
                && restored.civic().jobs().isEmpty() && !restored.civic().sites.waiting(city.id).delivered,
                "仓位只够一份时，须等原猎人交清后再派农务");

        restoredCity.food = 0;
        for (int i = 0; i < 30 && restored.civic().huntCargo(city.id) != null; i++) advance(level, restored);
        helper.assertTrue(restored.civic().huntCargo(city.id) == null
                && restored.civic().sites.waiting(city.id).delivered && restored.civic().jobs().isEmpty(),
                "全数交粮应形成已交付凭据");
        var afterDelivery = new SandboxSim(56L, 512);
        afterDelivery.restoreState(restored.currentState());
        afterDelivery.setSpeed(1);
        HuntFollowUp.tick(level, afterDelivery);
        HuntFollowUp.tick(level, afterDelivery);
        var jobs = afterDelivery.civic().jobs();
        helper.assertTrue(jobs.size() == 1 && jobs.iterator().next().kind == CivicJob.Kind.FARM
                && Action.HARVEST.name().equals(jobs.iterator().next().preferred)
                && afterDelivery.civic().sites.waiting(city.id) == null, "已交粮的存档只会登记一次收割");
    }

    private static void checkInterrupted(GameTestHelper helper, ServerLevel level, SandboxSim sim, int cityId, int worker) {
        var recalled = new SandboxSim(56L, 512);
        recalled.restoreState(sim.currentState());
        recalled.setSpeed(1);
        FoodOrder.recall(recalled, recalled.city(cityId));
        helper.assertTrue(recalled.civic().sites.waiting(cityId) == null && recalled.civic().huntCargo(cityId).recalled(),
                "召回应撤下后续农务，猎人仍须归还已取得的猎获");

        var failed = new SandboxSim(56L, 512);
        failed.restoreState(sim.currentState());
        failed.setSpeed(1);
        failed.removeResident(worker);
        advance(level, failed);
        HuntFollowUp.tick(level, failed);
        helper.assertTrue(failed.civic().sites.waiting(cityId) == null && failed.civic().jobs().isEmpty()
                && failed.city(cityId).food == 0, "原猎人死亡时应撤下后续农务，未交粮也不能入库");
    }

    private static void advance(ServerLevel level, SandboxSim sim) {
        sim.pollAdvance();
        FoodOrder.tickHunts(level, sim);
    }

    private static void checkExpired(GameTestHelper helper, ServerLevel level, SandboxSim original, int cityId) {
        var expired = new SandboxSim(56L, 512);
        expired.restoreState(original.currentState());
        expired.setSpeed(1);
        expired.civic().sites.waiting(cityId).deadline = 1;
        advance(level, expired);
        HuntFollowUp.tick(level, expired);
        helper.assertTrue(expired.civic().sites.waiting(cityId) == null && expired.civic().jobs().isEmpty()
                && !FoodOrder.huntingOrder(expired.city(cityId)), "过期的存档不能续期或重派猎人");
    }

    private static void checkPreyLost(GameTestHelper helper, ServerLevel level, BlockPos origin, SandboxSim original,
                                      int cityId, int prey) {
        var lost = new SandboxSim(56L, 512);
        lost.restoreState(original.currentState());
        lost.setSpeed(1);
        lost.removeCreature(prey, "gametest");
        lost.addCreature(CreatureSpecies.SHEEP, origin.getX() + 9.5, origin.getZ() + 0.5);
        advance(level, lost);
        HuntFollowUp.tick(level, lost);
        helper.assertTrue(lost.civic().sites.waiting(cityId) == null && lost.civic().jobs().isEmpty()
                && !FoodOrder.huntingOrder(lost.city(cityId)), "读档后原猎物已消失时不能换猎物");
    }
}
