package com.yumo233.worldbox.net;

import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Mission;

import io.netty.handler.codec.DecoderException;
import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 客户端的委托操作。玩家和王国由服务端连接确定。 */
public record MissionActionPayload(UUID scope, long requestId, Kind kind, Mission.Type missionType,
                                   int missionId, int cityId, int x, int z, int threshold)
        implements CustomPacketPayload {

    public enum Kind { CREATE, PAUSE, RESUME, CANCEL, ADJUST, DISPATCH }

    public static final Type<MissionActionPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "mission_action"));
    public static final StreamCodec<FriendlyByteBuf, MissionActionPayload> STREAM_CODEC =
            StreamCodec.of(MissionActionPayload::write, MissionActionPayload::read);

    public static MissionActionPayload create(UUID scope, long requestId, Mission.Type type,
                                              int cityId, int x, int z, int threshold) {
        return new MissionActionPayload(scope, requestId, Kind.CREATE, type, 0, cityId, x, z, threshold);
    }

    public static MissionActionPayload change(UUID scope, long requestId, Kind kind, int id, int threshold) {
        return new MissionActionPayload(scope, requestId, kind, null, id, 0, 0, 0, threshold);
    }

    @Override
    public Type<MissionActionPayload> type() {
        return TYPE;
    }

    private static void write(FriendlyByteBuf buf, MissionActionPayload payload) {
        buf.writeUUID(payload.scope);
        buf.writeVarLong(payload.requestId);
        buf.writeEnum(payload.kind);
        if (payload.kind == Kind.CREATE) {
            buf.writeEnum(payload.missionType);
            buf.writeVarInt(payload.cityId);
            buf.writeVarInt(payload.x);
            buf.writeVarInt(payload.z);
            buf.writeVarInt(payload.threshold);
        } else {
            buf.writeVarInt(payload.missionId);
            if (payload.kind == Kind.ADJUST) {
                buf.writeVarInt(payload.threshold);
            }
        }
    }

    private static MissionActionPayload read(FriendlyByteBuf buf) {
        UUID scope = buf.readUUID();
        long requestId = buf.readVarLong();
        if (requestId <= 0) {
            throw new DecoderException("无效的委托请求编号");
        }
        Kind kind = MissionViewPayload.readEnum(buf, Kind.class);
        if (kind == Kind.CREATE) {
            return create(scope, requestId, MissionViewPayload.readEnum(buf, Mission.Type.class),
                    buf.readVarInt(), buf.readVarInt(), buf.readVarInt(), buf.readVarInt());
        }
        int missionId = buf.readVarInt();
        int threshold = kind == Kind.ADJUST ? buf.readVarInt() : 0;
        return change(scope, requestId, kind, missionId, threshold);
    }
}
