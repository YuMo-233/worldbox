package com.yumo233.worldbox.game;

import java.util.List;
import java.util.UUID;
import net.minecraft.nbt.CompoundTag;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.*;

class TrialOpeningTest {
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
        TrialStarts board = TrialFixture.create(128, 10, (x, z) -> true);
        lobby.upsertPlayer(host, "host");
        lobby.upsertPlayer(guest, "guest");
        lobby.chooseRole(host, TrialLobby.Role.PARTICIPANT);
        TrialOpening.refresh(lobby, board);
        assertTrue(lobby.snapshot().starts().isEmpty());
        lobby.chooseRole(guest, TrialLobby.Role.SPECTATOR);
        TrialOpening.refresh(lobby, board);
        assertEquals(1, lobby.snapshot().starts().size());
        String start = lobby.snapshot().starts().getFirst().id();
        assertTrue(lobby.chooseStart(host, start));
        assertTrue(lobby.setReady(host, true));
        lobby.tick(100);
        lobby.upsertPlayer(UUID.randomUUID(), "late");
        TrialOpening.refresh(lobby, board);
        assertTrue(lobby.tick(4000).isEmpty());
        assertEquals(TrialLobby.Phase.ROLES, lobby.snapshot().phase());
        assertEquals(start, lobby.snapshot().players().stream().filter(p -> p.id().equals(host)).findFirst().orElseThrow().startId());
    }
}
