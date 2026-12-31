package com.yumo233.worldbox.net;

import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 针对一次客户端操作的回执，和主动进展回报分别排队。 */
public record MissionReceiptPayload(UUID viewerId, UUID scope, long requestId, boolean ok, int missionId,
                                    String message) implements CustomPacketPayload {

    public static final Type<MissionReceiptPayload> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "mission_receipt"));
    public static final StreamCodec<FriendlyByteBuf, MissionReceiptPayload> STREAM_CODEC = StreamCodec.of(
            (buf, payload) -> {
                buf.writeUUID(payload.viewerId);
                buf.writeUUID(payload.scope);
                buf.writeVarLong(payload.requestId);
                buf.writeBoolean(payload.ok);
                buf.writeVarInt(payload.missionId);
                buf.writeUtf(MissionViewPayload.limitText(payload.message), MissionViewPayload.MAX_TEXT);
            },
            buf -> new MissionReceiptPayload(buf.readUUID(), buf.readUUID(), buf.readVarLong(),
                    buf.readBoolean(), buf.readVarInt(), buf.readUtf(MissionViewPayload.MAX_TEXT)));

    @Override
    public Type<MissionReceiptPayload> type() {
        return TYPE;
    }
}
