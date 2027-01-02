package com.yumo233.worldbox.entity;

import com.yumo233.worldbox.sandbox.SandboxLevels;
import com.yumo233.worldbox.sandbox.SandboxParams;
import com.yumo233.worldbox.sim.CivicFood.HuntCargo;
import com.yumo233.worldbox.sim.CivicJob;
import com.yumo233.worldbox.sim.CivicStrategy.Action;
import com.yumo233.worldbox.sim.City;
import com.yumo233.worldbox.sim.CreatureSpecies;
import com.yumo233.worldbox.sim.HuntPursuit;
import com.yumo233.worldbox.sim.ResidentActivity;
import com.yumo233.worldbox.sim.ResidentDuty;
import com.yumo233.worldbox.sim.ResidentJob;
import com.yumo233.worldbox.sim.SimRules;
import com.yumo233.worldbox.sim.SimHost;
import com.yumo233.worldbox.sim.internal.SandboxSim;

import net.minecraft.core.BlockPos;
import net.minecraft.gametest.framework.GameTest;
import net.minecraft.gametest.framework.GameTestHelper;
import net.minecraft.server.level.ServerLevel;
import net.minecraft.world.level.block.Blocks;
import net.minecraft.world.level.levelgen.Heightmap;
import net.neoforged.neoforge.gametest.GameTestHolder;
import net.neoforged.neoforge.gametest.PrefixGameTestTemplate;

@GameTestHolder("trial_mine_works")
@PrefixGameTestTemplate(false)
public final class HuntFollowUpGameTest {
    private static final int SIZE = 512;
    private static final long SEED = 56L;

    @GameTest(template = "empty", batch = "hunt_follow_up", timeoutTicks = 80)
    public static void hunt_follow_up_requires_full_delivery_and_survives_reload(GameTestHelper helper) {
        var server = helper.getLevel().getServer();
        var previous = SandboxParams.get();
        long previousSeed = SandboxLevels.builtSeed(server);
        Runnable cleanup = () -> {
            SimHost.reset(server);
            SandboxParams.set(previous);
            var restored = SandboxLevels.rebuild(server, previousSeed);
            helper.assertTrue(restored.ok(), restored.message());
        };
        boolean scheduled = false;
        try {
            SandboxParams.set(new SandboxParams(SIZE));
            var rebuilt = SandboxLevels.rebuild(server, SEED);
            helper.assertTrue(rebuilt.ok(), rebuilt.message());
            var level = SandboxLevels.level(server);
            var origin = new BlockPos(SIZE / 2 + 2, 155, SIZE / 2 + 28);
            int chunkX = origin.getX() >> 4;
            int chunkZ = origin.getZ() >> 4;
            level.setChunkForced(chunkX, chunkZ, true);
            level.getChunk(chunkX, chunkZ);
            helper.runAfterDelay(8, () -> {
                try {
                    prepareGround(level, origin);
                    checkDelivery(helper, level, origin);
                } finally {
                    cleanup.run();
                }
                helper.succeed();
            });
            scheduled = true;
        } finally {
            if (!scheduled) cleanup.run();
        }
    }

    private static void prepareGround(ServerLevel level, BlockPos origin) {
        // 读档仅恢复携货人的精确位置，追猎阶段的居民在城周围最多 12 格处重新落脚。
        for (int x = origin.getX() - 12; x <= origin.getX() + 12; x++) {
            for (int z = origin.getZ() - 12; z <= origin.getZ() + 12; z++) {
                prepareColumn(level, origin.getY(), x, z);
            }
        }
    }

    private static void prepareColumn(ServerLevel level, int feetY, int x, int z) {
        int top = level.getHeight(Heightmap.Types.WORLD_SURFACE, x, z);
        level.setBlockAndUpdate(new BlockPos(x, feetY - 1, z), Blocks.STONE.defaultBlockState());
        for (int y = top - 1; y >= feetY; y--) {
            level.setBlockAndUpdate(new BlockPos(x, y, z), Blocks.AIR.defaultBlockState());
        }
    }

    private static void checkDelivery(GameTestHelper helper, ServerLevel level, BlockPos origin) {
        var original = new SandboxSim(SEED, SIZE);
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
        var prey = original.addCreature(CreatureSpecies.SHEEP, origin.getX() + 10.5, origin.getZ() + 0.5);
        var noHunt = HuntFollowUp.start(level, original, originalCity, "harvest", true);
        helper.assertTrue(!noHunt.accepted() && noHunt.message().contains("未另行派人")
                && !FoodOrder.hunting(original, originalCity) && original.civic().sites.waiting(originalCity.id) == null
                && original.civic().jobs().isEmpty() && original.creatureById(prey.id) == prey,
                "只等已出发猎人时，即使有猎物也不能另派猎人或登记农务");
        var newOrder = new SandboxSim(SEED, SIZE);
        newOrder.restoreState(original.currentState());
        newOrder.setSpeed(1);
        var newOrderCity = newOrder.city(originalCity.id);
        var accepted = HuntFollowUp.start(level, newOrder, newOrderCity, "farm");
        var terrain = new HuntTerrain(level, newOrder, newOrderCity);
        helper.assertTrue(accepted.accepted()
                && FoodOrder.activeHunt(newOrderCity) != null && newOrder.civic().sites.waiting(newOrderCity.id).prey > 0,
                "明确先派猎的安排应记录新猎单。" + accepted.message() + "，成年居民 " + adults.size()
                        + "，猎物 " + (newOrder.creatureById(prey.id) != null) + "，猎路 "
                        + terrain.feet(originalCity.x + 1, originalCity.z) + " → " + terrain.feet(originalCity.x + 10, originalCity.z)
                        + "，本局实物粮 " + newOrder.usesPhysicalFood());
        var dispatch = FoodOrder.hunt(level, original, originalCity, false);
        var existing = FoodOrder.activeHunt(originalCity);
        var chained = HuntFollowUp.start(level, original, originalCity, "harvest", false);
        helper.assertTrue(chained.accepted() && chained.message().contains("已绑定")
                && existing != null && existing.equals(FoodOrder.activeHunt(originalCity))
                && original.civic().sites.waiting(originalCity.id).worker == dispatch.worker()
                && original.civic().jobs().isEmpty(), "已有猎队时应沿用原猎人，交仓前不能派农务。" + chained.message());
        helper.assertTrue(HuntFollowUp.start(level, original, originalCity, "harvest", true).accepted(), "应绑定同城已出发的猎人");
        var waiting = original.civic().sites.waiting(originalCity.id);
        helper.assertTrue(waiting != null && waiting.worker == dispatch.worker() && waiting.prey > 0 && waiting.deadline > 0
                && FoodOrder.busyHunter(original, waiting.worker), "等待应记录原猎人、猎物和截止时间");

        var sim = new SandboxSim(SEED, SIZE);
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
                && cargo.returnDeadline() > HuntReturn.returnClock(level, sim) && !cargo.reachedDepot() && cargo.delivered() == 0
                && sim.civic().jobs().isEmpty(), "取得猎获途中不能派农务");
        var returning = new SandboxSim(SEED, SIZE);
        returning.restoreState(sim.currentState());
        returning.civic().sites.clearWait(city.id);
        var attached = HuntFollowUp.start(level, returning, returning.city(city.id), "farm", false);
        helper.assertTrue(attached.accepted() && attached.message().contains("返程")
                && returning.civic().sites.waiting(city.id).worker == cargo.worker()
                && returning.civic().jobs().isEmpty(), "同城猎人已带猎获返程时，应等原猎人交清再播种。");
        var sowing = new SandboxSim(SEED, SIZE);
        sowing.restoreState(returning.currentState());
        sowing.setSpeed(1);
        for (int i = 0; i < 160 && sowing.civic().huntCargo(city.id) != null; i++) {
            helper.assertTrue(sowing.civic().jobs().isEmpty(), "返程期间不能提前播种");
            advance(level, sowing);
            HuntFollowUp.tick(level, sowing);
        }
        HuntFollowUp.tick(level, sowing);
        helper.assertTrue(sowing.civic().huntCargo(city.id) == null && sowing.city(city.id).food == cargo.amount()
                && sowing.civic().sites.waiting(city.id) == null && sowing.civic().jobs().size() == 1,
                "读档后原猎人交清应只登记一张农务");
        var sow = sowing.civic().jobs().iterator().next();
        helper.assertTrue(sow.kind == CivicJob.Kind.FARM && Action.SOW.name().equals(sow.preferred)
                && sow.cityId == city.id && !sow.automatic && sowing.civic().town(city.id).huntFollowUp.contains("播种工单已登记"),
                "播种单必须由本次交清触发，并能在工单中查到");
        checkInterrupted(helper, level, sim, city.id, cargo.worker());
        checkExpiredReturn(helper, level, sim, cargo);
        checkVisibleRecallAtFullDepot(helper, level, sim, cargo);

        var restored = new SandboxSim(SEED, SIZE);
        restored.restoreState(sim.currentState());
        restored.setSpeed(1);
        var restoredCity = restored.city(city.id);
        int capacity = restoredCity.population * SimRules.FOOD_STORE_MAX_DAYS;
        restoredCity.food = capacity;
        for (int i = 0; i < 80; i++) {
            advance(level, restored);
            HuntFollowUp.tick(level, restored);
        }
        var arrived = restored.civic().huntCargo(city.id);
        helper.assertTrue(arrived != null && arrived.amount() == cargo.amount() && arrived.delivered() == 0
                && arrived.reachedDepot() && arrived.returnDeadline() == cargo.returnDeadline(),
                "仓满时到达交粮点也要留下到仓凭据和原期限");
        var recalledFar = new SandboxSim(SEED, SIZE);
        recalledFar.restoreState(restored.currentState());
        recalledFar.setSpeed(1);
        var recalledFarCity = recalledFar.city(city.id);
        helper.assertTrue(recalledFar.nearby().residentEntityId(cargo.worker()) == 0, "远景交粮由名册中的原猎人推进");
        checkRecallAtFullDepot(helper, level, recalledFar, recalledFarCity, () -> advance(level, recalledFar));
        restoredCity.food = capacity - 1;
        for (int i = 0; i < 30 && restored.civic().huntCargo(city.id).delivered() == 0; i++) advance(level, restored);
        var remainder = restored.civic().huntCargo(city.id);
        helper.assertTrue(remainder != null && remainder.amount() == cargo.amount() - 1 && remainder.delivered() == 1
                && restored.civic().jobs().isEmpty() && !restored.civic().sites.waiting(city.id).delivered,
                "仓位只够一份时，须等原猎人交清后再派农务");

        var afterPartial = new SandboxSim(SEED, SIZE);
        afterPartial.restoreState(restored.currentState());
        afterPartial.setSpeed(1);
        var partialCity = afterPartial.city(city.id);
        var partial = afterPartial.civic().huntCargo(city.id);
        String report = FoodOrder.report(afterPartial, partialCity);
        helper.assertTrue(remainder.equals(partial) && report.contains("已到交粮点") && report.contains("已入库 1 份"),
                "部分交粮读档后应直接报出在仓状态和已交数量");
        afterPartial.civic().putHuntCargo(withReturnDeadline(partial, HuntReturn.returnClock(level, afterPartial)));
        partialCity.food = 0;
        for (int i = 0; i < 30 && afterPartial.civic().huntCargo(city.id) != null; i++) advance(level, afterPartial);
        helper.assertTrue(afterPartial.civic().huntCargo(city.id) == null && partialCity.food == partial.amount()
                && FoodOrder.report(afterPartial, partialCity).contains("实际入库 " + cargo.amount() + " 份")
                && afterPartial.civic().sites.waiting(city.id).delivered && afterPartial.civic().jobs().isEmpty(),
                "全数交粮应形成已交付凭据");
        var afterDelivery = new SandboxSim(SEED, SIZE);
        afterDelivery.restoreState(afterPartial.currentState());
        afterDelivery.setSpeed(1);
        HuntFollowUp.tick(level, afterDelivery);
        var jobs = afterDelivery.civic().jobs();
        helper.assertTrue(jobs.size() == 1, "读取已交清的存档后首次推进即登记一张农务");
        var harvest = jobs.iterator().next();
        helper.assertTrue(harvest.kind == CivicJob.Kind.FARM && harvest.cityId == city.id
                && Action.HARVEST.name().equals(harvest.preferred)
                && afterDelivery.civic().sites.waiting(city.id) == null, "原等待凭据应兑现为同城收割工单");
        HuntFollowUp.tick(level, afterDelivery);
        jobs = afterDelivery.civic().jobs();
        helper.assertTrue(jobs.size() == 1 && jobs.iterator().next().id == harvest.id, "第二次推进仍只有原收割工单");
    }

    private static void checkVisibleRecallAtFullDepot(GameTestHelper helper, ServerLevel level, SandboxSim source, HuntCargo cargo) {
        var sim = new SandboxSim(SEED, SIZE);
        sim.restoreState(source.currentState());
        sim.setSpeed(1);
        var city = sim.city(cargo.cityId());
        city.food = city.population * SimRules.FOOD_STORE_MAX_DAYS;
        var resident = sim.resident(cargo.worker());
        var hunter = new HumanResident(ResidentEntityTypes.HUMAN_RESIDENT.get(), level);
        hunter.setCityId(city.id);
        hunter.setResidentId(resident.id);
        hunter.bindPosition(resident, () -> true, () -> {});
        hunter.setPos(cargo.lastX(), cargo.lastY(), cargo.lastZ());
        var depot = HuntReturn.dropPoint(level, city, hunter);
        helper.assertTrue(depot != null, "近景猎人须有可站立的交粮点");
        hunter.setPos(depot.getX() + 0.5, depot.getY(), depot.getZ() + 0.5);
        hunter.setOnGround(true);
        try {
            helper.assertTrue(level.addFreshEntity(hunter) && sim.nearby().trackResident(resident, city, hunter.getId(),
                    hunter.getX(), hunter.getY(), hunter.getZ(), hunter.getYRot()), "近景交粮须由原猎人实体推进");
            helper.assertTrue(FoodOrder.advanceCargo(level, sim, hunter, true), "近景猎人应尝试在满仓时交粮");
            checkRecallAtFullDepot(helper, level, sim, city, () -> {
                advance(level, sim);
                FoodOrder.advanceCargo(level, sim, hunter, true);
            });
        } finally {
            hunter.discard();
        }
    }

    private static void checkRecallAtFullDepot(GameTestHelper helper, ServerLevel level, SandboxSim sim, City city,
                                               Runnable advanceReturn) {
        var arrived = sim.civic().huntCargo(city.id);
        int capacity = city.population * SimRules.FOOD_STORE_MAX_DAYS;
        helper.assertTrue(arrived != null && arrived.reachedDepot() && arrived.delivered() == 0 && city.food == capacity
                && sim.civic().sites.waiting(city.id) != null && sim.currentState().deliveries.isEmpty(),
                "召回前原猎人须在满仓的交粮点持有未交猎获和后续安排");
        String receipt = FoodOrder.recall(sim, city);
        var recalled = sim.civic().huntCargo(city.id);
        helper.assertTrue(receipt.contains("已到交粮点") && receipt.contains("后续农务已撤下")
                && recalled != null && recalled.worker() == arrived.worker() && recalled.recalled() && recalled.reachedDepot()
                && recalled.amount() == arrived.amount() && recalled.delivered() == 0
                && recalled.returnDeadline() == arrived.returnDeadline() && sim.civic().sites.waiting(city.id) == null,
                "满仓召回应撤下农务并保留原猎人待交的全部猎获");
        helper.assertTrue(!HuntFollowUp.start(level, sim, city, "harvest", true).accepted(), "已召回的猎人不能再绑定后续农务");
        for (int i = 0; i < 24; i++) advanceReturn.run();
        helper.assertTrue(recalled.equals(sim.civic().huntCargo(city.id)) && city.food == capacity
                && sim.currentState().deliveries.isEmpty(), "满仓期间重试交粮仍应保留全部猎获");
        city.food = 0;
        for (int i = 0; i < 40 && sim.civic().huntCargo(city.id) != null; i++) advanceReturn.run();
        HuntFollowUp.tick(level, sim);
        HuntFollowUp.tick(level, sim);
        var deliveries = sim.currentState().deliveries;
        helper.assertTrue(sim.civic().huntCargo(city.id) == null && city.food == arrived.amount()
                && deliveries.size() == 1 && deliveries.getFirst().game() == arrived.amount()
                && sim.civic().sites.waiting(city.id) == null && sim.civic().jobs().isEmpty(),
                "仓位腾出后猎获仍应全数入库，已撤下的农务不得恢复");
    }

    private static void checkInterrupted(GameTestHelper helper, ServerLevel level, SandboxSim sim, int cityId, int worker) {
        var recalled = new SandboxSim(SEED, SIZE);
        recalled.restoreState(sim.currentState());
        recalled.setSpeed(1);
        String receipt = FoodOrder.recall(recalled, recalled.city(cityId));
        helper.assertTrue(receipt.contains("后续农务已撤下") && recalled.civic().sites.waiting(cityId) == null
                && recalled.civic().huntCargo(cityId).recalled(),
                "召回应撤下后续农务，猎人仍须归还已取得的猎获");

        var failed = new SandboxSim(SEED, SIZE);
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

    private static void checkExpiredReturn(GameTestHelper helper, ServerLevel level, SandboxSim sim, HuntCargo cargo) {
        var nearDeadline = new SandboxSim(SEED, SIZE);
        nearDeadline.restoreState(sim.currentState());
        long deadline = HuntReturn.returnClock(level, nearDeadline) + 1;
        nearDeadline.civic().putHuntCargo(withReturnDeadline(cargo, deadline));
        var expired = new SandboxSim(SEED, SIZE);
        expired.restoreState(nearDeadline.currentState());
        expired.setSpeed(1);
        advance(level, expired);
        HuntFollowUp.tick(level, expired);
        helper.assertTrue(expired.civic().huntCargo(cargo.cityId()) == null
                && expired.civic().sites.waiting(cargo.cityId()) == null && expired.civic().jobs().isEmpty()
                && expired.city(cargo.cityId()).food == 0, "取货后读档不得重置回仓期限");
        helper.assertTrue(expired.civic().town(cargo.cityId()).huntFollowUp.contains("未能按时抵达"),
                "回仓失败后应保留未登记农务的原因");
    }

    private static HuntCargo withReturnDeadline(HuntCargo cargo, long deadline) {
        return new HuntCargo(cargo.cityId(), cargo.owner(), cargo.worker(), cargo.amount(), cargo.recalled(),
                cargo.lastX(), cargo.lastY(), cargo.lastZ(), deadline, cargo.reachedDepot(), cargo.delivered());
    }

    private static void checkExpired(GameTestHelper helper, ServerLevel level, SandboxSim original, int cityId) {
        var fixture = new SandboxSim(SEED, SIZE);
        fixture.restoreState(original.currentState());
        long deadline = HuntReturn.returnClock(level, fixture) + 1;
        fixture.civic().sites.waiting(cityId).deadline = deadline;
        var pursuit = fixture.civic().huntPursuit(cityId);
        helper.assertTrue(pursuit != null, "派猎存档应同时记录追猎凭据");
        fixture.civic().putHuntPursuit(new HuntPursuit(cityId, pursuit.owner(), pursuit.worker(), pursuit.prey(),
                deadline, pursuit.ordered(), pursuit.recalled(), pursuit.fixedPrey(), pursuit.lastX(),
                pursuit.lastY(), pursuit.lastZ()));
        assertExpiredHunt(helper, level, fixture, cityId);
        // 旧存档只记录猎后等待，恢复时也不能补派已过期的猎单。
        fixture.civic().clearHuntPursuit(cityId);
        assertExpiredHunt(helper, level, fixture, cityId);
    }

    private static void assertExpiredHunt(GameTestHelper helper, ServerLevel level, SandboxSim fixture, int cityId) {
        var expired = new SandboxSim(SEED, SIZE);
        expired.restoreState(fixture.currentState());
        expired.setSpeed(1);
        advance(level, expired);
        HuntFollowUp.tick(level, expired);
        helper.assertTrue(expired.civic().sites.waiting(cityId) == null && expired.civic().jobs().isEmpty()
                && expired.civic().huntPursuit(cityId) == null && expired.civic().huntCargo(cityId) == null
                && !FoodOrder.huntingOrder(expired.city(cityId)), "过期的存档不能续期或重派猎人");
    }

    private static void checkPreyLost(GameTestHelper helper, ServerLevel level, BlockPos origin, SandboxSim original,
                                      int cityId, int prey) {
        var lost = new SandboxSim(SEED, SIZE);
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
