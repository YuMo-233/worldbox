package com.yumo233.worldbox.net;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import com.yumo233.worldbox.WorldBoxMod;
import com.yumo233.worldbox.client.ui.SimClientState;
import com.yumo233.worldbox.net.CityTrendPayload.Result;
import com.yumo233.worldbox.net.CityTrendPayload.Status;
import com.yumo233.worldbox.sandbox.SandboxDimension;

import net.minecraft.client.Minecraft;
import net.minecraft.client.multiplayer.ClientPacketListener;
import net.minecraft.network.Connection;
import net.neoforged.api.distmarker.Dist;
import net.neoforged.bus.api.SubscribeEvent;
import net.neoforged.fml.common.EventBusSubscriber;
import net.neoforged.neoforge.client.event.ClientPlayerNetworkEvent;

/** 本国城市的按需趋势。请求可从后台线程发起，缓存由客户端主线程持有。 */
@EventBusSubscriber(modid = WorldBoxMod.MODID, value = Dist.CLIENT)
public final class CityTrendClient {
    private static final int MAX_IN_FLIGHT = 4;
    private static final int MAX_CACHED = 16;
    private static final Map<Long, Pending> pending = new LinkedHashMap<>();
    private static final LinkedHashMap<Query, Result> latest = new LinkedHashMap<>();
    private static Connection stateConnection;
    private static GameUiStatePayload gameState;
    private static Scope scope;
    private static long nextRequestId;

    private CityTrendClient() {}

    /** cityId=0 查询本国全部城市。不可用或局次改变时也会返回有状态的结果。 */
    public static CompletableFuture<Result> request(int cityId, int days) {
        if (!CityTrendRequest.validQuery(cityId, days)) {
            return CompletableFuture.completedFuture(Result.empty(Status.INVALID_QUERY));
        }
        CompletableFuture<Result> future = new CompletableFuture<>();
        Minecraft.getInstance().execute(() -> send(new Query(cityId, days), future));
        return future;
    }

    /** 客户端主线程读取本局同口径的上次结果，未查询或归属变化时返回 null。 */
    public static Result latest(int cityId, int days) {
        if (!Minecraft.getInstance().isSameThread() || refreshScope() == null) return null;
        Query query = new Query(cityId, days);
        Result result = latest.get(query);
        if (result != null && !stillOwned(result)) {
            latest.remove(query);
            return null;
        }
        return result;
    }

    private static void send(Query query, CompletableFuture<Result> future) {
        if (future.isDone()) return;
        Scope current = refreshScope();
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || !listener.hasChannel(CityTrendRequest.TYPE)
                || !listener.hasChannel(CityTrendPayload.TYPE)) {
            future.complete(Result.empty(Status.UNAVAILABLE));
            return;
        }
        if (current == null) {
            future.complete(Result.empty(Status.NO_ACCESS));
            return;
        }
        for (Pending existing : pending.values()) {
            if (existing.query.equals(query)) {
                existing.future.thenAccept(future::complete);
                return;
            }
        }
        if (pending.size() >= MAX_IN_FLIGHT) {
            future.complete(Result.empty(Status.BUSY));
            return;
        }

        long requestId = ++nextRequestId;
        CompletableFuture<Result> shared = new CompletableFuture<>();
        shared.thenAccept(future::complete);
        pending.put(requestId, new Pending(query, shared));
        listener.send(new CityTrendRequest(current.gameId, current.round, requestId, query.cityId, query.days));
        CompletableFuture.delayedExecutor(10, TimeUnit.SECONDS).execute(() ->
                Minecraft.getInstance().execute(() -> expire(requestId)));
    }

    private static void expire(long requestId) {
        Pending expired = pending.remove(requestId);
        if (expired != null) expired.future.complete(Result.empty(Status.UNAVAILABLE));
    }

    static void receive(CityTrendPayload payload, Connection connection) {
        Scope current = refreshScope();
        if (current == null || current.connection != connection
                || !current.gameId.equals(payload.gameId()) || current.round != payload.round()) return;

        Pending request = pending.remove(payload.requestId());
        if (request == null) return;
        Result result = payload.result();
        if (result.status() == Status.OK && (result.polityId() != current.polityId || !stillOwned(result))) {
            request.future.complete(Result.empty(Status.STALE_GAME));
            return;
        }
        latest.remove(request.query);
        if (result.status() == Status.OK || result.status() == Status.NO_HISTORY) {
            latest.put(request.query, result);
            if (latest.size() > MAX_CACHED) latest.pollFirstEntry();
        }
        request.future.complete(result);
    }

    static void receiveGameState(GameUiStatePayload state, Connection connection) {
        ClientPacketListener listener = Minecraft.getInstance().getConnection();
        if (listener == null || listener.getConnection() != connection) return;
        stateConnection = connection;
        gameState = state;
        refreshScope();
    }

    private static Scope refreshScope() {
        Scope current = currentScope();
        if (!java.util.Objects.equals(scope, current)) {
            scope = current;
            invalidate();
        }
        return current;
    }

    private static Scope currentScope() {
        Minecraft client = Minecraft.getInstance();
        ClientPacketListener listener = client.getConnection();
        if (listener == null || stateConnection != listener.getConnection() || !stateConnection.isConnected()
                || gameState == null || gameState.phase() != GameUiStatePayload.PHASE_RUNNING
                || client.player == null || client.level == null
                || !SandboxDimension.KEY.equals(client.level.dimension())) return null;

        SimSnapshot snapshot = SimClientState.snapshot();
        if (snapshot == null) return null;
        UUID viewer = client.player.getUUID();
        String id = viewer.toString();
        for (var nation : snapshot.polities()) {
            if (id.equals(nation.playerUuid()) && nation.cityCount() > 0) {
                return new Scope(stateConnection, gameState.memoryId(), gameState.round(), viewer, nation.id());
            }
        }
        return null;
    }

    private static boolean stillOwned(Result result) {
        SimSnapshot snapshot = SimClientState.snapshot();
        for (var city : result.cities()) {
            var current = snapshot.city(city.cityId());
            if (current == null || current.polityId() != result.polityId()) return false;
        }
        return true;
    }

    private static void invalidate() {
        List<Pending> abandoned = List.copyOf(pending.values());
        pending.clear();
        latest.clear();
        for (Pending request : abandoned) request.future.complete(Result.empty(Status.STALE_GAME));
    }

    @SubscribeEvent
    public static void onLoggingOut(ClientPlayerNetworkEvent.LoggingOut event) {
        stateConnection = null;
        gameState = null;
        scope = null;
        invalidate();
    }

    private record Scope(Connection connection, UUID gameId, int round, UUID viewer, int polityId) {}
    private record Query(int cityId, int days) {}
    private record Pending(Query query, CompletableFuture<Result> future) {}
}
