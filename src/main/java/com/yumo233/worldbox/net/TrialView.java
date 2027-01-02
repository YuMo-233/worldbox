package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.BiConsumer;
import java.util.function.Function;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.game.RealmMapPreset;
import com.yumo233.worldbox.game.TrialLobby;

import io.netty.handler.codec.DecoderException;
import io.netty.handler.codec.EncoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 服务端为每个收件人发送的完整试玩报名状态。 */
public record TrialView(long roundId, Phase phase, UUID viewerId, UUID hostId,
        List<Player> players, List<Start> starts, List<Integer> flagColors, int countdownSeconds,
        int requestedAiNeighbors, int aiNeighbors, int participantLimit, String message) implements CustomPacketPayload {

    public static final Type<TrialView> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "trial_view"));
    public static final StreamCodec<FriendlyByteBuf, TrialView> STREAM_CODEC =
            StreamCodec.of(TrialView::write, TrialView::read);

    static final int NAME_LIMIT = 64;
    static final int START_ID_LIMIT = 128;
    static final int MESSAGE_LIMIT = 256;
    private static final int PLAYER_LIMIT = 1024;
    private static final int START_LIMIT = 1024;
    private static final int COLOR_LIMIT = 256;

    public enum Phase { ROLES, CAPITALS, COUNTDOWN, STARTING, STARTED, CLOSED }

    public enum Role { UNDECIDED, PARTICIPANT, SPECTATOR }

    /** flagColor 为 ARGB，0 表示未选。startId 和 swapTargetId 未选时为 null。 */
    public record Player(UUID id, String playerName, Role role, String nationName, String capitalName,
            int flagColor, String startId, boolean ready, UUID swapTargetId) {}

    public record Start(String id, int x, int z) {}

    public TrialView(long roundId, Phase phase, UUID viewerId, UUID hostId, List<Player> players,
                     List<Start> starts, List<Integer> flagColors, int countdownSeconds, String message) {
        this(roundId, phase, viewerId, hostId, players, starts, flagColors, countdownSeconds,
                0, 0, phase == Phase.CLOSED ? 0 : TrialLobby.MAX_PARTICIPANTS, message);
    }

    public TrialView {
        players = List.copyOf(players);
        starts = List.copyOf(starts);
        flagColors = List.copyOf(flagColors);
    }

    @Override
    public Type<TrialView> type() {
        return TYPE;
    }

    private static void write(FriendlyByteBuf buf, TrialView view) {
        buf.writeVarLong(view.roundId());
        buf.writeEnum(view.phase());
        buf.writeUUID(view.viewerId());
        buf.writeNullable(view.hostId(), (buffer, id) -> buffer.writeUUID(id));
        buf.writeVarInt(view.countdownSeconds());
        buf.writeUtf(view.message(), MESSAGE_LIMIT);
        buf.writeVarInt(view.requestedAiNeighbors());
        buf.writeVarInt(view.aiNeighbors());
        buf.writeVarInt(view.participantLimit());
        writeList(buf, view.players(), PLAYER_LIMIT, TrialView::writePlayer);
        writeList(buf, view.starts(), START_LIMIT, TrialView::writeStart);
        writeList(buf, view.flagColors(), COLOR_LIMIT, FriendlyByteBuf::writeInt);
    }

    private static TrialView read(FriendlyByteBuf buf) {
        long roundId = buf.readVarLong();
        Phase phase = TrialAction.readEnum(buf, Phase.class);
        UUID viewer = buf.readUUID();
        UUID host = buf.readNullable(buffer -> buffer.readUUID());
        int countdown = buf.readVarInt();
        if (roundId < 0 || (phase != Phase.CLOSED && (roundId == 0 || host == null))) {
            throw new DecoderException("试玩状态的轮次或房主无效");
        }
        if (countdown < 0 || countdown > 3 || (phase != Phase.COUNTDOWN && countdown != 0)) {
            throw new DecoderException("试玩倒数无效：" + countdown);
        }
        String message = buf.readUtf(MESSAGE_LIMIT);
        int requestedAi = buf.readVarInt();
        int actualAi = buf.readVarInt();
        int capacity = buf.readVarInt();
        if (!RealmMapPreset.validAiNeighbors(requestedAi) || actualAi < 0 || actualAi > requestedAi
                || capacity < 0 || capacity > TrialLobby.MAX_PARTICIPANTS
                || (phase == Phase.CLOSED ? capacity != 0 || requestedAi != 0 : capacity == 0 || actualAi >= capacity)) {
            throw new DecoderException("试玩席位数量无效");
        }
        List<Player> players = readList(buf, PLAYER_LIMIT, TrialView::readPlayer);
        List<Start> starts = readList(buf, START_LIMIT, TrialView::readStart);
        List<Integer> colors = readList(buf, COLOR_LIMIT, FriendlyByteBuf::readInt);
        return new TrialView(roundId, phase, viewer, host, players, starts, colors, countdown,
                requestedAi, actualAi, capacity, message);
    }

    private static void writePlayer(FriendlyByteBuf buf, Player player) {
        buf.writeUUID(player.id());
        buf.writeUtf(player.playerName(), NAME_LIMIT);
        buf.writeEnum(player.role());
        buf.writeUtf(player.nationName(), NAME_LIMIT);
        buf.writeUtf(player.capitalName(), NAME_LIMIT);
        buf.writeInt(player.flagColor());
        buf.writeNullable(player.startId(), (output, id) -> output.writeUtf(id, START_ID_LIMIT));
        buf.writeBoolean(player.ready());
        buf.writeNullable(player.swapTargetId(), (buffer, id) -> buffer.writeUUID(id));
    }

    private static Player readPlayer(FriendlyByteBuf buf) {
        return new Player(buf.readUUID(), buf.readUtf(NAME_LIMIT), TrialAction.readEnum(buf, Role.class),
                buf.readUtf(NAME_LIMIT), buf.readUtf(NAME_LIMIT), buf.readInt(),
                buf.readNullable(input -> input.readUtf(START_ID_LIMIT)), buf.readBoolean(),
                buf.readNullable(buffer -> buffer.readUUID()));
    }

    private static void writeStart(FriendlyByteBuf buf, Start start) {
        buf.writeUtf(start.id(), START_ID_LIMIT);
        buf.writeInt(start.x());
        buf.writeInt(start.z());
    }

    private static Start readStart(FriendlyByteBuf buf) {
        return new Start(buf.readUtf(START_ID_LIMIT), buf.readInt(), buf.readInt());
    }

    private static <T> void writeList(FriendlyByteBuf buf, List<T> values, int limit,
            BiConsumer<FriendlyByteBuf, T> writeElement) {
        if (values.size() > limit) {
            throw new EncoderException("试玩列表过长：" + values.size());
        }
        buf.writeVarInt(values.size());
        for (T value : values) {
            writeElement.accept(buf, value);
        }
    }

    private static <T> List<T> readList(FriendlyByteBuf buf, int limit, Function<FriendlyByteBuf, T> readElement) {
        int size = buf.readVarInt();
        if (size < 0 || size > limit) {
            throw new DecoderException("试玩列表长度无效：" + size);
        }
        List<T> values = new ArrayList<>(size);
        for (int i = 0; i < size; i++) {
            values.add(readElement.apply(buf));
        }
        return values;
    }
}