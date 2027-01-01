package com.yumo233.worldbox.net;

import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.GameUiClientState;
import com.yumo233.yumoai.core.YumoAiSession;
import com.yumo233.yumoai.ui.YumoAiUi;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.EventPriority;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;
import net.neoforged.neoforge.client.event.ClientTickEvent;

/** 进展直接写进本局问策历史，问策面板收起时照常接收。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class CivicClient {

    private static final Map<JobKey, Integer> REPORTED = new HashMap<>();
    private static final Map<Integer, CivicProgressPayload.Report> PENDING = new LinkedHashMap<>();
    private static Scope scope;

    private CivicClient() {}

    static void receive(CivicProgressPayload payload, Connection connection) {
        Scope next = new Scope(connection, payload.gameId(), payload.round(), payload.viewerId(), payload.polityId());
        if (!currentPlayer(next)) return;
        if (!next.equals(scope)) {
            if (scope == null || !scope.sameGame(next)) REPORTED.clear();
            PENDING.clear();
            scope = next;
        }
        for (CivicProgressPayload.Report report : payload.reports()) {
            JobKey key = new JobKey(scope.polityId(), report.jobId());
            if (report.revision() > REPORTED.getOrDefault(key, 0)) {
                PENDING.merge(report.jobId(), report,
                        (oldReport, newReport) -> oldReport.revision() >= newReport.revision() ? oldReport : newReport);
            }
        }
    }

    @SubscribeEvent(priority = EventPriority.LOWEST)
    public static void onClientTick(ClientTickEvent.Post event) {
        if (PENDING.isEmpty() || !currentPlayer(scope)) return;
        GameUiStatePayload game = GameUiClientState.snapshot();
        // 本局历史由对局快照切换，等它就位再写入。
        if (game == null || !scope.gameId().equals(game.memoryId()) || scope.round() != game.round()
                || (game.phase() != GameUiStatePayload.PHASE_RUNNING && game.phase() != GameUiStatePayload.PHASE_ENDED)) {
            return;
        }
        StringBuilder text = new StringBuilder("【民生进展】");
        for (CivicProgressPayload.Report report : PENDING.values()) {
            text.append('\n').append(report.text());
            REPORTED.put(new JobKey(scope.polityId(), report.jobId()), report.revision());
        }
        YumoAiSession.history().addAssistant(text.toString());
        PENDING.clear();
        YumoAiUi.refreshChat();
    }

    private static boolean currentPlayer(Scope candidate) {
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener listener = client.getConnection();
        return candidate != null && listener != null && listener.getConnection() == candidate.connection()
                && candidate.connection().isConnected() && client.player != null
                && candidate.viewerId().equals(client.player.getUUID());
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        scope = null;
        REPORTED.clear();
        PENDING.clear();
    }

    private record JobKey(int polityId, int jobId) {}

    private record Scope(Connection connection, UUID gameId, int round, UUID viewerId, int polityId) {
        boolean sameGame(Scope other) {
            return connection == other.connection && gameId.equals(other.gameId)
                    && round == other.round && viewerId.equals(other.viewerId);
        }
    }
}
