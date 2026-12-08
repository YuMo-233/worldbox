package com.yumo233.worldbox.net;

import com.yumo233.worldbox.game.GameService;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 外交面板的网络包登记（客户端 ↔ 服务端）。
 *
 * <p>跟 {@link GameSetupNetwork} 一样单开一个 {@code registrar}，不动 {@code far/WorldBoxNetwork}
 * 那条老链路。协议版本 {@value #VERSION}：包结构变了就 +1。</p>
 */
public final class DiplomacyNetwork {

    private static final String VERSION = "1";

    private DiplomacyNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
                // 面板动作（客户端 → 服务端）：列信箱 / 发信 / 答复 / 列联盟
                .playToServer(
                        DiplomacyActionPayload.TYPE,
                        DiplomacyActionPayload.STREAM_CODEC,
                        DiplomacyNetwork::handleAction)
                // 面板状态（服务端 → 客户端）：信箱 / 我发出的 / 联盟与停战 / 回执
                .playToClient(
                        DiplomacyViewPayload.TYPE,
                        DiplomacyViewPayload.STREAM_CODEC,
                        DiplomacyNetwork::handleView);
    }

    /** 面板按钮：切回服务端主线程再动模拟（网络线程不能碰世界）。 */
    private static void handleAction(DiplomacyActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            GameService.Outcome outcome = dispatch(player, payload);
            if (!outcome.message().isBlank()) {
                player.displayClientMessage(Component.literal(outcome.message()), false);
            }
            // 不管成没成都推一份：失败要让人看到原因，成功要让两边看到新状态。
            DiplomacyService.pushTo(player, outcome.message());
        });
    }

    /** 状态包：网络线程只丢进 inbox，渲染帧再取。 */
    private static void handleView(DiplomacyViewPayload payload, IPayloadContext context) {
        DiplomacyInbox.offer(payload);
    }

    /**
     * 动作分派：面板按钮的唯一落点（也是 GameTest 走的同一条路）。
     *
     * <p>服务端只认 {@code player} 自己的王国 —— 包里没有任何「以谁的名义」字段。</p>
     */
    public static GameService.Outcome dispatch(ServerPlayer player, DiplomacyActionPayload payload) {
        return DiplomacyService.handle(player, payload);
    }
}
