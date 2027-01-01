package com.yumo233.worldbox.net;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 城市趋势仅在客户端发出查询时传输。 */
public final class CityTrendNetwork {
    private CityTrendNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional()
                .playToServer(CityTrendRequest.TYPE, CityTrendRequest.STREAM_CODEC, (payload, context) -> {
                    var connection = context.connection();
                    context.enqueueWork(() -> {
                        if (context.player() instanceof ServerPlayer player) {
                            CityTrendServer.receive(player, connection, payload);
                        }
                    });
                })
                .playToClient(CityTrendPayload.TYPE, CityTrendPayload.STREAM_CODEC, (payload, context) -> {
                    var connection = context.connection();
                    context.enqueueWork(() -> CityTrendClient.receive(payload, connection));
                });
    }
}
