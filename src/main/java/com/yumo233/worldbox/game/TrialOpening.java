package com.yumo233.worldbox.game;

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
    private final Map<MinecraftServer, TrialStarts> boards = new IdentityHashMap<>();

    @Override
    public Outcome open(ServerPlayer host, TrialLobby lobby) {
        MinecraftServer server = host.getServer();
        try {
            Outcome result = GameService.start(server, host.getUUID());
            if (!result.ok()) return result;
            GameState state = GameService.state(server);
            // 仅用于联调。首图完成后由地图给出固定组合。
            boards.put(server, TrialFixture.create(state.boardSize(), state.rules().settleMinDistance(),
                    (x, z) -> SetupService.trialSiteValid(server, x, z)));
            return result;
        } catch (IllegalArgumentException unavailable) {
            close(server);
            return Outcome.fail("联调棋盘没有足够的合法起点，请检查地图大小和建城间距");
        } catch (RuntimeException failure) {
            close(server);
            throw failure;
        }
    }

    @Override
    public void refreshStarts(MinecraftServer server, TrialLobby lobby) {
        refresh(lobby, boards.get(server));
    }

    static void refresh(TrialLobby lobby, TrialStarts board) {
        var snapshot = lobby.snapshot();
        if (snapshot.players().stream().anyMatch(p -> p.role() == TrialLobby.Role.UNDECIDED)) return;
        int count = (int) snapshot.players().stream().filter(p -> p.role() == TrialLobby.Role.PARTICIPANT).count();
        if (snapshot.starts().size() == count) return;
        lobby.setStarts(count == 0 ? List.of() : board.startsFor(count, start -> true).stream()
                .map(start -> new TrialLobby.Start(start.id(), start.x(), start.z())).toList());
    }

    @Override
    public Outcome start(MinecraftServer server, List<TrialLobby.Entrant> entrants) {
        Outcome result = GameService.launchTrial(server, entrants);
        if (result.ok()) boards.remove(server);
        return result;
    }

    @Override
    public void close(MinecraftServer server) {
        boards.remove(server);
        if (GameService.isTrial(server) && GameService.state(server).phase() == GamePhase.PLACING) {
            GameService.cancelTrial(server);
        }
    }
}
