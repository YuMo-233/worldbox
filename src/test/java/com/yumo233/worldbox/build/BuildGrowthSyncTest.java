package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.net.BuildGrowthInbox;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.IntStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BuildGrowthSyncTest {
    @ParameterizedTest
    @ValueSource(ints = {4, 16, 64})
    void reconstructsSingleDenseRemovedAndEmptyReports(int count) {
        var sync = new BuildGrowthSync<Viewer>();
        var viewer = new Viewer();
        viewer.open(sync, 1, true);
        var current = new ArrayList<>(cities(count, 1));
        publish(sync, current);
        assertTrue(viewer.lastUpdate().reset());
        var first = viewer.frame(current);

        current.set(0, city(1, count, 3));
        publish(sync, current);
        assertFalse(viewer.lastUpdate().reset());
        assertEquals(List.of(current.getFirst()), viewer.lastUpdate().cities());

        current.replaceAll(c -> c.cityId() == 1 ? c : city(c.cityId(), count, 4));
        publish(sync, current);
        assertEquals(current.subList(1, count), viewer.lastUpdate().cities());

        BuildGrowth.City removed = current.remove(1);
        publish(sync, current);
        assertEquals(List.of(removed.cityId()), viewer.lastUpdate().removed());
        assertTrue(viewer.lastUpdate().cities().isEmpty());
        // 三份增量都先到，再一次消费；早到的第一座城也必须更新。
        var rebuilt = viewer.frame(current);
        assertEquals(first.cities().getFirst().appearance(), rebuilt.cities().getFirst().appearance());
        assertEquals(4, rebuilt.revision());

        current.set(0, city(1, count, 0));
        publish(sync, current);
        assertEquals(List.of(current.getFirst()), viewer.lastUpdate().cities());
        assertEquals(0, viewer.frame(current).cities().getFirst().city().placed());

        int receipts = viewer.packets.size();
        publish(sync, current);
        assertEquals(receipts, viewer.packets.size());
        assertNull(viewer.inbox.poll());

        publish(sync, List.of());
        viewer.frame(List.of());
        publish(sync, current);
        viewer.frame(current);
    }

    @Test
    void keepsAnimationsForUpdatesAndRestartsAnIdRemovedAndReaddedBeforeConsumption() {
        var sync = new BuildGrowthSync<Viewer>();
        var viewer = new Viewer();
        viewer.open(sync, 1, true);
        List<BuildGrowth.City> original = cities(4, 2);
        publish(sync, original);
        var first = viewer.frame(original);

        publish(sync, original.subList(1, original.size()));
        publish(sync, original);
        var restored = viewer.frame(original);
        assertNotEquals(first.cities().getFirst().appearance(), restored.cities().getFirst().appearance());
        assertEquals(first.cities().get(1).appearance(), restored.cities().get(1).appearance());

        sync.resetBaseline();
        publish(sync, original);
        assertTrue(viewer.lastUpdate().reset());
        var nextRound = viewer.frame(original);
        assertNotEquals(restored.cities().get(1).appearance(), nextRound.cities().get(1).appearance());
    }

    @Test
    void sendsASharedCompleteBaselineInOrderedPartsBeyondTheOldSizeLimit() {
        var sync = new BuildGrowthSync<Viewer>();
        var first = new Viewer();
        var second = new Viewer();
        first.open(sync, 1, true);
        second.open(sync, 2, true);
        List<BuildGrowth.City> original = cities(512, 2);
        publish(sync, original);
        assertEquals(4, first.packets.size());
        assertEquals(first.packets.size(), second.packets.size());
        for (int i = 0; i < first.packets.size(); i++) {
            byte[] data = first.packets.get(i);
            assertSame(data, second.packets.get(i));
            assertTrue(data.length <= BuildGrowth.MAX_BYTES);
            BuildGrowth.Update part = BuildGrowth.decode(data);
            assertNotNull(part);
            assertEquals(i, part.part());
            assertEquals(i == 0, part.reset());
            assertEquals(i == first.packets.size() - 1, part.last());
        }
        first.frame(original);
        second.frame(original);

        var late = new Viewer();
        late.open(sync, 3, true);
        publish(sync, original);
        late.frame(original);
        assertSame(first.packets.getFirst(), late.packets.getFirst());
        assertEquals(4, first.packets.size());
        assertNull(first.inbox.poll());

        publish(sync, List.of());
        first.frame(List.of());
        second.frame(List.of());
        late.frame(List.of());
    }

    @ParameterizedTest
    @ValueSource(ints = {1, 4, 8})
    void targetsOnlyEligibleOpenViewsAndRebasesAfterCloseOrReconnect(int players) {
        var sync = new BuildGrowthSync<Viewer>();
        Viewer[] viewers = IntStream.range(0, players).mapToObj(i -> new Viewer()).toArray(Viewer[]::new);
        List<BuildGrowth.City> base = cities(16, 1);
        List<BuildGrowth.City> later = cities(16, 9);
        List<BuildGrowth.City> latest = cities(16, 11);
        for (int i = 0; i < players; i++) {
            // 0/4 在看，1/5 在其他维度或无通道，2/6 本地关着，3/7 尚未进入。
            if (i % 4 < 2) viewers[i].open(sync, 1, i % 4 == 0);
        }
        publish(sync, base);
        for (int i = 0; i < players; i++) {
            assertEquals(i % 4 == 0 ? 1 : 0, viewers[i].packets.size());
            if (i % 4 == 0) viewers[i].frame(base);
        }

        Viewer first = viewers[0];
        byte[] oldBaseline = first.packets.getFirst();
        first.close(sync);
        publish(sync, later);
        first.deliver(1, oldBaseline);
        assertEquals(1, first.packets.size());
        assertNull(first.inbox.poll());

        if (players > 1) viewers[3].open(sync, 1, true);
        first.open(sync, 2, true);
        first.deliver(1, oldBaseline);
        assertNull(first.inbox.poll());
        publish(sync, latest);
        first.frame(latest);
        assertEquals(2, first.packets.size());
        assertTrue(first.lastUpdate().reset());
        if (players > 1) viewers[3].frame(latest);
        if (players == 8) {
            assertEquals(3, viewers[4].packets.size());
            assertFalse(viewers[4].lastUpdate().reset());
            viewers[4].frame(latest);
        }

        // 旧连接即使观看编号相同，也不能把数据放进重连后的收件箱。
        sync.forget(first);
        Viewer reconnected = new Viewer();
        reconnected.open(sync, 2, true);
        reconnected.inbox.offer(first.connection, 2, BuildGrowth.decode(first.packets.getLast()));
        assertNull(reconnected.inbox.poll());
        publish(sync, latest);
        reconnected.frame(latest);
        assertTrue(reconnected.lastUpdate().reset());
        sync.retain(viewer -> viewer != reconnected);
        publish(sync, base);
        assertEquals(1, reconnected.packets.size());
        for (int i = 0; i < players; i++) {
            if (i % 4 == 1 || i % 4 == 2 || i == 7) assertTrue(viewers[i].packets.isEmpty());
        }
    }

    @Test
    void keepsPartialUpdatePrivateAndIgnoresAStaleBaseline() {
        var sync = new BuildGrowthSync<Viewer>();
        var viewer = new Viewer();
        viewer.open(sync, 1, true);
        List<BuildGrowth.City> initial = cities(4, 1);
        publish(sync, initial);
        viewer.frame(initial);
        byte[] stale = viewer.packets.getFirst();

        List<BuildGrowth.City> replacement = cities(129, 2);
        sync.resetBaseline();
        var packets = new ArrayList<byte[]>();
        sync.publish(replacement, 50L, (player, id, data) -> packets.add(data));
        viewer.deliver(1, packets.getFirst());
        assertNull(viewer.inbox.poll());
        viewer.deliver(1, stale);
        assertNull(viewer.inbox.poll());
        viewer.deliver(1, packets.getLast());
        viewer.frame(replacement);
    }

    private static void publish(BuildGrowthSync<Viewer> sync, List<BuildGrowth.City> cities) {
        sync.publish(cities, (sync.revision() + 1) * 50L, Viewer::receive);
    }

    private static List<BuildGrowth.City> cities(int count, int placed) {
        return IntStream.rangeClosed(1, count).mapToObj(id -> city(id, count, placed)).toList();
    }

    private static BuildGrowth.City city(int id, int count, int placed) {
        int houseCount = count == 4 ? 6 : 48;
        int ringCount = count == 4 ? 1 : 3;
        int roadCount = count == 4 ? 100 : 360;
        var houses = IntStream.range(0, houseCount).mapToObj(i ->
                new BuildGrowth.House(-i, id, 5, 65, 9, 20, placed)).toList();
        var rings = IntStream.range(0, ringCount).mapToObj(i ->
                new BuildGrowth.Ring(10 + i, 65, 8, 24, placed)).toList();
        var roads = IntStream.range(0, roadCount).mapToObj(i ->
                new BuildGrowth.RoadCell(id + i, -i, 63)).toList();
        return new BuildGrowth.City(id, 4 * id, -8 * id, 3, 52, 2000, placed, 32, placed,
                24 * ringCount, placed, 20 * houseCount, placed, houses, rings, roads, "ROAD", 12, 70, 800);
    }

    private static final class Viewer {
        final Object connection = new Object();
        final BuildGrowthInbox inbox = new BuildGrowthInbox();
        final List<byte[]> packets = new ArrayList<>();

        void open(BuildGrowthSync<Viewer> sync, long id, boolean allowed) {
            inbox.watch(connection, id);
            sync.watch(this, id, allowed);
        }

        void close(BuildGrowthSync<Viewer> sync) {
            inbox.watch(null, 0);
            sync.watch(this, 0, true);
        }

        void receive(long id, byte[] data) {
            packets.add(data);
            deliver(id, data);
        }

        void deliver(long id, byte[] data) {
            BuildGrowth.Update update = BuildGrowth.decode(data);
            assertNotNull(update);
            inbox.offer(connection, id, update);
        }

        BuildGrowth.Update lastUpdate() {
            BuildGrowth.Update update = BuildGrowth.decode(packets.getLast());
            assertNotNull(update);
            return update;
        }

        BuildGrowthInbox.Frame frame(List<BuildGrowth.City> expected) {
            BuildGrowthInbox.Frame frame = inbox.poll();
            assertNotNull(frame);
            assertEquals(expected, frame.cities().stream().map(BuildGrowthInbox.CityState::city).toList());
            return frame;
        }
    }
}
