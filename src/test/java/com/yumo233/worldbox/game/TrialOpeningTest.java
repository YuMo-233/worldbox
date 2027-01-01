package com.yumo233.worldbox.game;

import java.util.List;
import java.util.UUID;
import com.yumo233.worldbox.sandbox.SetupService;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrialOpeningTest {
    @Test void soloMayChooseDesertButMultiplayerPreservesSpacing() {
        UUID host = UUID.randomUUID(), guest = UUID.randomUUID();
        TrialLobby lobby = new TrialLobby(host);
        var first = new TrialStarts.Start("capital-1", 40, 40);
        var second = new TrialStarts.Start("frontier-risk-2", 80, 80);
        var desert = new TrialLobby.Start("desert-risk", 42, 40);
        var board = new SetupService.TrialCapitalChoices(List.of(first, second), desert, 20);
        lobby.setParticipantLimit(board.starts().size());
        lobby.upsertPlayer(host, "host");
        lobby.upsertPlayer(guest, "guest");
        lobby.chooseRole(host, TrialLobby.Role.PARTICIPANT);
        lobby.chooseRole(guest, TrialLobby.Role.SPECTATOR);
        TrialOpening.refreshPlayable(lobby, board);
        assertEquals(List.of(new TrialLobby.Start(first.id(), first.x(), first.z()), desert), lobby.snapshot().starts());
        assertTrue(lobby.chooseStart(host, desert.id()));

        lobby.chooseRole(guest, TrialLobby.Role.PARTICIPANT);
        TrialOpening.refreshPlayable(lobby, board);
        assertEquals(List.of(first.id(), second.id()), lobby.snapshot().starts().stream().map(TrialLobby.Start::id).toList());
        assertNull(lobby.snapshot().players().getFirst().startId());
    }

    @Test void savedTrialSeparatesHostFromParticipantsAndAcceptsOldSaves() {
        UUID host = UUID.randomUUID(), entrant = UUID.randomUUID();
        GameState state = new GameState();
        state.setTrial(true);
        state.setPhase(GamePhase.RUNNING);
        state.setHostUuid(host.toString());
        state.setParticipants(List.of(entrant));
        CompoundTag tag = state.save(new CompoundTag());
        GameState restored = GameState.load(tag);
        assertTrue(restored.trial());
        assertEquals(host.toString(), restored.hostUuid());
        assertEquals(List.of(entrant.toString()), restored.participants());
        tag.remove("trial");
        assertFalse(GameState.load(tag).trial());
    }

    @Test void changingAttendanceKeepsLegalPicksAndWaitsForLatePlayers() {
        UUID host = UUID.randomUUID(), guest = UUID.randomUUID();
        TrialLobby lobby = new TrialLobby(host);
        var starts = TrialFixture.createPlayable(128, 10, 8, (x, z) -> true,
                (x, z) -> TrialFixture.RECOMMENDED);
        var board = new SetupService.TrialCapitalChoices(starts, null, 10);
        lobby.upsertPlayer(host, "host");
        lobby.upsertPlayer(guest, "guest");
        lobby.chooseRole(host, TrialLobby.Role.PARTICIPANT);
        TrialOpening.refreshPlayable(lobby, board);
        assertTrue(lobby.snapshot().starts().isEmpty());
        lobby.chooseRole(guest, TrialLobby.Role.SPECTATOR);
        TrialOpening.refreshPlayable(lobby, board);
        assertEquals(1, lobby.snapshot().starts().size());
        String start = lobby.snapshot().starts().getFirst().id();
        assertTrue(lobby.chooseStart(host, start));
        assertTrue(lobby.setReady(host, true));
        lobby.tick(100);
        lobby.upsertPlayer(UUID.randomUUID(), "late");
        TrialOpening.refreshPlayable(lobby, board);
        assertTrue(lobby.tick(4000).isEmpty());
        assertEquals(TrialLobby.Phase.ROLES, lobby.snapshot().phase());
        assertEquals(start, lobby.snapshot().players().stream().filter(p -> p.id().equals(host)).findFirst().orElseThrow().startId());
    }
}
