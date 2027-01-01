package com.yumo233.worldbox.net;

import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import java.util.function.IntFunction;

import com.yumo233.worldbox.game.GamePhase;
import com.yumo233.worldbox.game.GameService;
import com.yumo233.worldbox.game.GameState;
import com.yumo233.worldbox.net.CityTrendPayload.Result;
import com.yumo233.worldbox.net.CityTrendPayload.Status;
import com.yumo233.worldbox.sandbox.SandboxDimension;
import com.yumo233.worldbox.sim.CityTrend;
import com.yumo233.worldbox.sim.SimControl;
import com.yumo233.worldbox.sim.SimHost;

import net.minecraft.network.Connection;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;
import net.neoforged.neoforge.network.PacketDistributor;

final class CityTrendServer {
    private CityTrendServer() {}

    static void receive(ServerPlayer player, Connection connection, CityTrendRequest request) {
        MinecraftServer server = player.getServer();
        if (server == null || player.connection == null || player.connection.getConnection() != connection
                || !connection.isConnected() || server.getPlayerList().getPlayer(player.getUUID()) != player
                || !player.connection.hasChannel(CityTrendPayload.TYPE)) return;

        GameState state = GameService.state(server);
        Result result;
        if (!currentRound(request, state.memoryId(), state.round(), state.phase() == GamePhase.RUNNING)) {
            result = Result.empty(Status.STALE_GAME);
        } else if (!SandboxDimension.KEY.equals(player.level().dimension())
                || (state.trial() && !GameService.trialCommander(player))) {
            result = Result.empty(Status.NO_ACCESS);
        } else {
            SimControl sim = SimHost.peek(server);
            if (sim == null) {
                result = Result.empty(Status.UNAVAILABLE);
            } else {
                int polityId = sim.playerPolityId(player.getUUID().toString());
                result = query(request, polityId, sim.day(), sim::cityTrends);
            }
        }
        PacketDistributor.sendToPlayer(player,
                new CityTrendPayload(request.gameId(), request.round(), request.requestId(), result));
    }

    static boolean currentRound(CityTrendRequest request, UUID gameId, int round, boolean running) {
        return running && gameId.equals(request.gameId()) && round == request.round();
    }

    static Result query(CityTrendRequest request, int polityId, long currentDay,
                        IntFunction<List<CityTrend>> history) {
        if (request.requestId() <= 0 || !CityTrendRequest.validQuery(request.cityId(), request.days())) {
            return Result.empty(Status.INVALID_QUERY);
        }
        if (polityId <= 0) return Result.empty(Status.NO_ACCESS);

        long firstDay = Math.max(0, currentDay - request.days() + 1);
        List<CityTrend> cities = new ArrayList<>();
        boolean truncated = false;
        for (CityTrend city : history.apply(polityId)) {
            if (request.cityId() != 0 && city.cityId() != request.cityId()) continue;

            List<CityTrend.Day> days = city.days().stream()
                    .filter(day -> day.day() >= firstDay && day.day() <= currentDay)
                    .toList();
            if (cities.size() == CityTrendPayload.MAX_CITIES) {
                truncated = true;
                break;
            }
            cities.add(new CityTrend(city.cityId(), city.cityName(), days));
        }

        if (request.cityId() != 0 && cities.isEmpty()) return Result.empty(Status.NO_ACCESS);
        if (!truncated && cities.stream().allMatch(city -> city.days().isEmpty())) {
            return Result.empty(Status.NO_HISTORY);
        }
        return new Result(Status.OK, polityId, cities, truncated);
    }
}
