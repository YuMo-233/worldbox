package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;

import org.junit.jupiter.api.Test;

class CivicCodecTest {
    @Test
    void retiresLegacySelectionsButKeepsCargoUntilDelivery() {
        var book = new CivicBook();
        var outbound = job(1, 7);
        var cargo = job(2, 8);
        outbound.area = cargo.area = new CivicArea("BOX", 0, 0, 10, 10);
        outbound.stage = CivicJob.Stage.OUTBOUND;
        cargo.stage = CivicJob.Stage.RETURNING;
        cargo.item = "IRON";
        cargo.amount = 1;
        book.nextId = 3;
        book.entries.put(1, outbound);
        book.entries.put(2, cargo);
        book.restore(book.encode());
        assertEquals(CivicJob.Stage.CANCELLED, book.entries.get(1).stage);
        assertEquals(0, book.entries.get(1).worker);
        assertTrue(book.worker(8).verifySource && book.worker(8).stopAfterDelivery);
        assertEquals(1, book.worker(8).amount);
        var after = book.encode();
        book.restore(after);
        assertArrayEquals(after, book.encode());
    }

    @Test
    void preserves_the_job_site_in_transit_cargo_and_town_state() {
        var book = new CivicBook();
        book.nextId = 12;
        var job = job(3, 7);
        job.area = new CivicArea("NEAR", -88, -81, 88, 95);
        job.stage = CivicJob.Stage.RETURNING;
        job.x = 2; job.y = -4; job.z = 5;
        job.footX = 3; job.footY = -3; job.footZ = 5;
        job.amount = 2; job.progress = 61; job.waitTicks = 5; job.remaining = 3;
        job.revision = 6; job.delivered = 11; job.failures = 1; job.lastWorker = 8;
        job.item = "IRON"; job.preferred = "IRON"; job.reason = "雪后返程";
        job.locked = true; job.automatic = true; job.stopAfterDelivery = true; job.urgent = true;
        job.sourceBlocks = new long[] {3L, -5L, Long.MIN_VALUE};
        job.lastX = 2.5; job.lastY = -3.75; job.lastZ = Double.NaN;
        book.entries.put(job.id, job);
        var cancelled = job(4, 0);
        cancelled.stage = CivicJob.Stage.CANCELLED;
        cancelled.lastWorker = job.worker;
        cancelled.area = new CivicArea("PHOTO", 13, 14, 13, 14);
        book.entries.put(cancelled.id, cancelled);
        var town = new CivicBook.Town();
        town.owner = 2; town.fields = 32; town.coal = 2; town.iron = 3; town.diamond = 4;
        town.wood = 5; town.stone = 6; town.grain = 7; town.game = 8;
        town.industry = true; town.conserve = true; town.stopHunt = true;
        town.stopWood = true; town.stopOre = true; town.relief = true;
        town.lastDay = 9; town.issue = "缺粮";
        town.toolsUntilDay = 13L;
        book.towns.put(1, town);
        book.cargo.put(1, new CivicFood.HuntCargo(1, 2, 9, 20, true, 6.25, -2.0, 7.5,
                (long) Integer.MAX_VALUE + 20, true, 3));
        book.cargo.put(2, new CivicFood.HuntCargo(2, 2, 10, 4, false, 9, 3, -1, 500, false, 0));

        byte[] bytes = CivicCodec.encode(book);
        var result = new CivicBook();
        result.restore(bytes);

        assertEquals(12, result.nextId);
        assertEquals(2, result.entries.size());
        var saved = result.entries.get(3);
        assertEquals(saved, result.worker(7));
        assertEquals(job.area, saved.area);
        assertEquals(List.of(2, -4, 5, 3, -3, 5),
                List.of(saved.x, saved.y, saved.z, saved.footX, saved.footY, saved.footZ));
        assertEquals(List.of(job.kind, job.stage), List.of(saved.kind, saved.stage));
        assertEquals(List.of(7, 2, 61, 5, 3, 6, 11, 1, 8), List.of(saved.worker, saved.amount,
                saved.progress, saved.waitTicks, saved.remaining, saved.revision, saved.delivered,
                saved.failures, saved.lastWorker));
        assertEquals(List.of("IRON", "IRON", "雪后返程"), List.of(saved.item, saved.preferred, saved.reason));
        assertTrue(saved.locked && saved.automatic && saved.stopAfterDelivery && saved.urgent);
        assertArrayEquals(job.sourceBlocks, saved.sourceBlocks);
        assertEquals(2.5, saved.lastX);
        assertEquals(-3.75, saved.lastY);
        assertTrue(Double.isNaN(saved.lastZ));
        assertEquals(cancelled.area, result.entries.get(4).area);
        assertEquals(0, result.entries.get(4).worker);
        var savedTown = result.towns.get(1);
        assertEquals(List.of(2, 32, 2, 3, 4, 5, 6, 7, 8), List.of(savedTown.owner, savedTown.fields,
                savedTown.coal, savedTown.iron, savedTown.diamond, savedTown.wood, savedTown.stone,
                savedTown.grain, savedTown.game));
        assertTrue(savedTown.industry && savedTown.conserve && savedTown.stopHunt
                && savedTown.stopWood && savedTown.stopOre && savedTown.relief);
        assertEquals(9L, savedTown.lastDay);
        assertEquals(13L, savedTown.toolsUntilDay);
        assertEquals("缺粮", savedTown.issue);
        assertEquals(book.cargo, result.cargo);
        assertArrayEquals(bytes, CivicCodec.encode(result));

        result.restore(new byte[0]);
        assertEquals(1, result.nextId);
        assertTrue(result.entries.isEmpty() && result.towns.isEmpty() && result.cargo.isEmpty());
    }

    @Test
    void versionSevenGrainLoadsWithoutTheResearchReceipt() {
        var book = new CivicBook();
        book.nextId = 2;
        var harvest = job(1, 7);
        harvest.kind = CivicJob.Kind.FARM;
        harvest.stage = CivicJob.Stage.RETURNING;
        harvest.item = "GRAIN";
        harvest.amount = 6;
        harvest.sourceBlocks = new long[]{1L};
        book.entries.put(harvest.id, harvest);

        byte[] current = book.encode();
        // V7 stored the same sections with no single-byte research receipt at the end of each job.
        int emptySections = new CivicBook().encode().length - 3 * Integer.BYTES;
        int receipt = current.length - emptySections - 1;
        byte[] legacy = Arrays.copyOf(current, current.length - 1);
        System.arraycopy(current, receipt + 1, legacy, receipt, emptySections);
        ByteBuffer.wrap(legacy).putInt(7);

        book.restore(legacy);
        var restored = book.worker(7);
        assertFalse(restored.researchedHarvest);
        assertTrue(restored.verifySource);
        assertEquals(6, restored.amount);
        assertArrayEquals(harvest.sourceBlocks, restored.sourceBlocks);
    }

    @Test
    void versionsSevenAndEightWithNoWorkshopSectionLoadWithoutTools() {
        var book = new CivicBook();
        var town = new CivicBook.Town();
        town.owner = 2;
        town.grain = 8;
        book.towns.put(1, town);
        byte[] baseline = book.encode();
        for (int version : new int[]{7, 8}) {
            var legacy = ByteBuffer.wrap(baseline.clone()).putInt(version).array();
            book.restore(legacy);
            assertEquals(8, book.town(1).grain);
            assertEquals(-1L, book.town(1).toolsUntilDay);
        }
    }

    @Test
    void rejectsSavedTownAboveTheExtraFieldLimit() {
        var book = new CivicBook();
        var town = new CivicBook.Town();
        town.owner = 2;
        town.fields = CivicBook.MAX_EXTRA_FIELDS;
        book.towns.put(1, town);
        // Version, next job id, job count, town count, town id and owner precede the field count.
        var bytes = ByteBuffer.wrap(book.encode()).putInt(6 * Integer.BYTES, 33).array();
        assertInvalid(bytes);
    }

    @Test
    void v1_hunt_cargo_loads_with_unknown_position() {
        byte[] v1 = ByteBuffer.allocate(9 * Integer.BYTES + 1)
                .putInt(1).putInt(1).putInt(0).putInt(0).putInt(1)
                .putInt(1).putInt(2).putInt(9).putInt(20).put((byte) 1).array();
        var book = new CivicBook();
        book.restore(v1);
        assertEquals(new CivicFood.HuntCargo(1, 2, 9, 20, true), book.huntCargo(1));
        assertTrue(Double.isNaN(book.huntCargo(1).lastX()));
        assertTrue(Double.isNaN(book.huntCargo(1).lastY()));
        assertTrue(Double.isNaN(book.huntCargo(1).lastZ()));
    }

    @Test
    void v4_hunt_cargo_keeps_position_and_original_pre_hunt_wait() {
        var v4 = ByteBuffer.allocate(16 * Integer.BYTES + 3 * Double.BYTES + Long.BYTES + Short.BYTES + 6)
                .putInt(4).putInt(1).putInt(0).putInt(0).putInt(1)
                .putInt(1).putInt(2).putInt(9).putInt(20).put((byte) 1)
                .putDouble(-4.5).putDouble(65).putDouble(12.25)
                .putInt(1).putInt(0).putInt(1)
                .putInt(2).putInt(3).putInt(10).putShort((short) 4)
                .put(new byte[]{'f', 'a', 'r', 'm', 0}).putInt(41).putLong(300).array();
        var book = new CivicBook();
        book.restore(v4);
        assertEquals(new CivicFood.HuntCargo(1, 2, 9, 20, true, -4.5, 65, 12.25), book.huntCargo(1));
        var waiting = book.sites.waiting(2);
        assertEquals(10, waiting.worker);
        assertEquals("farm", waiting.action);
        assertEquals(41, waiting.prey);
        assertEquals(300L, waiting.deadline);
        book.restore(book.encode());
        assertEquals(300L, book.sites.waiting(2).deadline);
    }

    @Test
    void rejects_invalid_return_progress_without_replacing_the_book() {
        var book = new CivicBook();
        book.putHuntCargo(new CivicFood.HuntCargo(1, 2, 9, 20, false, -4.5, 65, 12.25, 300, true, 4));
        var bytes = book.encode();
        int returnDeadline = 9 * Integer.BYTES + 1 + 3 * Double.BYTES;
        int reachedDepot = returnDeadline + Long.BYTES;
        int delivered = reachedDepot + 1;
        assertInvalid(ByteBuffer.wrap(bytes.clone()).putLong(returnDeadline, -1).array());
        assertInvalid(ByteBuffer.wrap(bytes.clone()).put(reachedDepot, (byte) 2).array());
        assertInvalid(ByteBuffer.wrap(bytes.clone()).putInt(delivered, -1).array());
        int maxDelivered = Integer.MAX_VALUE - 20;
        assertInvalid(ByteBuffer.wrap(bytes.clone()).putInt(delivered, maxDelivered + 1).array());
        book.restore(ByteBuffer.wrap(bytes.clone()).putInt(delivered, maxDelivered).array());
        assertEquals(maxDelivered, book.huntCargo(1).delivered());
    }

    @Test
    void rejects_duplicate_jobs_and_worker_assignments() {
        var book = new CivicBook();
        book.nextId = 3;
        book.entries.put(1, job(1, 7));
        book.entries.put(2, job(1, 8));
        assertInvalid(book);

        book.entries.put(2, job(2, 7));
        assertInvalid(book);

        book.entries.remove(2);
        book.cargo.put(1, new CivicFood.HuntCargo(1, 2, 7, 20, false));
        assertInvalid(book);
    }

    @Test
    void rejects_negative_cargo_and_a_load_without_its_worker() {
        var book = new CivicBook();
        book.nextId = 2;
        var job = job(1, 0);
        job.stage = CivicJob.Stage.RETURNING;
        book.entries.put(job.id, job);
        job.amount = -1;
        assertInvalid(book);
        job.amount = 4;
        assertInvalid(book);

        book.entries.clear();
        book.cargo.put(1, new CivicFood.HuntCargo(1, 2, 8, -1, false));
        assertInvalid(book);
    }

    @Test
    void rejects_truncation_trailing_data_and_counts_over_the_limit() {
        var book = new CivicBook();
        book.nextId = 2;
        var job = job(1, 7);
        book.entries.put(job.id, job);
        byte[] bytes = CivicCodec.encode(book);
        assertInvalid(Arrays.copyOf(bytes, bytes.length - 1));
        assertInvalid(Arrays.copyOf(bytes, bytes.length + 1));

        // 版本和后续编号各占一个 int，第三个 int 为工单数。
        ByteBuffer.wrap(bytes).putInt(2 * Integer.BYTES, 4097);
        assertInvalid(bytes);

        job.sourceBlocks = new long[4097];
        assertThrows(IllegalArgumentException.class, () -> CivicCodec.encode(book));
    }

    private static CivicJob job(int id, int worker) {
        var job = new CivicJob();
        job.id = id;
        job.cityId = 1;
        job.owner = 2;
        job.worker = worker;
        job.kind = CivicJob.Kind.ORE;
        job.area = new CivicArea("POINT", 2, 5, 2, 5);
        return job;
    }

    private static void assertInvalid(CivicBook book) {
        assertInvalid(CivicCodec.encode(book));
    }

    private static void assertInvalid(byte[] bytes) {
        var target = new CivicBook();
        target.nextId = 2;
        var existing = job(1, 19);
        target.entries.put(existing.id, existing);
        assertThrows(IllegalArgumentException.class, () -> target.restore(bytes));
        assertEquals(2, target.nextId);
        assertEquals(List.of(existing), List.copyOf(target.entries.values()));
    }
}
