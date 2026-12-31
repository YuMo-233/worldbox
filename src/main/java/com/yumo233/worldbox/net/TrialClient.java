package com.yumo233.worldbox.net;

import com.yumo233.worldbox.WorldBoxMod;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** 客户端主线程上的报名快照和 UI 动作发送入口。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class TrialClient {
    private static Connection viewConnection;
    private static TrialView latest;

    private TrialClient() {}

    public static boolean send(TrialAction action) {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || !listener.getConnection().isConnected() || !listener.hasChannel(TrialAction.TYPE)) {
            return false;
        }
        listener.send(action);
        return true;
    }

    public static TrialView latest() {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        return listener != null && listener.getConnection() == viewConnection ? latest : null;
    }

    static void receive(TrialView view, Connection connection) {
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener listener = client.getConnection();
        if (listener == null || listener.getConnection() != connection || client.player == null
                || !view.viewerId().equals(client.player.getUUID())) {
            return;
        }
        viewConnection = connection;
        latest = view;
    }

    public static void clear() {
        viewConnection = null;
        latest = null;
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        clear();
    }
}
