package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.ByteArrayOutputStream;
import java.io.DataOutputStream;
import java.io.IOException;
import java.util.EnumSet;
import java.util.List;
import org.junit.jupiter.api.Test;

class CivicFoodPriorityTest {
    @Test
    void arrivingAtOrAfterSettlementCannotCoverTheEarlierShortage() {
        int time = SimControl.TRIAL_DAY_TICKS - 10;
        assertEquals(2, CivicFood.reserveUntil(4, 10, time, 20, List.of(new CivicFood.Arrival(8, 9))));
        assertEquals(-6, CivicFood.reserveUntil(4, 10, time, 20, List.of(new CivicFood.Arrival(8, 10))));
        assertEquals(-6, CivicFood.reserveUntil(4, 10, time, 20, List.of(new CivicFood.Arrival(200, 15))));
        assertEquals(Integer.MAX_VALUE, CivicFood.returnTicks(Double.NaN, 0, 0, 0, 0));
    }

    @Test
    void seasonRiskUsesAvailableFoodWorkBeforeIndustry() {
        var work = EnumSet.of(CivicStrategy.Action.SOW, CivicStrategy.Action.EXPAND, CivicStrategy.Action.HUNT,
                CivicStrategy.Action.COAL);
        var goals = new CivicStrategy.Goals(30, 10, 0, false, false, true, false, false, 0, 1, 5);
        assertEquals(CivicStrategy.Action.SOW, goals.nextAction(work, false, true));
        assertEquals(CivicStrategy.Action.EXPAND, goals.nextAction(EnumSet.of(CivicStrategy.Action.HUNT,
                CivicStrategy.Action.EXPAND), false, true));
        assertEquals(CivicStrategy.Action.HUNT, goals.nextAction(EnumSet.of(CivicStrategy.Action.HUNT,
                CivicStrategy.Action.COAL), false, true));
        assertNull(goals.nextAction(EnumSet.of(CivicStrategy.Action.COAL), false, true));
    }

    @Test
    void yieldingReturnsEmptyHandsToTheQueueAndProtectsCargo() {
        var book = new CivicBook();
        var city = city();
        var area = CivicArea.near(city);
        var ore = book.post(city, CivicJob.Kind.ORE, area, true, false);
        ore.locked = true;
        var sow = book.post(city, CivicJob.Kind.FARM, area, true, false);
        sow.preferred = CivicStrategy.Action.SOW.name();
        var harvest = book.post(city, CivicJob.Kind.FARM, area, true, true);
        harvest.preferred = CivicStrategy.Action.HARVEST.name();
        var materials = book.post(city, CivicJob.Kind.WOOD, area, true, true);
        assertTrue(book.claim(ore, 1));
        assertTrue(book.claim(materials, 2));
        materials.amount = 3;
        book.change(materials, CivicJob.Stage.RETURNING, "返仓");

        assertEquals(List.of(harvest, sow), book.available(city.id));
        assertTrue(CivicBook.farmMaterial(materials));
        assertThrows(IllegalArgumentException.class, () -> book.yieldForHarvest(materials));
        book.yieldForHarvest(ore);
        assertFalse(ore.locked);
        assertEquals(0, ore.failures);
        assertEquals(CivicJob.Stage.BLOCKED, ore.stage);
        assertEquals(SimControl.TRIAL_HOUR_TICKS, ore.waitTicks);
        assertTrue(book.claim(harvest, 1));
        assertEquals(3, book.worker(2).amount);
    }

    @Test
    void reliefAndPursuitStayBoundToTheSameTownAndResidentAfterRestore() {
        var book = new CivicBook();
        var city = city();
        var town = book.manage(city);
        town.relief = true;
        town.reliefUntil = 4_800;
        town.reliefReason = "等待实际入仓";
        var pursuit = new HuntPursuit(city.id, city.polityId, 8, 11, 320, true, false, true, 2, 64, 6);
        book.putHuntPursuit(pursuit);
        book.post(city, CivicJob.Kind.FARM, CivicArea.near(city), true, true);

        var restored = new CivicBook();
        restored.restore(book.encode());
        var restoredTown = restored.town(city.id);
        assertTrue(restoredTown.relief);
        assertEquals(4_800, restoredTown.reliefUntil);
        assertEquals("等待实际入仓", restoredTown.reliefReason);
        assertEquals(6L * CivicFood.dailyNeed(city), CivicFood.reliefTarget(city, 5));
        assertEquals(pursuit, restored.huntPursuit(city.id));
        var job = restored.available(city.id).getFirst();
        assertFalse(restored.claim(job, pursuit.worker()));
        restored.clearHuntPursuit(city.id);
        assertTrue(restored.claim(job, pursuit.worker()));
    }

    @Test
    void olderReliefLoadsWithoutItsOwnDeadlineOrPursuit() throws IOException {
        var city = city();
        var bytes = new ByteArrayOutputStream();
        try (var out = new DataOutputStream(bytes)) {
            out.writeInt(5);
            out.writeInt(1);
            out.writeInt(0);
            out.writeInt(1);
            out.writeInt(city.id);
            out.writeInt(city.polityId);
            for (int i = 0; i < 8; i++) out.writeInt(0);
            for (int i = 0; i < 5; i++) out.writeBoolean(false);
            out.writeBoolean(true);
            out.writeLong(3);
            out.writeUTF("");
            out.writeInt(0);
            out.writeInt(1);
            out.writeInt(0);
            out.writeInt(0);
        }
        var restored = new CivicBook();
        restored.restore(bytes.toByteArray());
        assertTrue(restored.town(city.id).relief);
        assertEquals(-1L, restored.town(city.id).reliefUntil);
        assertNull(restored.huntPursuit(city.id));
    }

    @Test
    void matureReplacementRequiresThisTripsActualReplantingProof() {
        var book = new CivicBook();
        var city = city();
        var job = book.post(city, CivicJob.Kind.FARM, CivicArea.near(city), true, false);
        job.sourceBlocks = new long[] { 11, 12 };
        job.replantedBlocks = new long[] { 12 };
        var restored = new CivicBook();
        restored.restore(book.encode());
        var loaded = restored.available(city.id).getFirst();
        assertEquals(1, loaded.replantedBlocks.length);
        assertEquals(12L, loaded.replantedBlocks[0]);

        job.replantedBlocks = new long[] { 11, 11 };
        assertThrows(IllegalArgumentException.class, book::encode);
        job.replantedBlocks = new long[] { 13 };
        assertThrows(IllegalArgumentException.class, book::encode);
    }

    private static City city() { return new City(1, 2, 64, 64, "河城", 80, 400, 50, 0, 0L); }
}
