package com.yumo233.worldbox.net;

import java.util.UUID;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.sim.Mission;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** 客户端主线程中的委托操作和私有状态。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class MissionClient {

    private static final MissionClientCache CACHE = new MissionClientCache();
    private static Connection viewConnection;
    private static long nextRequestId;

    private MissionClient() {}

    /** 返回请求编号。未连接或本局无委托权限时返回 0。 */
    public static long submit(Mission.Type type, int cityId, int x, int z, int threshold) {
        ClientPacketListener listener = sender();
        if (listener == null || type == null) return 0;
        long requestId = ++nextRequestId;
        listener.send(MissionActionPayload.create(CACHE.view().scope(), requestId, type, cityId, x, z, threshold));
        return requestId;
    }

    public static long pause(int id) {
        return change(MissionActionPayload.Kind.PAUSE, id, 0);
    }

    public static long resume(int id) {
        return change(MissionActionPayload.Kind.RESUME, id, 0);
    }

    public static long cancel(int id) {
        return change(MissionActionPayload.Kind.CANCEL, id, 0);
    }

    public static long adjust(int id, int threshold) {
        return change(MissionActionPayload.Kind.ADJUST, id, threshold);
    }

    public static long dispatch(int id) {
        return change(MissionActionPayload.Kind.DISPATCH, id, 0);
    }

    private static long change(MissionActionPayload.Kind kind, int id, int threshold) {
        ClientPacketListener listener = sender();
        if (listener == null || id <= 0) return 0;
        long requestId = ++nextRequestId;
        listener.send(MissionActionPayload.change(CACHE.view().scope(), requestId, kind, id, threshold));
        return requestId;
    }

    /** 尚未收到本局私有视图或目前无权限时返回 null。 */
    public static MissionViewPayload view() {
        return matchesCurrentConnection() ? CACHE.view() : null;
    }

    public static MissionReceiptPayload pollReceipt() {
        return matchesCurrentConnection() ? CACHE.pollReceipt() : null;
    }

    public static Mission pollReport() {
        return matchesCurrentConnection() ? CACHE.pollReport() : null;
    }

    static void receive(MissionViewPayload view, Connection connection) {
        if (!isCurrent(connection, view.viewerId())) return;
        if (viewConnection != connection) {
            clear();
            viewConnection = connection;
        }
        CACHE.receive(view);
    }

    static void receive(MissionReceiptPayload receipt, Connection connection) {
        if (viewConnection == connection && isCurrent(connection, receipt.viewerId())) {
            CACHE.receive(receipt);
        }
    }

    static void receiveGameState(GameUiStatePayload state, Connection connection) {
        if (viewConnection == connection && matchesCurrentConnection()) {
            CACHE.receiveGameState(state.memoryId(), state.round(), state.phase() == GameUiStatePayload.PHASE_RUNNING);
        }
    }

    private static ClientPacketListener sender() {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || CACHE.view() == null || !matchesCurrentConnection()
                || !listener.hasChannel(MissionActionPayload.TYPE)) return null;
        return listener;
    }

    private static boolean matchesCurrentConnection() {
        MissionViewPayload view = CACHE.view();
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
        viewConnection = null;
        nextRequestId = 0;
        CACHE.clear();
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }
}
