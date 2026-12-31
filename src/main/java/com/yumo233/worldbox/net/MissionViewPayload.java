package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;
import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Mission;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 私有委托快照。报告标记只附在本次需要主动提示的记录上。 */
public record MissionViewPayload(UUID viewerId, UUID scope, UUID gameId, int round,
                                 List<Mission> missions, Set<Integer> reportIds)
        implements CustomPacketPayload {

    static final UUID CLOSED = new UUID(0, 0);
    static final int MAX_MISSIONS = Mission.MAX_PER_POLITY;
    static final int MAX_TEXT = 256;

    public static final Type<MissionViewPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "mission_view"));
    public static final StreamCodec<FriendlyByteBuf, MissionViewPayload> STREAM_CODEC =
            StreamCodec.of(MissionViewPayload::write, MissionViewPayload::read);

    @Override public Type<MissionViewPayload> type() { return TYPE; }

    public MissionViewPayload {
        missions = List.copyOf(missions);
        reportIds = Set.copyOf(reportIds);
    }

    static MissionViewPayload closed(UUID viewerId) {
        return new MissionViewPayload(viewerId, CLOSED, CLOSED, 0, List.of(), Set.of());
    }

    private static void write(FriendlyByteBuf buf, MissionViewPayload payload) {
        buf.writeUUID(payload.viewerId);
        buf.writeUUID(payload.scope);
        buf.writeUUID(payload.gameId);
        buf.writeVarInt(payload.round);
        buf.writeVarInt(payload.missions.size());
        for (Mission mission : payload.missions) {
            buf.writeVarInt(mission.id());
            buf.writeVarInt(mission.polityId());
            buf.writeEnum(mission.type());
            buf.writeEnum(mission.state());
            buf.writeVarInt(mission.cityId());
            buf.writeVarInt(mission.x());
            buf.writeVarInt(mission.z());
            buf.writeVarInt(mission.threshold());
            buf.writeVarInt(mission.armyId());
            buf.writeVarLong(mission.revision());
            buf.writeUtf(limitText(mission.report()), MAX_TEXT);
            buf.writeBoolean(payload.reportIds.contains(mission.id()));
        }
    }

    private static MissionViewPayload read(FriendlyByteBuf buf) {
        UUID viewer = buf.readUUID();
        UUID scope = buf.readUUID();
        UUID gameId = buf.readUUID();
        int round = buf.readVarInt();
        int count = buf.readVarInt();
        if (count < 0 || count > MAX_MISSIONS || (CLOSED.equals(scope) && count != 0)) {
            throw new DecoderException("无效的委托列表长度");
        }
        List<Mission> missions = new ArrayList<>(count);
        Set<Integer> reportIds = new LinkedHashSet<>();
        for (int i = 0; i < count; i++) {
            Mission mission = new Mission(buf.readVarInt(), buf.readVarInt(),
                    readEnum(buf, Mission.Type.class), readEnum(buf, Mission.State.class),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt(),
                    buf.readVarLong(), buf.readUtf(MAX_TEXT));
            missions.add(mission);
            if (buf.readBoolean()) {
                reportIds.add(mission.id());
            }
        }
        return new MissionViewPayload(viewer, scope, gameId, round, missions, reportIds);
    }

    static String limitText(String text) {
        if (text == null) return "";
        if (text.length() <= MAX_TEXT) return text;
        int end = Character.isHighSurrogate(text.charAt(MAX_TEXT - 1)) ? MAX_TEXT - 1 : MAX_TEXT;
        return text.substring(0, end);
    }

    static <E extends Enum<E>> E readEnum(FriendlyByteBuf buf, Class<E> type) {
        int id = buf.readVarInt();
        E[] values = type.getEnumConstants();
        if (id < 0 || id >= values.length) {
            throw new DecoderException("无效的委托枚举 " + type.getSimpleName());
        }
        return values[id];
    }
}
