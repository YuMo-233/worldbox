package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.RealmQuestion;
import com.yumo233.worldbox.sim.RealmQuestion.Receipt;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

import java.util.HashSet;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.UUID;

/** 客户端主线程中的王国请示和最近一条回执。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class RealmQuestionClient {
    private static final Set<RealmQuestion> RESPONDING = new HashSet<>();
    private static Connection viewConnection;
    private static RealmQuestionViewPayload view;
    private static Receipt recentReceipt;

    private RealmQuestionClient() {}

    public static List<RealmQuestion> questions() {
        return hasCurrentView() ? view.questions() : List.of();
    }

    public static Receipt recentReceipt() {
        return hasCurrentView() ? recentReceipt : null;
    }

    public static boolean responding(RealmQuestion question) {
        return hasCurrentView() && RESPONDING.contains(question);
    }

    /** 只答复按下时的原始条目，等服务端回执期间忽略重复点击。 */
    public static boolean respond(RealmQuestion question, boolean accept) {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || question == null || !hasCurrentView() || !view.questions().contains(question)
                || !listener.hasChannel(RealmQuestionActionPayload.TYPE) || !RESPONDING.add(question)) return false;
        listener.send(new RealmQuestionActionPayload(view.scope(), question.gameId(),
                question.ownerPolityId(), question.id(), accept));
        return true;
    }

    static void receive(RealmQuestionViewPayload next, Connection connection) {
        if (!isCurrent(connection, next.viewerId())) return;
        if (RealmQuestion.NO_GAME.equals(next.scope())) {
            clear();
            return;
        }
        if (viewConnection != connection || view == null || !view.scope().equals(next.scope())) {
            clear();
            viewConnection = connection;
        }
        RESPONDING.retainAll(next.questions());
        if (next.reply() != null) {
            recentReceipt = next.reply();
            RESPONDING.removeIf(question -> question.id() == next.reply().questionId());
        } else if (view == null || !Objects.equals(view.latest(), next.latest())) {
            recentReceipt = next.latest();
        }
        view = next;
    }

    public static void receiveGameState(GameUiStatePayload state, Connection connection) {
        if (viewConnection == connection && hasCurrentView()
                && (state.phase() == GameUiStatePayload.PHASE_PLACING || state.phase() == GameUiStatePayload.PHASE_ENDED
                || !view.memoryId().equals(state.memoryId()) || view.round() != state.round())) {
            clear();
        }
    }

    private static boolean hasCurrentView() {
        return view != null && isCurrent(viewConnection, view.viewerId());
    }

    private static boolean isCurrent(Connection connection, UUID viewerId) {
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener listener = client.getConnection();
        return connection != null && connection.isConnected() && listener != null
                && listener.getConnection() == connection && client.player != null
                && viewerId.equals(client.player.getUUID());
    }

    private static void clear() {
        view = null;
        viewConnection = null;
        recentReceipt = null;
        RESPONDING.clear();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }
}
