package com.yumo233.worldbox.net;

import com.yumo233.worldbox.client.ui.HelpPanel;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 帮助面板的通道（Item 651）：服务端敲 {@code /worldbox help} 后，把整段正文推给客户端开面板。
 *
 * <p>处理只做一件事：{@code enqueueWork} 挪到客户端主线程后开 {@link HelpPanel}。
 * 为什么不在网络线程直接开：{@code Minecraft.setScreen} 必须在主线程，
 * 网络线程碰客户端渲染状态是崩盘级的错误。面板常驻、自行滚动，玩家按 Esc 关，
 * 不再吃 Item 255 回执那条「最多 3 条 / 6.8 秒消失」的截断。</p>
 */
public final class HelpNetwork {

    private static final String VERSION = "1";

    private HelpNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION).playToClient(
                HelpPayload.TYPE,
                HelpPayload.STREAM_CODEC,
                HelpNetwork::handleHelp);
    }

    private static void handleHelp(HelpPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> HelpPanel.open(payload.text()));
    }
}
