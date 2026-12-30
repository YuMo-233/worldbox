package com.yumo233.worldbox.build;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;

import com.yumo233.worldbox.net.BuildGrowthInbox;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.stream.IntStream;
import java.util.zip.DeflaterOutputStream;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class BuildGrowthAudienceTest {
    private static final int COMPRESSION_THRESHOLD = 256;
    private static final Traffic ZERO = new Traffic(0, 0, 0, 0, 0, 0);
    private static final ShaderState SHADERS_OFF = new ShaderState(false, 0, 0, 854, 480);
    private static final ShaderState SHADERS_ON = new ShaderState(true, 1, 1, 854, 480);

    @ParameterizedTest(name = "{0} players")
    @ValueSource(ints = {1, 4, 8})
    void measuresMixedAudienceAndReconstructsAuthoritativeCities(int players) throws IOException {
        Audience audience = new Audience(players);
        Player first = audience.player(1);
        first.clientTick(audience.sync);
        if (players >= 4) {
            audience.player(2).changeDimension(audience.sync, false);
            audience.player(3).clientChannel = false;
            audience.player(3).serverChannel = false;
            audience.player(4).shader = SHADERS_ON;
        }
        if (players == 8) {
            audience.player(5).clientTick(audience.sync);
            audience.player(6).changeDimension(audience.sync, false);
            audience.player(7).clientChannel = false;
            audience.player(7).serverChannel = false;
            audience.player(8).shader = SHADERS_ON;
        }
        audience.players.forEach(p -> p.clientTick(audience.sync));

        var cities = new ArrayList<>(IntStream.rangeClosed(1, 130)
                .mapToObj(id -> city(id, 0)).toList());
        List<Integer> alwaysWatching = switch (players) {
            case 4 -> List.of(4);
            case 8 -> List.of(4, 5, 8);
            default -> List.of();
        };
        List<Integer> initialWatchers = new ArrayList<>(List.of(1));
        initialWatchers.addAll(alwaysWatching);
        audience.publish("initial", cities, initialWatchers, List.of());
        Delivery firstBaseline = first.deliveries.getFirst();
        for (int watcher : alwaysWatching) {
            for (int i = 0; i < 2; i++) {
                assertSame(first.deliveries.get(i).data(), audience.player(watcher).deliveries.get(i).data());
            }
        }
        audience.publish("idle", cities, List.of(), List.of());
        cities.set(0, city(1, 1));
        audience.publish("progress", cities, List.of(), initialWatchers);

        first.changeShader(audience.sync, SHADERS_ON);
        first.rejectLate(firstBaseline.connection(), firstBaseline.viewId(), firstBaseline.data());
        if (players >= 4) {
            Player handshake = audience.player(3);
            handshake.clientChannel = true;
            handshake.serverChannel = true;
            handshake.clientTick(audience.sync);
        }
        cities.remove(1);
        audience.publish("remove_iris_enabled", cities, players >= 4 ? List.of(3) : List.of(), initialWatchers);

        first.changeShader(audience.sync, SHADERS_OFF);
        first.rejectLate(first.connection, firstBaseline.viewId(), firstBaseline.data());
        if (players >= 4) {
            audience.player(2).changeDimension(audience.sync, true);
        }
        audience.publish("disable_iris_and_enter", cities, players >= 4 ? List.of(2) : List.of(), List.of());

        first.changeDimension(audience.sync, false);
        if (players >= 4) {
            // Delivery-side permission changes before the client detects loss of the channel.
            audience.player(3).serverChannel = false;
        }
        cities.set(0, city(1, 2));
        List<Integer> stillAuthorized = new ArrayList<>(alwaysWatching);
        if (players >= 4) {
            stillAuthorized.add(2);
        }
        audience.publish("progress_revoked_and_left", cities, List.of(), stillAuthorized);

        first.changeDimension(audience.sync, true);
        if (players >= 4) {
            audience.player(2).changeDimension(audience.sync, false);
            audience.player(3).clientChannel = false;
            audience.player(3).clientTick(audience.sync);
        }
        first.rejectLate(first.connection, firstBaseline.viewId(), firstBaseline.data());
        audience.publish("return", cities, List.of(1), List.of());
        Delivery beforeReconnect = first.deliveries.getFirst();
        first.reconnect(audience.sync, beforeReconnect.viewId());
        // This view number can repeat when a fresh client process reconnects.
        first.rejectLate(beforeReconnect.connection(), first.viewId, beforeReconnect.data());
        first.rejectLate(first.connection, firstBaseline.viewId(), firstBaseline.data());
        audience.publish("reconnect", cities, List.of(1), List.of());

        Delivery beforeReplacement = first.deliveries.getFirst();
        first.replaceLocalView(audience.sync);
        first.rejectLate(first.connection, beforeReplacement.viewId(), beforeReplacement.data());
        audience.publish("local_view_replaced", cities, List.of(1), List.of());

        if (players >= 4) {
            Player handshake = audience.player(3);
            handshake.clientChannel = true;
            handshake.serverChannel = true;
            handshake.clientTick(audience.sync);
        }
        long appearanceBeforeReset = first.frame.cities().getFirst().appearance();
        audience.sync.resetBaseline();
        cities.clear();
        cities.add(city(1, 3));
        List<Integer> afterReset = new ArrayList<>(initialWatchers);
        if (players >= 4) {
            afterReset.add(3);
        }
        audience.publish("sandbox_reset", cities, afterReset, List.of());
        assertNotEquals(appearanceBeforeReset, first.frame.cities().getFirst().appearance());
        audience.publish("remove_final_city", List.of(), List.of(), afterReset);
        audience.publish("final_idle", List.of(), List.of(), List.of());

        for (int watcher : alwaysWatching) {
            Player player = audience.player(watcher);
            assertEquals(1, player.total.requests(), "initial request only for player " + watcher);
            assertEquals(7, player.total.deliveries(), "complete updates for player " + watcher);
        }
        if (players == 8) {
            assertEquals(ZERO, audience.player(6).total, "other dimension");
            assertEquals(ZERO, audience.player(7).total, "missing channels");
        }
        audience.printTotals();
    }

    @Test
    void keepsSameViewAcrossShaderChangesWithAnUnchangedViewerAsControl() throws IOException {
        Audience audience = new Audience(2);
        Player changing = audience.player(1);
        Player control = audience.player(2);
        audience.players.forEach(p -> p.clientTick(audience.sync));
        List<Integer> viewers = List.of(1, 2);
        audience.publish("shader_initial", List.of(city(1, 0)), viewers, List.of());
        long originalView = changing.viewId;
        long originalAppearance = changing.frame.cities().getFirst().appearance();

        changing.changeShader(audience.sync, SHADERS_ON);
        audience.publish("shader_enable", List.of(city(1, 1)), List.of(), viewers);
        var otherPack = new ShaderState(true, 2, 2, 854, 480);
        changing.changeShader(audience.sync, otherPack);
        audience.publish("shader_switch", List.of(city(1, 2)), List.of(), viewers);
        changing.changeShader(audience.sync, new ShaderState(true, otherPack.pack(), 3,
                otherPack.width(), otherPack.height()));
        audience.publish("shader_same_size_reload", List.of(city(1, 3)), List.of(), viewers);
        changing.changeShader(audience.sync, SHADERS_OFF);
        audience.publish("shader_disable", List.of(city(1, 4)), List.of(), viewers);
        audience.publish("shader_idle", List.of(city(1, 4)), List.of(), List.of());

        assertEquals(originalView, changing.viewId);
        assertEquals(originalAppearance, changing.frame.cities().getFirst().appearance());
        assertEquals(control.frame, changing.frame);
        assertEquals(control.total, changing.total);
        assertEquals(1, changing.total.requests());
        assertEquals(5, changing.total.deliveries());
        audience.printTotals();
    }

    @Test
    void rejectsRequestsWithoutCurrentPlayerDimensionOrHandshake() {
        var sync = new BuildGrowthSync<Session>();
        var requester = new Player(1);
        List<BuildGrowth.City> cities = List.of(city(1, 0));

        requester.sandbox = false;
        sync.watch(requester.session, 1, authorized(requester.session));
        assertNoDelivery(sync, cities);
        requester.sandbox = true;
        requester.serverChannel = false;
        sync.watch(requester.session, 1, authorized(requester.session));
        assertNoDelivery(sync, cities);

        requester.serverChannel = true;
        requester.connected = false;
        sync.watch(requester.session, 1, authorized(requester.session));
        assertNoDelivery(sync, cities);
        requester.connected = true;
        Session oldSession = requester.session;
        requester.reconnect(sync, 1);
        sync.watch(oldSession, 2, authorized(oldSession));
        sync.watch(oldSession, 0, authorized(oldSession));
        List<Session> recipients = new ArrayList<>();
        sync.publish(cities, 50, (session, viewId, data) -> {
            assertSame(requester.session, session);
            recipients.add(session);
            assertEquals(1, viewId);
        });
        assertEquals(List.of(requester.session), recipients);
    }

    private static void assertNoDelivery(BuildGrowthSync<Session> sync, List<BuildGrowth.City> cities) {
        List<Session> recipients = new ArrayList<>();
        sync.publish(cities, 0, (session, viewId, data) -> recipients.add(session));
        assertEquals(List.of(), recipients);
    }

    private static BuildGrowth.City city(int id, int progress) {
        int x = (id % 17 - 8) * 64;
        int z = (id / 17 - 4) * 64;
        var houses = List.of(new BuildGrowth.House(x + 6, z + 4, 8, 65, 5, 96, progress));
        var rings = List.of(new BuildGrowth.Ring(16, 64, 4, 128, progress));
        var roads = IntStream.range(0, 24)
                .mapToObj(index -> new BuildGrowth.RoadCell(x + index * 2, z, 64 + (id + index) % 3))
                .toList();
        return new BuildGrowth.City(id, x, z, 1 + id % 3, 24, 248, progress * 3,
                24, progress, 128, progress, 96, progress, houses, rings, roads,
                "BUILD", 200 - progress, 100, 248 - progress * 3);
    }

    // Fake the platform gates. BuildGrowthSync, BuildGrowth and BuildGrowthInbox are production code.
    private static boolean authorized(Session session) {
        Player p = session.player();
        return p.session == session && p.connected && p.sandbox && p.serverChannel;
    }

    private record Session(Player player) {}

    private record Delivery(Object connection, long viewId, byte[] data) {}

    private record ShaderState(boolean active, int pack, int resources, int width, int height) {}

    private static final class Player {
        final int id;
        final BuildGrowthInbox inbox = new BuildGrowthInbox();
        final List<Delivery> deliveries = new ArrayList<>();
        Session session = new Session(this);
        Object connection = new Object();
        boolean connected = true;
        boolean sandbox = true;
        boolean clientChannel = true;
        boolean serverChannel = true;
        ShaderState shader = SHADERS_OFF;
        long nextViewId = 126;
        long viewId;
        long requestCount;
        long requestBytes;
        Traffic total = ZERO;
        BuildGrowthInbox.Frame frame;

        Player(int id) {
            this.id = id;
        }

        void clientTick(BuildGrowthSync<Session> sync) {
            boolean canSend = connected && clientChannel;
            if (canSend && sandbox) {
                if (viewId == 0) {
                    replaceLocalView(sync);
                }
            } else if (viewId != 0) {
                closeInbox();
                if (canSend) {
                    send(sync, 0);
                }
            }
        }

        void changeShader(BuildGrowthSync<Session> sync, ShaderState nextShader) {
            assertNotEquals(shader, nextShader);
            long previousView = viewId;
            BuildGrowthInbox.Frame previousFrame = frame;
            long previousRequests = requestCount;
            shader = nextShader;
            clientTick(sync);
            assertEquals(previousView, viewId);
            assertSame(previousFrame, frame);
            assertEquals(previousRequests, requestCount);
        }

        void changeDimension(BuildGrowthSync<Session> sync, boolean inSandbox) {
            sandbox = inSandbox;
            sync.forget(session);
            clientTick(sync);
        }

        void replaceLocalView(BuildGrowthSync<Session> sync) {
            closeInbox();
            viewId = ++nextViewId;
            inbox.watch(connection, viewId);
            send(sync, viewId);
        }

        void reconnect(BuildGrowthSync<Session> sync, long firstViewId) {
            sync.forget(session);
            closeInbox();
            session = new Session(this);
            connection = new Object();
            nextViewId = firstViewId - 1;
            clientTick(sync);
        }

        private void closeInbox() {
            viewId = 0;
            frame = null;
            inbox.watch(null, 0);
        }

        private void send(BuildGrowthSync<Session> sync, long requestedViewId) {
            var request = new ByteArrayOutputStream();
            writeVarNumber(request, requestedViewId);
            requestCount++;
            requestBytes += request.size();
            sync.watch(session, requestedViewId, authorized(session));
        }

        void rejectLate(Object staleConnection, long staleViewId, byte[] data) {
            BuildGrowth.Update update = BuildGrowth.decode(data);
            assertNotNull(update);
            inbox.offer(staleConnection, staleViewId, update);
            assertNull(inbox.poll(), "stale packet revived the view for player " + id);
        }

        Traffic consume(List<BuildGrowth.City> cities, int parts, boolean baseline, long revision,
                        long gameTime, String stage) throws IOException {
            String label = stage + " player " + id;
            assertEquals(parts, deliveries.size(), label + " packet count");
            Traffic traffic = new Traffic(requestCount, requestBytes, 0, 0, 0, 0);
            requestCount = 0;
            requestBytes = 0;
            for (int index = 0; index < deliveries.size(); index++) {
                Delivery delivery = deliveries.get(index);
                assertEquals(viewId, delivery.viewId(), label + " view number");
                assertEquals(3, Byte.toUnsignedInt(delivery.data()[4]), label + " body version");
                BuildGrowth.Update update = BuildGrowth.decode(delivery.data());
                assertNotNull(update, label);
                assertEquals(index, update.part(), label);
                assertEquals(baseline && index == 0, update.reset(), label);
                assertEquals(index == parts - 1, update.last(), label);
                inbox.offer(delivery.connection(), delivery.viewId(), update);
                if (!update.last()) {
                    assertNull(inbox.poll(), label + " partial baseline");
                }
                traffic = traffic.plus(measure(delivery));
            }
            BuildGrowthInbox.Frame received = inbox.poll();
            if (parts == 0) {
                assertNull(received, label);
            } else {
                assertNotNull(received, label);
                assertEquals(revision, received.revision(), label);
                assertEquals(gameTime, received.gameTimeMillis(), label);
                frame = received;
            }
            if (authorized(session) && viewId > 0) {
                assertNotNull(frame, label);
                assertEquals(cities, frame.cities().stream().map(BuildGrowthInbox.CityState::city).toList(), label);
            }
            total = total.plus(traffic);
            return traffic;
        }
    }

    private static final class Audience {
        final BuildGrowthSync<Session> sync = new BuildGrowthSync<>();
        final List<Player> players;
        long time;
        long lastPublishedTime;

        Audience(int count) {
            players = IntStream.rangeClosed(1, count).mapToObj(Player::new).toList();
        }

        Player player(int id) {
            return players.get(id - 1);
        }

        void publish(String stage, List<BuildGrowth.City> cities, List<Integer> baselines,
                     List<Integer> deltas) throws IOException {
            players.forEach(p -> p.deliveries.clear());
            sync.retain(BuildGrowthAudienceTest::authorized);
            long previousRevision = sync.revision();
            time += 200;
            sync.publish(cities, time, (session, viewId, data) -> {
                Player player = session.player();
                assertSame(player.session, session, "delivered to obsolete server player");
                player.deliveries.add(new Delivery(player.connection, viewId, data));
            });
            if (previousRevision != sync.revision()) {
                lastPublishedTime = time;
            }
            var sorted = cities.stream().sorted(Comparator.comparingInt(BuildGrowth.City::cityId)).toList();
            Traffic stageTotal = ZERO;
            for (Player player : players) {
                boolean baseline = baselines.contains(player.id);
                int parts = 0;
                if (baseline) {
                    parts = Math.max(1, Math.ceilDiv(cities.size(), 128));
                } else if (deltas.contains(player.id)) {
                    parts = 1;
                }
                Traffic row = player.consume(sorted, parts, baseline, sync.revision(), lastPublishedTime, stage);
                print(stage, Integer.toString(player.id), row);
                stageTotal = stageTotal.plus(row);
            }
            print(stage, "all", stageTotal);
        }

        void printTotals() {
            Traffic all = ZERO;
            for (Player player : players) {
                print("all", Integer.toString(player.id), player.total);
                all = all.plus(player.total);
            }
            print("all", "all", all);
        }

        private void print(String stage, String player, Traffic row) {
            System.out.printf("growth-audience,%d,%s,%s,%d,%d,%d,%d,%d,%d%n", players.size(),
                    stage, player, row.requests(), row.requestBytes(), row.deliveries(), row.bodyBytes(),
                    row.payloadBytes(), row.zlibOrRawBytes());
        }
    }

    private static Traffic measure(Delivery delivery) throws IOException {
        // BuildGrowthPayload.STREAM_CODEC writes VarLong(viewId), VarInt(length), then the body.
        var packet = new ByteArrayOutputStream();
        writeVarNumber(packet, delivery.viewId());
        writeVarNumber(packet, delivery.data().length);
        packet.writeBytes(delivery.data());
        int payloadBytes = packet.size();
        int zlibOrRaw = payloadBytes;
        if (payloadBytes >= COMPRESSION_THRESHOLD) {
            var compressed = new ByteArrayOutputStream();
            try (var zlib = new DeflaterOutputStream(compressed)) {
                packet.writeTo(zlib);
            }
            zlibOrRaw = compressed.size();
        }
        return new Traffic(0, 0, 1, delivery.data().length, payloadBytes, zlibOrRaw);
    }

    private static void writeVarNumber(ByteArrayOutputStream output, long number) {
        while ((number & ~127L) != 0) {
            output.write((int) (number & 127L) | 128);
            number >>>= 7;
        }
        output.write((int) number);
    }

    private record Traffic(long requests, long requestBytes, long deliveries, long bodyBytes,
                           long payloadBytes, long zlibOrRawBytes) {
        Traffic plus(Traffic other) {
            return new Traffic(requests + other.requests, requestBytes + other.requestBytes,
                    deliveries + other.deliveries, bodyBytes + other.bodyBytes, payloadBytes + other.payloadBytes,
                    zlibOrRawBytes + other.zlibOrRawBytes);
        }
    }
}
