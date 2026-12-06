package com.yumo233.worldbox.net;

import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * item 97 的网络包登记：只登记「清空事件日志面板」这一个无数据包。
 *
 * <p>为什么要单独一个类：快照那条链路的登记写在 {@code far/WorldBoxNetwork} 里，
 * 而 {@code far/**} 这一批有人在改、本轮不许碰，所以走另一个 {@code event.registrar(版本)}
 * 挂在 {@code WorldBoxMod} 的 mod 总线上（同一个 mod 允许多个 registrar，各报各的版本）。</p>
 */
public final class EventLogNetwork {

    /** 这个 registrar 的协议版本；包结构变了就 +1。 */
    private static final String VERSION = "1";

    private EventLogNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
                .playToClient(
                        LogClearPayload.TYPE,
                        LogClearPayload.STREAM_CODEC,
                        EventLogNetwork::handleClear);
    }

    /** 网络线程：只置标记，渲染帧里由 {@code EventLogPanel} 取走。 */
    private static void handleClear(LogClearPayload payload, IPayloadContext context) {
        LogClearPayload.offer();
    }
}