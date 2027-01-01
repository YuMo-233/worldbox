package com.yumo233.worldbox.net;

import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.CityTrend;

import net.minecraft.network.FriendlyByteBuf;
import net.minecraft.network.codec.StreamCodec;
import net.minecraft.network.protocol.common.custom.CustomPacketPayload;
import net.minecraft.resources.ResourceLocation;

/** 查询本国城市最近若干个结算日。cityId 为 0 时查询本国所有城市。 */
record CityTrendRequest(UUID gameId, int round, long requestId, int cityId, int days)
        implements CustomPacketPayload {
    static final Type<CityTrendRequest> TYPE =
            new Type<>(ResourceLocation.fromNamespaceAndPath(WorldBoxMod.MODID, "city_trend_request"));
    static final StreamCodec<FriendlyByteBuf, CityTrendRequest> STREAM_CODEC =
            StreamCodec.of(CityTrendRequest::write, CityTrendRequest::read);

    @Override public Type<CityTrendRequest> type() { return TYPE; }

    static boolean validQuery(int cityId, int days) {
        return cityId >= 0 && days >= 1 && days <= CityTrend.HISTORY_DAYS;
    }

    private static void write(FriendlyByteBuf buf, CityTrendRequest payload) {
        buf.writeUUID(payload.gameId);
        buf.writeVarInt(payload.round);
        buf.writeVarLong(payload.requestId);
        buf.writeVarInt(payload.cityId);
        buf.writeVarInt(payload.days);
    }

    private static CityTrendRequest read(FriendlyByteBuf buf) {
        return new CityTrendRequest(buf.readUUID(), buf.readVarInt(), buf.readVarLong(),
                buf.readVarInt(), buf.readVarInt());
    }
}
