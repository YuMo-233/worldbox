package com.yumo233.worldbox.client.ui;

import java.util.UUID;

import com.yumo233.worldbox.net.CivicInspectionNetwork.CityReading;
import com.yumo233.worldbox.net.CivicInspectionNetwork.DeathReading;
import com.yumo233.worldbox.net.CivicInspectionNetwork.Request;
import com.yumo233.worldbox.net.CivicInspectionNetwork.Response;
import com.yumo233.worldbox.net.GameUiStatePayload;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientLevel;
import net.minecraft.network.Connection;
import net.neoforged.neoforge.network.PacketDistributor;

/** 只保留当前查看对象的回执；换对象、换局或断线后，迟到的包不能刷新面板。 */
public final class CivicInspectionClient {
    private static final long QUERY_INTERVAL = 20;
    private static Target target;
    private static long serial;
    private static long nextTick;
    private static Response reading;

    private CivicInspectionClient() {}

    static void tick(Minecraft client, int cityId, int residentId) {
        var game = GameUiClientState.snapshot();
        var listener = client.getConnection();
        if (cityId <= 0 || game == null || game.phase() != GameUiStatePayload.PHASE_RUNNING
                || listener == null || client.level == null || !listener.getConnection().isConnected()
                || !listener.hasChannel(Request.TYPE) || !listener.hasChannel(Response.TYPE)) {
            clear();
            return;
        }
        Target next = new Target(listener.getConnection(), client.level, game.memoryId(), game.round(), cityId, residentId);
        long now = client.level.getGameTime();
        if (!next.equals(target)) {
            target = next;
            reading = null;
            nextTick = now;
        }
        if (now < nextTick || death() != null) return;
        nextTick = now + QUERY_INTERVAL;
        PacketDistributor.sendToServer(new Request(next.gameId(), next.round(), ++serial, cityId, residentId));
    }

    public static void receive(Response response, Connection connection) {
        var client = Minecraft.getInstance();
        var game = GameUiClientState.snapshot();
        if (target != null && target.connection() == connection && target.level() == client.level
                && connection.isConnected() && response.serial() == serial && game != null
                && target.gameId().equals(game.memoryId()) && target.round() == game.round()) {
            reading = response;
        }
    }

    static CityReading city() { return reading == null ? null : reading.city(); }
    static DeathReading death() { return reading == null ? null : reading.death(); }
    static DeathReading death(int cityId, int residentId) {
        return target != null && target.cityId() == cityId && target.residentId() == residentId ? death() : null;
    }

    static void clear() {
        target = null;
        reading = null;
    }

    private record Target(Connection connection, ClientLevel level, UUID gameId, int round, int cityId, int residentId) {}
}
