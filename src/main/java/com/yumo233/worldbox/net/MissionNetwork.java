package com.yumo233.worldbox.net;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 持续委托使用独立的可选网络通道。 */
public final class MissionNetwork {

    private MissionNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional()
                .playToServer(MissionActionPayload.TYPE, MissionActionPayload.STREAM_CODEC, (payload, context) -> {
                    var connection = context.connection();
                    context.enqueueWork(() -> {
                        if (context.player() instanceof ServerPlayer player) {
                            MissionServer.receive(player, connection, payload);
                        }
                    });
                })
                .playToClient(MissionViewPayload.TYPE, MissionViewPayload.STREAM_CODEC, (payload, context) -> {
                    var connection = context.connection();
                    context.enqueueWork(() -> MissionClient.receive(payload, connection));
                })
                .playToClient(MissionReceiptPayload.TYPE, MissionReceiptPayload.STREAM_CODEC, (payload, context) -> {
                    var connection = context.connection();
                    context.enqueueWork(() -> MissionClient.receive(payload, connection));
                });
    }
}
