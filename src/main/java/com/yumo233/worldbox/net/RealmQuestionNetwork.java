package com.yumo233.worldbox.net;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;

/** 王国请示的可选网络通道。 */
public final class RealmQuestionNetwork {
    private RealmQuestionNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar("1").optional()
                .playToServer(RealmQuestionActionPayload.TYPE, RealmQuestionActionPayload.STREAM_CODEC,
                        (payload, context) -> {
                            var connection = context.connection();
                            context.enqueueWork(() -> {
                                if (context.player() instanceof ServerPlayer player) {
                                    RealmQuestionServer.receive(player, connection, payload);
                                }
                            });
                        })
                .playToClient(RealmQuestionViewPayload.TYPE, RealmQuestionViewPayload.STREAM_CODEC,
                        (payload, context) -> {
                            var connection = context.connection();
                            context.enqueueWork(() -> RealmQuestionClient.receive(payload, connection));
                        });
    }
}
