package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import java.util.Set;
import java.util.UUID;
import java.util.function.Consumer;

import com.yumo233.worldbox.sim.Mission;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

class MissionNetworkTest {

    private static final UUID VIEWER = new UUID(1, 2);
    private static final UUID SCOPE = new UUID(3, 4);
    private static final UUID GAME = new UUID(7, 8);

    @Test
    void codecsKeepRequestIdsSignedCoordinatesAndPrivateProgress() {
        long requestId = 1L << 40;
        roundTrip(MissionActionPayload.STREAM_CODEC, MissionActionPayload.create(SCOPE, requestId,
                Mission.Type.POPULATION_REVIEW, 3, -1, -1, 90));
        for (MissionActionPayload.Kind kind : MissionActionPayload.Kind.values()) {
            if (kind != MissionActionPayload.Kind.CREATE) {
                roundTrip(MissionActionPayload.STREAM_CODEC, MissionActionPayload.change(SCOPE, requestId,
                        kind, 42, kind == MissionActionPayload.Kind.ADJUST ? 120 : 0));
            }
        }
        Mission mission = mission(Mission.State.NEEDS_REVIEW, 9);
        roundTrip(MissionViewPayload.STREAM_CODEC, new MissionViewPayload(VIEWER, SCOPE, GAME, 2,
                List.of(mission), Set.of(mission.id())));
        roundTrip(MissionViewPayload.STREAM_CODEC, MissionViewPayload.closed(VIEWER));
        roundTrip(MissionReceiptPayload.STREAM_CODEC,
                new MissionReceiptPayload(VIEWER, SCOPE, requestId, false, 0, "道路不通，稍后可重试"));
    }

    @Test
    void codecsRejectUnknownOperationsAndOversizedViews() {
        withBuffer(buf -> {
            buf.writeUUID(SCOPE);
            buf.writeVarLong(1);
            buf.writeVarInt(99);
            assertThrows(DecoderException.class, () -> MissionActionPayload.STREAM_CODEC.decode(buf));
        });
        withBuffer(buf -> {
            buf.writeUUID(VIEWER);
            buf.writeUUID(SCOPE);
            buf.writeUUID(GAME);
            buf.writeVarInt(2);
            buf.writeVarInt(MissionViewPayload.MAX_MISSIONS + 1);
            assertThrows(DecoderException.class, () -> MissionViewPayload.STREAM_CODEC.decode(buf));
        });
    }

    @Test
    void aReconnectedOrNewRoundSessionRejectsPreviousScopeAndReplay() {
        MissionServer.Session oldSession = new MissionServer.Session(GAME, 2);
        UUID oldScope = oldSession.update(VIEWER, List.of()).scope();
        MissionActionPayload oldRequest = MissionActionPayload.change(oldScope, 1,
                MissionActionPayload.Kind.DISPATCH, 42, 0);
        assertTrue(oldSession.accept(oldRequest));
        assertFalse(oldSession.accept(oldRequest));

        MissionServer.Session newSession = new MissionServer.Session(GAME, 3);
        UUID newScope = newSession.update(VIEWER, List.of()).scope();
        assertFalse(newSession.accept(oldRequest));
        assertTrue(newSession.accept(MissionActionPayload.change(newScope, 1,
                MissionActionPayload.Kind.DISPATCH, 42, 0)));
    }

    @Test
    void serverSuppressesCommandEchoAndSendsOnlyLaterProgress() {
        MissionServer.Session session = new MissionServer.Session(GAME, 2);
        Mission active = mission(Mission.State.ACTIVE, 1);
        Mission ready = mission(Mission.State.NEEDS_REVIEW, 2);
        Mission sent = mission(Mission.State.EN_ROUTE, 3);
        Mission finished = mission(Mission.State.COMPLETED, 4);
        assertEquals(Set.of(), session.update(VIEWER, List.of(active)).reportIds());
        assertEquals(Set.of(ready.id()), session.update(VIEWER, List.of(ready)).reportIds());
        session.acknowledge(sent);
        assertEquals(Set.of(), session.update(VIEWER, List.of(sent)).reportIds());
        assertEquals(Set.of(finished.id()), session.update(VIEWER, List.of(finished)).reportIds());
        assertNull(session.update(VIEWER, List.of(finished)));
    }

    @Test
    void trackedManualDepartureDoesNotRepeatItsCommandResponse() {
        MissionServer.Session session = new MissionServer.Session(GAME, 2);
        session.update(VIEWER, List.of());
        var departure = new Mission(42, 7, Mission.Type.EXPANSION, Mission.State.EN_ROUTE,
                3, 10, 20, 0, 5, 1, "开拓队已出发");
        assertEquals(Set.of(), session.update(VIEWER, List.of(departure)).reportIds());
        var arrival = new Mission(42, 7, Mission.Type.EXPANSION, Mission.State.COMPLETED,
                3, 10, 20, 0, 5, 2, "已建城");
        assertEquals(Set.of(42), session.update(VIEWER, List.of(arrival)).reportIds());
    }

    @Test
    void clientDiscardsOldReceiptsAndPendingReportsWhenTheScopeChanges() {
        MissionClientCache cache = new MissionClientCache();
        Mission ready = mission(Mission.State.NEEDS_REVIEW, 2);
        var snapshot = new MissionViewPayload(VIEWER, SCOPE, GAME, 2, List.of(ready), Set.of(ready.id()));
        var receipt = new MissionReceiptPayload(VIEWER, SCOPE, 1, true, ready.id(), "已记录");
        cache.receive(snapshot);
        cache.receive(snapshot);
        assertEquals(ready, cache.pollReport());
        assertNull(cache.pollReport());
        cache.receive(receipt);
        assertEquals(receipt, cache.pollReceipt());
        cache.receive(receipt);
        Mission sent = mission(Mission.State.EN_ROUTE, 3);
        cache.receive(new MissionViewPayload(VIEWER, SCOPE, GAME, 2, List.of(sent), Set.of(sent.id())));

        UUID newScope = new UUID(5, 6);
        cache.receive(new MissionViewPayload(VIEWER, newScope, GAME, 3, List.of(), Set.of()));
        cache.receive(receipt);
        assertEquals(newScope, cache.view().scope());
        assertNull(cache.pollReceipt());
        assertNull(cache.pollReport());
        cache.receiveGameState(GAME, 3, true);
        assertEquals(newScope, cache.view().scope());
        cache.receiveGameState(GAME, 4, true);
        assertNull(cache.view());
        cache.receive(new MissionViewPayload(VIEWER, newScope, GAME, 4, List.of(), Set.of()));
        cache.receive(MissionViewPayload.closed(VIEWER));
        assertNull(cache.view());
    }

    private static Mission mission(Mission.State state, long revision) {
        return new Mission(42, 7, Mission.Type.POPULATION_REVIEW, state, 3, -1, -1, 90, 0, revision, "委托进展");
    }

    private static <T> void roundTrip(StreamCodec<FriendlyByteBuf, T> codec, T expected) {
        withBuffer(buf -> {
            codec.encode(buf, expected);
            assertEquals(expected, codec.decode(buf));
            assertEquals(0, buf.readableBytes());
        });
    }

    private static void withBuffer(Consumer<FriendlyByteBuf> action) {
        var buf = new FriendlyByteBuf(Unpooled.buffer());
        try {
            action.accept(buf);
        } finally {
            buf.release();
        }
    }
}
