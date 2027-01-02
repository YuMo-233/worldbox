package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

import java.util.List;
import java.util.UUID;
import java.util.function.Consumer;

import io.netty.buffer.Unpooled;
import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import org.junit.jupiter.api.Test;

class TrialCodecTest {
    private static final UUID HOST = new UUID(12, 34);
    private static final UUID GUEST = new UUID(56, 78);
    private static final long ROUND = 1L << 40;
    private static final int BLUE = 0xFF1776CC;
    private static final int RED = 0xFFC04820;

    @Test
    void allActionsRoundTrip() {
        List<TrialAction> actions = List.of(
                TrialAction.start(),
                TrialAction.chooseRole(ROUND, TrialView.Role.PARTICIPANT),
                TrialAction.moveToSpectator(ROUND, GUEST),
                TrialAction.updateProfile(ROUND, "青岚国", "海门城", BLUE),
                TrialAction.chooseStart(ROUND, "西岸-3"),
                TrialAction.requestSwap(ROUND, GUEST),
                TrialAction.setReady(ROUND, true),
                TrialAction.setReady(ROUND, false),
                TrialAction.cancel(ROUND));
        for (TrialAction action : actions) {
            roundTrip(TrialAction.STREAM_CODEC, action);
        }
    }

    @Test
    void fullViewRoundTripsWithCoordinatesSeatColorsSwapsCountdownAndAiCapacity() {
        List<TrialView.Player> players = List.of(
                new TrialView.Player(HOST, "房主", TrialView.Role.PARTICIPANT, "青岚国", "海门城", BLUE, "西岸-3", true, GUEST),
                new TrialView.Player(GUEST, "来客", TrialView.Role.SPECTATOR, "", "", 0, null, false, null));
        List<TrialView.Start> starts = List.of(
                new TrialView.Start("西岸-3", -120, 340),
                new TrialView.Start("东谷-5", 128, -48));
        TrialView view = new TrialView(ROUND, TrialView.Phase.COUNTDOWN, GUEST, HOST, players, starts,
                List.of(BLUE, RED), 3, 8, 2, 3, "请准备");
        roundTrip(TrialView.STREAM_CODEC, view);
    }

    @Test
    void closedViewCanOmitRoundAndHostWhenStartIsDenied() {
        TrialView view = new TrialView(0, TrialView.Phase.CLOSED, GUEST, null, List.of(), List.of(), List.of(),
                0, "请由房主发起");
        roundTrip(TrialView.STREAM_CODEC, view);
    }

    @Test
    void rejectsUnknownActionAndMissingRound() {
        withBuffer(buf -> {
            buf.writeVarInt(100);
            assertThrows(DecoderException.class, () -> TrialAction.STREAM_CODEC.decode(buf));
        });
        withBuffer(buf -> {
            buf.writeEnum(TrialAction.Kind.SET_READY);
            buf.writeVarLong(0);
            buf.writeBoolean(true);
            assertThrows(DecoderException.class, () -> TrialAction.STREAM_CODEC.decode(buf));
        });
    }

    @Test
    void rejectsOversizeRosterBeforeReadingMembers() {
        withBuffer(buf -> {
            buf.writeVarLong(ROUND);
            buf.writeEnum(TrialView.Phase.ROLES);
            buf.writeUUID(GUEST);
            buf.writeNullable(HOST, (buffer, id) -> buffer.writeUUID(id));
            buf.writeVarInt(0);
            buf.writeUtf("");
            buf.writeVarInt(0);
            buf.writeVarInt(0);
            buf.writeVarInt(12);
            buf.writeVarInt(Integer.MAX_VALUE);
            assertThrows(DecoderException.class, () -> TrialView.STREAM_CODEC.decode(buf));
        });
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
