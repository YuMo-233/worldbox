package com.yumo233.worldbox.net;

import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameSetupService;
import com.yumo233.worldbox.game.GameUiSyncService;

import com.mojang.logging.LogUtils;

import org.slf4j.Logger;

import net.minecraft.network.chat.Component;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent;
import net.neoforged.neoforge.network.handling.IPayloadContext;

/**
 * 对局设置界面的网络包登记（客户端 ↔ 服务端）。
 *
 * <p>跟 {@link EventLogNetwork} 一样单开一个 {@code registrar}：{@code far/WorldBoxNetwork} 那条链路有人在改，
 * 本轮不碰（同一个 mod 允许多个 registrar，各报各的版本）。</p>
 *
 * <p>协议版本 {@value #VERSION}：包结构变了就 +1。</p>
 */
public final class GameSetupNetwork {

    private static final String VERSION = "2";

    private static final Logger LOGGER = LogUtils.getLogger();

    private GameSetupNetwork() {}

    public static void onRegisterPayloads(RegisterPayloadHandlersEvent event) {
        event.registrar(VERSION)
                // 界面按钮（客户端 → 服务端）：改规则 / 开始 / 下一局 / 结束 / 暂停 / 恢复
                .playToServer(
                        GameSetupActionPayload.TYPE,
                        GameSetupActionPayload.STREAM_CODEC,
                        GameSetupNetwork::handleAction)
                // 对局界面状态（服务端 → 客户端）：阶段 / 天数 / 剩余人数 / 规则 / 回执。
                // 选点阶段进沙盘的顺路包，客户端只留最新一份。
                .playToClient(
                        GameUiStatePayload.TYPE,
                        GameUiStatePayload.STREAM_CODEC,
                        GameSetupNetwork::handleState);

        // 大厅快照携带预选邻国、可用邻国和地图席位。
        event.registrar("2").optional()
                .playToServer(TrialAction.TYPE, TrialAction.STREAM_CODEC, GameSetupNetwork::handleTrialAction)
                .playToClient(TrialView.TYPE, TrialView.STREAM_CODEC, GameSetupNetwork::handleTrialView);
    }

    private static void handleTrialAction(TrialAction payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (context.player() instanceof ServerPlayer player) {
                TrialServer.receive(player, payload);
            }
        });
    }

    private static void handleTrialView(TrialView payload, IPayloadContext context) {
        var connection = context.connection();
        context.enqueueWork(() -> TrialClient.receive(payload, connection));
    }

    /** 按钮动作：切回服务端主线程再动状态机（网络线程不能碰世界）。 */
    private static void handleAction(GameSetupActionPayload payload, IPayloadContext context) {
        context.enqueueWork(() -> {
            if (!(context.player() instanceof ServerPlayer player)) {
                return;
            }
            GameService.Outcome outcome = dispatch(player, payload);
            // 留下权限拒绝和动作结果，方便服务端排查。
            LOGGER.info("[worldbox] 界面动作 player={} action={} ok={} msg={}",
                    player.getGameProfile().getName(), payload.action(), outcome.ok(), outcome.message());
            if (shouldPostChat(payload, outcome)) {
                player.displayClientMessage(Component.literal(outcome.message()), false);
            }
            // 不管成没成都推一份：失败要让人看到原因，成功要让所有人看到新状态。
            GameUiSyncService.pushTo(player, outcome.message());
        });
    }

    /** 保存规则的成功回执留在设置页。 */
    static boolean shouldPostChat(GameSetupActionPayload payload, GameService.Outcome outcome) {
        return !outcome.ok() || !GameSetupActionPayload.ACTION_RULE.equals(payload.action());
    }

    /**
     * 动作分派：界面按钮的唯一落点。
     *
     * <p>公开是为了让 GameTest 走「和客户端一模一样」的路径（自己 new 一个包再调它），
     * 不必伪造网络连接。</p>
     */
    public static GameService.Outcome dispatch(ServerPlayer player, GameSetupActionPayload payload) {
        return switch (payload.action()) {
            case GameSetupActionPayload.ACTION_RULE -> GameSetupService.rule(player, payload.field(), payload.value());
            case GameSetupActionPayload.ACTION_START -> GameSetupService.start(player);
            case GameSetupActionPayload.ACTION_START_PRESET ->
                    GameSetupService.startPreset(player, payload.field(), payload.value());
            case GameSetupActionPayload.ACTION_NEXT -> GameSetupService.next(player);
            case GameSetupActionPayload.ACTION_END -> GameSetupService.end(player);
            case GameSetupActionPayload.ACTION_PAUSE ->
                    GameSetupService.timeControl(player, true, payload.field(), payload.value());
            case GameSetupActionPayload.ACTION_RESUME ->
                    GameSetupService.timeControl(player, false, payload.field(), payload.value());
            case GameSetupActionPayload.ACTION_RESET -> GameSetupService.reset(player, payload.value());
            default -> GameService.Outcome.fail("不认识的界面动作：" + payload.action());
        };
    }

    /** 界面状态留给渲染帧读取，委托缓存随局次或阶段切换清理。 */
    private static void handleState(GameUiStatePayload payload, IPayloadContext context) {
        GameUiStateInbox.offer(payload);
        var connection = context.connection();
        context.enqueueWork(() -> {
            CityTrendClient.receiveGameState(payload, connection);
            RealmQuestionClient.receiveGameState(payload, connection);
            MissionClient.receiveGameState(payload, connection);
        });
    }
}
