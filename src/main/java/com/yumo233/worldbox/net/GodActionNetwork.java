package com.yumo233.worldbox.net;

import com.yumo233.worldbox.god.GodActionService;

import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 上帝面板的网络包登记（客户端按钮 → 服务端动作，服务端动作 → 面板回话）。
 *
 * <p>跟 {@link EventLogNetwork} / {@link DiplomacyNetwork} 一样单开一个 {@code registrar}，
 * 不动 {@code far/WorldBoxNetwork} 那条老链路。协议版本 {@value #VERSION}：包结构变了就 +1。</p>
 *
 * <p>处理一律先 {@code enqueueWork} 回服务端主线程 —— 网络线程不能碰世界（改方块 / 动模拟）。</p>
 */
public final class GodActionNetwork {

    /** 这个 registrar 的协议版本；包结构变了就 +1（Item 299 加了光标落点 → 2，Item 313 加了笔刷 → 3）。 */
    private static final String VERSION = "3";

    private GodActionNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
                // 面板按钮（客户端 → 服务端）
                .playToServer(
                        GodActionPayload.TYPE,
                        GodActionPayload.STREAM_CODEC,
                        GodActionNetwork::handleAction)
                // 执行结果（服务端 → 客户端）：沙盘里聊天层是关的，这行是面板唯一回话通道
                .playToClient(
                        GodActionResultPayload.TYPE,
                        GodActionResultPayload.STREAM_CODEC,
                        GodActionNetwork::handleResult);
    }

    /** 面板按钮：切回服务端主线程再动世界，然后把结果推回同一个玩家。 */
    private static void handleAction(GodActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            // 落点照旧分两条路：没带落点的能力不能被塞一个 (0,0) 的假目标；
            // 笔刷一路带到服务层再由 GodBrush 收口，这里不做任何「信任客户端」的裁剪。
            GodActionService.Result result = payload.hasPoint()
                    ? GodActionService.apply(player, payload.action(), payload.x(), payload.z(),
                            payload.radius(), payload.amount(), payload.element())
                    : GodActionService.apply(player, payload.action(), null,
                            payload.radius(), payload.amount(), payload.element());
            PacketDistributor.sendToPlayer(player, new GodActionResultPayload(result.message(), result.ok()));
        });
    }

    /** 结果包：网络线程只丢进待取槽，渲染帧由 {@code GodPanel} 取走。 */
    private static void handleResult(GodActionResultPayload payload, IPayloadContext context) {
        GodActionResultPayload.offer(payload);
    }
}
