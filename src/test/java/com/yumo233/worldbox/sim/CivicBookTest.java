package com.yumo233.worldbox.sim;

import static com.yumo233.worldbox.sim.CivicJob.Kind.FARM;
import static com.yumo233.worldbox.sim.CivicJob.Kind.ORE;
import static com.yumo233.worldbox.sim.CivicJob.Kind.STONE;
import static com.yumo233.worldbox.sim.CivicJob.Kind.WOOD;
import static com.yumo233.worldbox.sim.CivicJob.Stage.BLOCKED;
import static com.yumo233.worldbox.sim.CivicJob.Stage.CANCELLED;
import static com.yumo233.worldbox.sim.CivicJob.Stage.DONE;
import static com.yumo233.worldbox.sim.CivicJob.Stage.OUTBOUND;
import static com.yumo233.worldbox.sim.CivicJob.Stage.RETURNING;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

class CivicBookTest {
    private static final int WORKER = 17;
    private static final int OTHER_WORKER = 19;

    @Test
    void captureKeepsRealCargoWithoutStartingANewHarvestOrCreditingIt() {
        var book = new CivicBook();
        var home = city(1);
        int owner = home.polityId, food = home.food, wood = home.wood;
        var timber = book.post(home, WOOD, CivicArea.near(home), false, false);
        var waiting = book.post(home, STONE, CivicArea.near(home), true, false);
        assertTrue(book.claim(timber, WORKER));
        timber.amount = 2;
        book.putHuntCargo(new CivicFood.HuntCargo(home.id, owner, OTHER_WORKER, 3, false));
        home.polityId = owner + 1;
        book.transferCity(home, owner);
        assertEquals(CANCELLED, waiting.stage);
        assertTrue(timber.stopAfterDelivery);
        assertEquals(RETURNING, timber.stage);
        assertEquals(home.polityId, timber.owner);
        assertEquals(2, book.worker(WORKER).amount);
        assertEquals(home.polityId, book.huntCargo(home.id).owner());
        assertEquals(3, book.huntCargo(home.id).amount());
        assertEquals(wood, home.wood);
        assertEquals(food, home.food);
    }

    @Test
    void competingClaimsInOneServerTickCannotShareAWorkerOrJob() {
        var book = new CivicBook();
        var home = city(1);
        var other = city(2);
        var first = book.post(home, FARM, CivicArea.near(home), true, false);
        var second = book.post(other, WOOD, CivicArea.near(other), false, false);

        assertTrue(book.claim(first, WORKER));
        assertFalse(book.claim(second, WORKER));
        assertFalse(book.claim(first, OTHER_WORKER));
        assertFalse(book.claim(second, 0));
        assertSame(first, book.worker(WORKER));
        assertNull(book.worker(OTHER_WORKER));
        assertEquals(OUTBOUND, first.stage);
        assertEquals(0, second.worker);
        assertEquals(List.of(second), book.available(other.id));
        assertTrue(book.claim(second, OTHER_WORKER));
    }

    @Test
    void huntCargoAndCivicJobsExcludeEachOthersWorkersAcrossCitiesAndReload() {
        var book = new CivicBook();
        var home = city(1);
        var other = city(2);
        var job = book.post(home, FARM, CivicArea.near(home), true, false);
        var cargo = new CivicFood.HuntCargo(other.id, other.polityId, WORKER, 3, false);

        book.putHuntCargo(cargo);
        assertFalse(book.claim(job, WORKER));
        assertEquals(List.of(job), book.available(home.id));

        var restored = new CivicBook();
        restored.restore(book.encode());
        var restoredJob = restored.available(home.id).getFirst();
        assertEquals(cargo, restored.huntCargo(other.id));
        assertFalse(restored.claim(restoredJob, WORKER));

        restored.clearHuntCargo(other.id);
        assertTrue(restored.claim(restoredJob, WORKER));
        assertThrows(IllegalArgumentException.class, () -> restored.putHuntCargo(cargo));
        assertNull(restored.huntCargo(other.id));
        assertSame(restoredJob, restored.worker(WORKER));
    }

    @Test
    void ordersFoodBeforeCommandedAndAutomaticWorkWithFifoTiesAfterRestore() {
        var book = new CivicBook();
        var home = city(1);
        var other = city(2);
        var area = CivicArea.near(home);
        var production = book.post(home, WOOD, area, true, false);
        var command = book.post(home, ORE, area, false, false);
        var urgent = book.post(home, STONE, area, true, true);
        var food = book.post(home, FARM, area, true, false);
        var elsewhere = book.post(other, FARM, CivicArea.near(other), true, false);

        assertEquals(List.of(food, command, urgent, production), book.available(home.id));
        var restored = new CivicBook();
        restored.restore(book.encode());
        assertEquals(List.of(food.id, command.id, urgent.id, production.id),
                restored.available(home.id).stream().map(job -> job.id).toList());
        assertEquals(List.of(elsewhere.id), restored.available(other.id).stream().map(job -> job.id).toList());
    }

    @Test
    void dispatchRotatesPastOldBlockedOrdersWithoutLoweringHarvestPriority() {
        var book = new CivicBook();
        var home = city(1);
        var area = CivicArea.near(home);
        var first = book.post(home, WOOD, area, false, false);
        var second = book.post(home, STONE, area, false, false);
        var third = book.post(home, ORE, area, false, false);
        var fourth = book.post(home, WOOD, area, false, false);
        var farm = book.post(home, FARM, area, true, true);
        farm.preferred = CivicStrategy.Action.HARVEST.name();

        for (var blocked : List.of(first, second, third)) {
            book.markDispatchAttempt(blocked);
            book.retry(blocked, "等待远处工地就绪");
        }
        assertEquals(List.of(farm, fourth), book.available(home.id));
        // 三张旧单在下一次远城轮换前都结束退避，仍把第一次机会留给新单。
        for (var blocked : List.of(first, second, third)) blocked.waitTicks = 0;
        assertEquals(List.of(farm, fourth, first, second, third), book.available(home.id));
    }

    @Test
    void allowsThirtyTwoExtraFieldsAndRejectsTheNextApproval() {
        var book = new CivicBook();
        var home = city(1);
        book.manage(home);
        book.extraFields(home.id, CivicBook.MAX_EXTRA_FIELDS);
        assertEquals(32, book.extraFields(home.id));
        assertThrows(IllegalArgumentException.class, () -> book.extraFields(home.id, 33));
        assertEquals(32, book.extraFields(home.id));
    }

    @Test
    void retryReleasesWorkerAndSearchSiteButKeepsAnExplicitPointReserved() {
        var book = new CivicBook();
        var home = city(1);
        var search = book.post(home, WOOD, CivicArea.near(home), false, false);
        search.locked = true;
        search.x = 34;
        search.z = 45;
        assertTrue(book.claim(search, WORKER));
        search.progress = 12;
        search.lastX = 33.5;
        assertTrue(book.reserved(search.x, search.z));
        assertFalse(book.reserved(search.x, search.z, search.id));

        book.retry(search, "采集点失效");
        assertEquals(BLOCKED, search.stage);
        assertEquals(0, search.worker);
        assertEquals(0, search.progress);
        assertTrue(Double.isNaN(search.lastX));
        assertNull(book.worker(WORKER));
        assertFalse(book.reserved(search.x, search.z));
        assertEquals(SimControl.TRIAL_HOUR_TICKS, search.waitTicks);
        assertTrue(book.available(home.id).isEmpty());

        var point = book.post(home, ORE, new CivicArea("POINT", 38, 48, 38, 48), false, false);
        assertTrue(book.claim(point, WORKER));
        point.locked = true;
        point.x = 38;
        point.z = 48;
        book.retry(point, "原地暂不可达");
        assertTrue(book.reserved(point.x, point.z));
        for (int attempt = 0; attempt < 8; attempt++) book.retry(point, "原地仍不可达");
        assertEquals(SimControl.TRIAL_DAY_TICKS, point.waitTicks);
        assertEquals(480, point.waitTicks);
    }

    @Test
    void returningCargoKeepsItsWorkerAndRecallAcrossRepeatedLoads() {
        var book = new CivicBook();
        var home = city(1);
        var area = new CivicArea("PHOTO", 32, 52, 32, 52);
        var delivery = book.post(home, ORE, area, false, false);
        var next = book.post(home, WOOD, CivicArea.near(home), false, false);
        assertTrue(book.claim(delivery, WORKER));
        delivery.x = area.x0();
        delivery.z = area.z0();
        delivery.locked = true;
        delivery.amount = 3;
        delivery.item = "IRON";
        delivery.stopAfterDelivery = true;
        book.change(delivery, RETURNING, "收工后返仓");
        assertFalse(book.reserved(delivery.x, delivery.z));
        assertThrows(IllegalStateException.class, () -> book.retry(delivery, "重新开采"));
        assertSame(delivery, book.worker(WORKER));

        byte[] save = book.encode();
        var restored = new CivicBook();
        restored.restore(save);
        restored.restore(save);
        var returning = restored.worker(WORKER);
        assertEquals(delivery.id, returning.id);
        assertEquals(RETURNING, returning.stage);
        assertTrue(returning.hasCargo());
        assertEquals(3, returning.amount);
        assertEquals("IRON", returning.item);
        assertTrue(returning.stopAfterDelivery);
        assertEquals(area, returning.area);
        assertFalse(restored.reserved(returning.x, returning.z));
        assertEquals(List.of(delivery.id, next.id), restored.jobs().stream().map(job -> job.id).toList());
        assertEquals(List.of(next.id), restored.available(home.id).stream().map(job -> job.id).toList());
        assertFalse(restored.claim(restored.available(home.id).getFirst(), WORKER));
    }

    @Test
    void cancellingAnEmptyJobIsIdempotentAndDoesNotReappearAfterRestore() {
        var book = new CivicBook();
        var home = city(1);
        var point = new CivicArea("POINT", 40, 50, 40, 50);
        var cancelled = book.post(home, WOOD, point, false, false);
        assertTrue(book.claim(cancelled, WORKER));
        cancelled.locked = true;
        cancelled.x = point.x0();
        cancelled.z = point.z0();
        assertTrue(book.reserved(cancelled.x, cancelled.z));
        book.close(cancelled, false, "玩家撤回");
        int revision = cancelled.revision;
        book.close(cancelled, false, "重复撤回");

        assertEquals(CANCELLED, cancelled.stage);
        assertEquals(revision, cancelled.revision);
        assertEquals("玩家撤回", cancelled.reason);
        assertNull(book.worker(WORKER));
        assertFalse(book.reserved(cancelled.x, cancelled.z));
        assertFalse(book.claim(cancelled, WORKER));
        assertTrue(book.available(home.id).isEmpty());

        var restored = new CivicBook();
        restored.restore(book.encode());
        assertTrue(restored.available(home.id).isEmpty());
        var replacement = restored.post(home, WOOD, point, false, false);
        assertTrue(replacement.id > cancelled.id);
        assertTrue(restored.claim(replacement, WORKER));
    }

    @Test
    void completingTwiceDoesNotReleaseTheWorkersNextJob() {
        var book = new CivicBook();
        var home = city(1);
        var area = CivicArea.near(home);
        var first = book.post(home, FARM, area, true, false);
        var next = book.post(home, WOOD, area, true, false);
        assertTrue(book.claim(first, WORKER));
        book.change(first, RETURNING, "返仓");
        book.close(first, true, "已交付");
        int revision = first.revision;
        assertTrue(book.claim(next, WORKER));

        book.close(first, true, "重复交付");
        assertEquals(DONE, first.stage);
        assertEquals(revision, first.revision);
        assertEquals("已交付", first.reason);
        assertSame(next, book.worker(WORKER));
        assertTrue(book.available(home.id).isEmpty());
    }

    @Test
    void managingTheSameTownAgainKeepsItsCurrentDayProtectionAfterRestore() {
        var book = new CivicBook();
        var home = city(1);
        var town = book.manage(home);
        assertEquals(-1L, town.lastDay);
        town.lastDay = 9L;
        town.conserve = true;
        book.post(home, FARM, CivicArea.near(home), true, false);
        assertSame(town, book.manage(home));

        var restored = new CivicBook();
        restored.restore(book.encode());
        var sameDayTown = restored.manage(home);
        assertSame(sameDayTown, restored.town(home.id));
        assertEquals(9L, sameDayTown.lastDay);
        assertTrue(sameDayTown.conserve);
    }

    private static City city(int id) {
        return new City(id, 1, 32, 48, "测试城", 10, 30, 50, 0, 0L);
    }
}
