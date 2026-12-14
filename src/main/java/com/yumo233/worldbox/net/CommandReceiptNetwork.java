package com.yumo233.worldbox.net;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.registration.PayloadRegistrar;

/** 命令回执通道（Item 255）的注册入口。 */
public final class CommandReceiptNetwork {

    private static final String VERSION = "1";

    private CommandReceiptNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        PayloadRegistrar registrar = event.registrar(VERSION);
        registrar.playToClient(
                CommandReceiptPayload.TYPE,
                CommandReceiptPayload.STREAM_CODEC,
                (payload, context) -> context.enqueueWork(() -> CommandReceiptPayload.offer(payload)));
    }
}
