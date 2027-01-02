package com.yumo233.worldbox.game;

import java.util.ArrayList;
import java.util.IdentityHashMap;
import java.util.List;
import java.util.Map;

import com.yumo233.worldbox.game.GameService.Outcome;
import com.yumo233.worldbox.net.TrialServer;
import com.yumo233.worldbox.sandbox.SetupService;
import net.minecraft.server.MinecraftServer;
import net.minecraft.server.level.ServerPlayer;

/** 在报名期间保留同一套起点，开局时再一次性写入所有首都。 */
public final class TrialOpening implements TrialServer.Lifecycle {
    private record OpeningBoard(SetupService.TrialCapitalChoices choices, TrialLobby lobby) {}

    private final Map<MinecraftServer, OpeningBoard> boards = new IdentityHashMap<>();

    @Override
    public Outcome open(ServerPlayer host, TrialLobby lobby) {
        MinecraftServer server = host.getServer();
        try {
            Outcome result = GameService.startTrial(server, host.getUUID(), lobby.preset());
            if (!result.ok()) return result;
            GameState state = GameService.state(server);
            var choices = SetupService.trialCapitalChoices(server, state.rules().startPopulation());
            if (choices.starts().isEmpty()) {
                close(server);
                return Outcome.fail("这张地图按当前开局规则没有可用首都，请降低开局人口或建城距离后再选图");
            }
            lobby.setParticipantLimit(Math.min(TrialLobby.MAX_PARTICIPANTS, choices.starts().size()));
            boards.put(server, new OpeningBoard(choices, lobby));
            return result;
        } catch (IllegalArgumentException unavailable) {
            close(server);
            return Outcome.fail(unavailable.getMessage());
        } catch (RuntimeException failure) {
            close(server);
            throw failure;
        }
    }

    @Override
    public void refreshStarts(MinecraftServer server, TrialLobby lobby) {
        var board = boards.get(server);
        if (board != null) refreshPlayable(lobby, board.choices());
    }

    static void refreshPlayable(TrialLobby lobby, SetupService.TrialCapitalChoices board) {
        var players = lobby.snapshot().players();
        if (players.stream().anyMatch(p -> p.role() == TrialLobby.Role.UNDECIDED)) return;
        int count = (int) players.stream().filter(p -> p.role() == TrialLobby.Role.PARTICIPANT).count();
        var candidates = new ArrayList<TrialLobby.Start>();
        for (var point : board.starts().subList(0, count)) {
            candidates.add(new TrialLobby.Start(point.id(), point.x(), point.z()));
        }
        var desert = board.desertRisk();
        int total = count + lobby.aiNeighbors();
        if (desert != null && count > 0 && board.starts().subList(0, total).stream()
                .allMatch(start -> spaced(start.x(), start.z(), desert, total == 1 ? 1 : board.minDistance()))) {
            candidates.add(desert);
        }
        lobby.setStarts(candidates);
    }

    private static boolean spaced(int x, int z, TrialLobby.Start second, int distance) {
        long dx = (long) x - second.x();
        long dz = (long) z - second.z();
        return dx * dx + dz * dz >= (long) distance * distance;
    }

    @Override
    public Outcome start(MinecraftServer server, List<TrialLobby.Entrant> entrants) {
        var board = boards.get(server);
        if (board == null) return Outcome.fail("报名起点已失效，请重新选择地图");
        Outcome result = GameService.launchTrial(server, entrants, board.lobby().aiNeighbors(), board.choices().starts());
        if (result.ok()) boards.remove(server);
        return result;
    }

    @Override
    public void close(MinecraftServer server) {
        boards.remove(server);
        if (GameService.preparingReplacement(server)
                || GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.PLACING) {
            GameService.cancelTrial(server);
        }
    }
}
