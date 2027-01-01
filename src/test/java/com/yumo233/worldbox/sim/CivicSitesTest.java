package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class CivicSitesTest {
    @Test
    void roundTripsPaidMineLinkedJobAndDeliveredHuntWait() {
        var book = new CivicBook();
        var city = city(1);
        var area = new CivicArea("POINT", -20, 14, -20, 14);
        var job = book.post(city, CivicJob.Kind.ORE, area, false, false);
        var mine = book.sites.addMine(city.id, city.polityId, -20, 14, -15, -2, 15, 3);
        mine.paid = true;
        mine.progress = 36;
        mine.complete = true;
        mine.jobId = job.id;
        mine.issue = "等矿脉露头恢复";
        var building = book.sites.addMine(2, 1, 80, 30, 82, 64, 33, 2);
        building.paid = true;
        building.progress = 12;
        book.sites.waitFor(city.id, city.polityId, 7, "harvest");
        book.sites.markDelivered(city.id, city.polityId + 1, 7);
        book.sites.markDelivered(city.id, city.polityId, 8);
        assertFalse(book.sites.waiting(city.id).delivered);
        book.sites.markDelivered(city.id, city.polityId, 7);
        book.sites.waitFor(city.id, city.polityId, 7, "harvest");

        byte[] bytes = book.encode();
        var sites = book.sites;
        book.restore(bytes);
        assertSame(sites, book.sites);
        var records = sites.mines().iterator();
        var saved = records.next();
        assertEquals(List.of(mine.id, city.id, city.polityId, -20, 14, -15, -2, 15, 3, 36, job.id),
                List.of(saved.id, saved.cityId, saved.owner, saved.x, saved.z, saved.baseX, saved.baseY,
                        saved.baseZ, saved.turn, saved.progress, saved.jobId));
        assertTrue(saved.paid && saved.complete);
        assertFalse(saved.stopped);
        assertEquals(mine.issue, saved.issue);
        var resumed = records.next();
        assertTrue(resumed.paid);
        assertFalse(resumed.complete);
        assertEquals(12, resumed.progress);
        assertEquals(0, resumed.jobId);
        var waiting = sites.waiting(city.id);
        assertEquals(List.of(city.id, city.polityId, 7, "harvest"),
                List.of(waiting.cityId, waiting.owner, waiting.worker, waiting.action));
        assertTrue(waiting.delivered);
        assertArrayEquals(bytes, book.encode());
        book.restore(new byte[0]);
        assertTrue(sites.mines().isEmpty());
        assertNull(sites.waiting(city.id));
    }

    @Test
    void ownershipAndRelocationStopOldWorksAndKeepExistingCargoSemantics() {
        var book = new CivicBook();
        var city = city(1);
        int oldOwner = city.polityId;
        var mine = book.sites.addMine(city.id, oldOwner, 12, 14, 17, 62, 15, 0);
        mine.paid = true;
        mine.progress = 36;
        mine.complete = true;
        var loaded = book.post(city, CivicJob.Kind.ORE, new CivicArea("POINT", 12, 14, 12, 14), false, false);
        mine.jobId = loaded.id;
        assertTrue(book.claim(loaded, 8));
        loaded.amount = 2;
        book.putHuntCargo(new CivicFood.HuntCargo(city.id, oldOwner, 7, 4, false,
                13.5, 63, 15.5, 900L, true, 2));
        book.sites.waitFor(city.id, oldOwner, 7, "farm");

        assertThrows(IllegalStateException.class, () -> book.leaveWorksites(city.id));
        assertFalse(mine.stopped);
        city.polityId++;
        book.transferCity(city, oldOwner);
        assertNull(book.sites.waiting(city.id));
        assertTrue(mine.stopped && mine.paid && mine.complete);
        assertEquals(oldOwner, mine.owner);
        assertEquals(36, mine.progress);
        assertEquals(city.polityId, loaded.owner);
        assertEquals(2, loaded.amount);
        assertTrue(loaded.stopAfterDelivery);
        assertEquals(CivicJob.Stage.RETURNING, loaded.stage);
        var recalled = new CivicFood.HuntCargo(city.id, city.polityId, 7, 4, true,
                13.5, 63, 15.5, 900L, true, 2);
        assertEquals(recalled, book.huntCargo(city.id));
        assertThrows(IllegalArgumentException.class,
                () -> book.sites.addMine(2, city.polityId, 12, 14, 19, 60, 15, 1));
        var restored = new CivicBook();
        restored.restore(book.encode());
        assertTrue(restored.sites.mines().iterator().next().stopped);
        assertEquals(recalled, restored.huntCargo(city.id));

        var other = city(2);
        var abandoned = book.sites.addMine(other.id, other.polityId, 30, 31, 35, 63, 32, 1);
        book.sites.waitFor(other.id, other.polityId, 9, "farm");
        book.sites.markDelivered(other.id, other.polityId, 9);
        book.leaveWorksites(other.id);
        assertNull(book.sites.waiting(other.id));
        assertTrue(abandoned.stopped);
        var retired = book.sites.addMine(3, oldOwner, 40, 41, 45, 63, 42, 2);
        book.sites.waitFor(3, oldOwner, 10, "harvest");
        book.retireCity(3, "原城已撤回。");
        assertTrue(retired.stopped);
        assertEquals("原城已撤回。", retired.issue);
        assertNull(book.sites.waiting(3));
    }

    @Test
    void loadsV2PositionsWithEmptySites() {
        var v2 = ByteBuffer.allocate(9 * Integer.BYTES + 1 + 3 * Double.BYTES)
                .putInt(2).putInt(1).putInt(0).putInt(0).putInt(1)
                .putInt(1).putInt(2).putInt(9).putInt(20).put((byte) 0)
                .putDouble(-4.5).putDouble(65).putDouble(12.25).array();
        var book = new CivicBook();
        book.sites.addMine(1, 2, 10, 11, 13, 62, 14, 0);
        book.sites.waitFor(1, 2, 9, "farm");
        book.restore(v2);
        assertEquals(new CivicFood.HuntCargo(1, 2, 9, 20, false, -4.5, 65, 12.25), book.huntCargo(1));
        assertTrue(book.sites.mines().isEmpty());
        assertNull(book.sites.waiting(1));
    }

    @Test
    void restoresOriginalPreyAndDeadlineUntilTheMatchingHunterDelivers() {
        var book = new CivicBook();
        book.sites.waitFor(1, 2, 7, "farm");
        var waiting = book.sites.waiting(1);
        waiting.prey = 41;
        waiting.deadline = (long) Integer.MAX_VALUE + 40;
        byte[] bytes = book.encode();
        book.restore(bytes);
        waiting = book.sites.waiting(1);
        assertEquals(7, waiting.worker);
        assertEquals(41, waiting.prey);
        assertEquals((long) Integer.MAX_VALUE + 40, waiting.deadline);
        assertFalse(waiting.delivered);
        assertArrayEquals(bytes, book.encode());

        book.sites.markDelivered(1, 3, 7);
        book.sites.markDelivered(1, 2, 8);
        assertEquals(41, waiting.prey);
        assertFalse(waiting.delivered);
        book.sites.markDelivered(1, 2, 7);
        assertTrue(waiting.delivered);
        assertEquals(0, waiting.prey);
        assertEquals(0, waiting.deadline);
        book.restore(book.encode());
        assertTrue(book.sites.waiting(1).delivered);
    }

    @Test
    void loadsV3WaitWithoutInventingPreyOrDeadline() {
        var v3 = ByteBuffer.allocate(11 * Integer.BYTES + Short.BYTES + 5)
                .putInt(3).putInt(1).putInt(0).putInt(0).putInt(0)
                .putInt(1).putInt(0).putInt(1)
                .putInt(1).putInt(2).putInt(7).putShort((short) 4)
                .put(new byte[]{'f', 'a', 'r', 'm', 0}).array();
        var book = new CivicBook();
        book.restore(v3);
        var waiting = book.sites.waiting(1);
        assertEquals(7, waiting.worker);
        assertEquals("farm", waiting.action);
        assertFalse(waiting.delivered);
        assertEquals(0, waiting.prey);
        assertEquals(0, waiting.deadline);
    }

    @Test
    void rejectsInvalidRangesDuplicateSitesAndWaitsWithoutChangingCurrentSites() {
        var source = new CivicBook();
        source.sites.addMine(1, 2, 10, 11, 13, 62, 14, 0);
        source.sites.addMine(2, 2, 20, 21, 23, 62, 24, 1);
        source.sites.waitFor(1, 2, 7, "farm");
        source.sites.waitFor(2, 2, 8, "farm");
        source.sites.waiting(1).prey = 41;
        source.sites.waiting(1).deadline = 300;
        var target = new CivicBook();
        var existing = target.sites.addMine(1, 2, 100, 101, 103, 62, 104, 0);
        byte[] good = source.encode();
        // 7 ints before the first mine. Empty issue is a 2-byte UTF length.
        int first = 7 * Integer.BYTES;
        int second = first + 11 * Integer.BYTES + 3 + Short.BYTES;
        int firstWait = second + (second - first) + Integer.BYTES;
        int firstWaitFlag = firstWait + 3 * Integer.BYTES + Short.BYTES + "farm".length();
        int firstPrey = firstWaitFlag + 1;
        int firstDeadline = firstPrey + Integer.BYTES;
        int secondWait = firstDeadline + Long.BYTES;
        var duplicates = ByteBuffer.wrap(good.clone());
        duplicates.putInt(second + 3 * Integer.BYTES, 10).putInt(second + 4 * Integer.BYTES, 11);
        var sameWaitCity = ByteBuffer.wrap(good.clone()).putInt(secondWait, 1).array();
        var sameMineId = ByteBuffer.wrap(good.clone()).putInt(second, 1).array();
        var invalidTurn = ByteBuffer.wrap(good.clone()).putInt(first + 8 * Integer.BYTES, 4).array();
        var invalidProgress = ByteBuffer.wrap(good.clone()).putInt(first + 9 * Integer.BYTES, 126).array();
        var invalidFlag = ByteBuffer.wrap(good.clone()).put(first + 11 * Integer.BYTES, (byte) 2).array();
        var missingPrey = ByteBuffer.wrap(good.clone()).putInt(firstPrey, 0).array();
        var missingDeadline = ByteBuffer.wrap(good.clone()).putLong(firstDeadline, 0).array();
        var negativeDeadline = ByteBuffer.wrap(good.clone()).putLong(firstDeadline, -1).array();
        var deliveredWithPrey = ByteBuffer.wrap(good.clone()).put(firstWaitFlag, (byte) 1).array();
        for (byte[] invalid : List.of(duplicates.array(), sameWaitCity, sameMineId, invalidTurn, invalidProgress,
                invalidFlag, missingPrey, missingDeadline, negativeDeadline, deliveredWithPrey,
                Arrays.copyOf(good, good.length - 1), Arrays.copyOf(good, good.length + 1))) {
            assertThrows(IllegalArgumentException.class, () -> target.restore(invalid));
            assertEquals(List.of(existing), List.copyOf(target.sites.mines()));
        }
        assertThrows(IllegalArgumentException.class, () -> target.sites.waitFor(1, 2, 7, "mine"));
        assertNull(target.sites.waiting(1));
    }

    private static City city(int id) {
        return new City(id, 1, 32, 48, "测试城", 10, 30, 50, 0, 0L);
    }
}
