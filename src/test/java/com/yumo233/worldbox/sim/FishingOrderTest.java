package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.List;
import java.util.UUID;

import org.junit.jupiter.api.Test;

class FishingOrderTest {
    private static final int OWNER = 2;
    private static final int WORKER = 17;
    private static final int OTHER_WORKER = 19;
    private static final int ORDER_BYTES = 10 * Integer.BYTES + 3 * Long.BYTES + 3 * Double.BYTES + 1;
    private static final int UUID_BYTES = 2 * Long.BYTES;
    private static final UUID FISH = UUID.fromString("9dbc54bb-9b7e-45fd-b943-db04349937d0");

    @Test
    void roundTripPreservesAllFieldsAndWorkerOccupancy() {
        var book = new CivicBook();
        var home = city(1);
        var other = city(2);
        var reserved = order(home.id, WORKER, 0);
        var updated = order(home.id, WORKER, 7);
        var job = book.post(other, CivicJob.Kind.FARM, CivicArea.near(other), true, false);
        book.putFishingOrder(reserved);
        book.putFishingOrder(updated);
        assertFalse(book.claim(job, WORKER));

        var loaded = new CivicBook();
        byte[] bytes = book.encode();
        loaded.restore(bytes);
        assertEquals(updated, loaded.fishingOrder(home.id));
        assertEquals(List.of(updated), List.copyOf(loaded.fishingOrders()));
        assertThrows(UnsupportedOperationException.class, () -> loaded.fishingOrders().clear());
        assertArrayEquals(bytes, loaded.encode());
        var loadedJob = loaded.available(other.id).getFirst();
        assertFalse(loaded.claim(loadedJob, WORKER));
        loaded.clearFishingOrder(home.id);
        assertTrue(loaded.claim(loadedJob, WORKER));
        assertThrows(IllegalArgumentException.class, () -> loaded.putFishingOrder(updated));
        assertNull(loaded.fishingOrder(home.id));
    }

    @Test
    void fishingPursuitAndCargoExcludeEachOtherByCityAndWorker() {
        var book = new CivicBook();
        var fishing = order(1, WORKER, 0);
        book.putFishingOrder(fishing);
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(order(1, OTHER_WORKER, 0)));
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(order(2, WORKER, 0)));
        assertThrows(IllegalArgumentException.class, () -> book.putHuntPursuit(pursuit(1, OTHER_WORKER)));
        assertThrows(IllegalArgumentException.class, () -> book.putHuntPursuit(pursuit(2, WORKER)));
        assertThrows(IllegalArgumentException.class, () -> book.putHuntCargo(cargo(1, OTHER_WORKER)));
        assertThrows(IllegalArgumentException.class, () -> book.putHuntCargo(cargo(2, WORKER)));
        assertEquals(fishing, book.fishingOrder(1));
        book.clearFishingOrder(1);

        book.putHuntPursuit(pursuit(1, WORKER));
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(order(1, OTHER_WORKER, 0)));
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(order(2, WORKER, 0)));
        book.putHuntCargo(cargo(1, WORKER));
        book.clearHuntPursuit(1);
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(order(1, OTHER_WORKER, 0)));
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(order(2, WORKER, 0)));
        book.putFishingOrder(order(2, OTHER_WORKER, 0));
        assertEquals(cargo(1, WORKER), book.huntCargo(1));
    }

    @Test
    void playerFishingReplacesOnlyTheExpectedAutonomousHuntAfterValidation() {
        var book = new CivicBook();
        var home = city(1);
        book.manage(home).stopHunt = true;
        var hunt = new HuntPursuit(home.id, OWNER, WORKER, 3, 510, false, false, false, 2.5, 65, -12.5);
        var stale = new HuntPursuit(home.id, OWNER, WORKER, 3, 510, false, false, false, 4.5, 65, -12.5);
        var fishing = order(home.id, WORKER, 0);
        book.putHuntPursuit(hunt);
        assertThrows(IllegalArgumentException.class, () -> book.replaceAutonomousHuntWithFishing(stale, fishing));
        assertThrows(IllegalArgumentException.class, () -> book.replaceAutonomousHuntWithFishing(hunt, order(home.id, OTHER_WORKER, 0)));

        book.putFishingOrder(order(2, OTHER_WORKER, 0));
        assertThrows(IllegalArgumentException.class, () -> book.replaceAutonomousHuntWithFishing(hunt, fishing));
        assertEquals(hunt, book.huntPursuit(home.id));
        assertNull(book.fishingOrder(home.id));
        assertTrue(book.town(home.id).stopHunt);

        book.clearFishingOrder(2);
        book.replaceAutonomousHuntWithFishing(hunt, fishing);
        var restored = new CivicBook();
        restored.restore(book.encode());
        assertNull(restored.huntPursuit(home.id));
        assertEquals(fishing, restored.fishingOrder(home.id));
    }

    @Test
    void takingOverAutonomousFishingPreservesTheOriginalTrip() {
        var autonomous = new FishingOrder(1, OWNER, WORKER, FISH, -13, 63, 11, -14, 62, 11,
                Integer.MAX_VALUE + 700L, false, -13.5, 62.0, 11.25, 7);
        var book = new CivicBook();
        book.putFishingOrder(autonomous);
        book.putFishingOrder(autonomous.asPlayerOrder());
        assertEquals(order(1, WORKER, 7), book.fishingOrder(1));
    }

    @Test
    void theSameFishCanOnlyBeReservedByOneCityUntilReleased() {
        var book = new CivicBook();
        var first = order(1, WORKER, 0);
        var progress = order(1, WORKER, 4);
        var second = order(2, OTHER_WORKER, 0);
        book.putFishingOrder(first);
        book.putFishingOrder(progress);
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(second));
        assertEquals(List.of(progress), List.copyOf(book.fishingOrders()));

        book.clearFishingOrder(first.cityId());
        book.putFishingOrder(second);
        assertEquals(second, book.fishingOrder(second.cityId()));
    }

    @Test
    void capturePromotesTheReservedWorkerToCargoWithoutCreditingTownFood() {
        var book = new CivicBook();
        var home = city(1);
        int food = home.food;
        var fishing = order(home.id, WORKER, 9);
        book.putFishingOrder(fishing);
        var wrongOwner = new CivicFood.HuntCargo(home.id, OWNER + 1, WORKER, 8, false);
        var empty = new CivicFood.HuntCargo(home.id, OWNER, WORKER, 0, false);
        assertThrows(IllegalArgumentException.class, () -> book.putHuntCargo(wrongOwner));
        assertThrows(IllegalArgumentException.class, () -> book.putHuntCargo(empty));
        assertEquals(fishing, book.fishingOrder(home.id));
        assertNull(book.huntCargo(home.id));
        assertFalse(book.fishCaught(fishing.fish()));

        var captured = cargo(home.id, WORKER);
        book.putHuntCargo(captured);
        assertNull(book.fishingOrder(home.id));
        book.restore(book.encode());
        assertEquals(food, home.food);
        assertEquals(captured, book.huntCargo(home.id));
        assertNull(book.fishingOrder(home.id));
        assertFalse(book.readyToRelocate(home.id));
        assertTrue(book.fishCaught(fishing.fish()));

        book.clearHuntCargo(home.id);
        book.restore(book.encode());
        var replayed = order(2, OTHER_WORKER, fishing.fish(), 0);
        assertThrows(IllegalArgumentException.class, () -> book.putFishingOrder(replayed));
        assertNull(book.fishingOrder(replayed.cityId()));
    }

    @Test
    void keepsOnlyTheMostRecent1024CapturesInCaptureOrderAcrossReload() {
        var book = new CivicBook();
        for (int i = 1024; i >= 1; i--) {
            captureAndDeliver(book, new UUID(8, i));
        }
        assertTrue(book.fishCaught(new UUID(8, 1024)));
        book.restore(book.encode());

        captureAndDeliver(book, new UUID(8, 1025));
        assertFalse(book.fishCaught(new UUID(8, 1024)));
        assertTrue(book.fishCaught(new UUID(8, 1025)));
        for (int i = 1; i <= 1023; i++) {
            assertTrue(book.fishCaught(new UUID(8, i)));
        }
    }

    @Test
    void rejectsMalformedCaptureHistoryAndOrdersForPreviouslyCaughtFish() {
        var book = new CivicBook();
        var caught = new UUID(8, 4);
        captureAndDeliver(book, caught);
        captureAndDeliver(book, new UUID(8, 2));
        book.putFishingOrder(order(2, OTHER_WORKER, 0));
        byte[] encoded = book.encode();
        int orderStart = encoded.length - ORDER_BYTES;
        int orderFish = orderStart + 3 * Integer.BYTES;
        int secondCatch = orderStart - Integer.BYTES - UUID_BYTES;
        int catchCount = secondCatch - UUID_BYTES - Integer.BYTES;
        byte[] repeatedCatch = ByteBuffer.wrap(encoded.clone()).position(secondCatch)
                .putLong(caught.getMostSignificantBits()).putLong(caught.getLeastSignificantBits()).array();
        byte[] caughtOrder = ByteBuffer.wrap(encoded.clone()).position(orderFish)
                .putLong(caught.getMostSignificantBits()).putLong(caught.getLeastSignificantBits()).array();
        byte[] tooManyCatches = ByteBuffer.wrap(encoded.clone()).putInt(catchCount, 1025).array();
        for (byte[] invalid : List.of(repeatedCatch, caughtOrder, tooManyCatches)) {
            assertThrows(IllegalArgumentException.class, () -> book.restore(invalid));
            assertArrayEquals(encoded, book.encode());
        }
    }

    @Test
    void relocationConquestAndRetirementReleaseUncaughtFishReservations() {
        var book = new CivicBook();
        var home = city(1);
        var fishing = order(home.id, WORKER, 0);
        book.putFishingOrder(fishing);
        assertTrue(book.readyToRelocate(home.id));
        book.leaveWorksites(home.id);
        assertNull(book.fishingOrder(home.id));

        book.putFishingOrder(fishing);
        home.polityId = OWNER + 1;
        book.transferCity(home, OWNER);
        assertNull(book.fishingOrder(home.id));

        var other = city(2);
        book.putFishingOrder(order(other.id, WORKER, 0));
        book.retireCity(other.id, "测试撤城");
        assertTrue(book.fishingOrders().isEmpty());
        assertFalse(book.fishCaught(fishing.fish()));
    }

    @Test
    void v6LoadPreservesPursuitAndClearsExistingFishingState() {
        var pursuit = pursuit(2, OTHER_WORKER);
        byte[] v6 = ByteBuffer.allocate(13 * Integer.BYTES + Long.BYTES + 3 + 3 * Double.BYTES)
                .putInt(6).putInt(1).putInt(0).putInt(0).putInt(0)
                .putInt(1).putInt(0).putInt(0).putInt(1)
                .putInt(pursuit.cityId()).putInt(pursuit.owner()).putInt(pursuit.worker()).putInt(pursuit.prey())
                .putLong(pursuit.deadline()).put((byte) 1).put((byte) 0).put((byte) 1)
                .putDouble(pursuit.lastX()).putDouble(pursuit.lastY()).putDouble(pursuit.lastZ()).array();
        var book = new CivicBook();
        captureAndDeliver(book, new UUID(8, 1));
        book.putFishingOrder(order(1, WORKER, 0));
        book.restore(v6);
        assertEquals(pursuit, book.huntPursuit(2));
        assertTrue(book.fishingOrders().isEmpty());
        assertFalse(book.fishCaught(new UUID(8, 1)));
    }

    @Test
    void invalidOrConflictingFishingDataLeavesTheLiveBookIntact() {
        var book = new CivicBook();
        var first = order(1, WORKER, 0);
        var second = order(2, OTHER_WORKER, UUID.fromString("a7e6d8fd-db47-4206-a542-172647f36646"), 3);
        book.putFishingOrder(first);
        book.putFishingOrder(second);
        byte[] encoded = book.encode();
        int secondCity = encoded.length - ORDER_BYTES;
        int secondWorker = secondCity + 2 * Integer.BYTES;
        int secondFish = secondCity + 3 * Integer.BYTES;
        int secondWindup = encoded.length - Integer.BYTES;
        byte[] repeatedCity = ByteBuffer.wrap(encoded.clone()).putInt(secondCity, first.cityId()).array();
        byte[] repeatedWorker = ByteBuffer.wrap(encoded.clone()).putInt(secondWorker, first.worker()).array();
        byte[] repeatedFish = ByteBuffer.wrap(encoded.clone()).position(secondFish)
                .putLong(first.fish().getMostSignificantBits()).putLong(first.fish().getLeastSignificantBits()).array();
        byte[] negativeWindup = ByteBuffer.wrap(encoded.clone()).putInt(secondWindup, -1).array();
        byte[] truncated = Arrays.copyOf(encoded, encoded.length - 1);
        for (byte[] invalid : List.of(repeatedCity, repeatedWorker, repeatedFish, negativeWindup, truncated)) {
            assertThrows(IllegalArgumentException.class, () -> book.restore(invalid));
            assertArrayEquals(encoded, book.encode());
        }
    }

    private static void captureAndDeliver(CivicBook book, UUID fish) {
        book.putFishingOrder(order(1, WORKER, fish, 9));
        book.putHuntCargo(cargo(1, WORKER));
        book.clearHuntCargo(1);
    }

    private static City city(int id) {
        return new City(id, OWNER, 32, 48, "测试城", 10, 30, 50, 0, 0L);
    }

    private static FishingOrder order(int city, int worker, int windup) {
        return order(city, worker, FISH, windup);
    }

    private static FishingOrder order(int city, int worker, UUID fish, int windup) {
        return new FishingOrder(city, OWNER, worker, fish, -13, 63, 11, -14, 62, 11,
                Integer.MAX_VALUE + 700L, true, -13.5, 62.0, 11.25, windup);
    }

    private static HuntPursuit pursuit(int city, int worker) {
        return new HuntPursuit(city, OWNER, worker, 3, 510, true, false, true, 2.5, 65, -12.5);
    }

    private static CivicFood.HuntCargo cargo(int city, int worker) {
        return new CivicFood.HuntCargo(city, OWNER, worker, 8, false);
    }
}
