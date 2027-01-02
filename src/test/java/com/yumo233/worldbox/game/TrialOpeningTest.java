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

    @Test void humansFillSeatsFirstAndAiUsesOnlyRemainingMapCapacity() {
        UUID host = UUID.randomUUID();
        TrialLobby lobby = new TrialLobby(host, RealmMapPreset.RIVER_LAKES, 8);
        lobby.setParticipantLimit(3);
        assertEquals(2, lobby.aiNeighbors());
        for (int index = 0; index < 4; index++) {
            UUID player = index == 0 ? host : new UUID(0L, index);
            assertTrue(lobby.upsertPlayer(player, "玩家" + index));
            assertEquals(index < 3, lobby.chooseRole(player, TrialLobby.Role.PARTICIPANT));
        }
        assertEquals(8, lobby.snapshot().requestedAiNeighbors());
        assertEquals(3, lobby.snapshot().participantLimit());
        assertEquals(0, lobby.snapshot().aiNeighbors());
        assertTrue(lobby.chooseRole(new UUID(0L, 2L), TrialLobby.Role.SPECTATOR));
        assertEquals(1, lobby.aiNeighbors());
    }

    @Test void soloDesertMustLeaveSpaceForRequestedAiNeighbor() {
        UUID host = UUID.randomUUID();
        TrialLobby lobby = new TrialLobby(host, RealmMapPreset.RIVER_LAKES, 1);
        var sites = List.of(new TrialStarts.Start("capital-1", 40, 40),
                new TrialStarts.Start("capital-2", 80, 80));
        lobby.setParticipantLimit(sites.size());
        assertTrue(lobby.upsertPlayer(host, "房主"));
        assertTrue(lobby.chooseRole(host, TrialLobby.Role.PARTICIPANT));
        var desert = new TrialLobby.Start("desert-risk", 78, 80);
        TrialOpening.refreshPlayable(lobby, new SetupService.TrialCapitalChoices(sites, desert, 20));
        assertEquals(List.of(new TrialLobby.Start("capital-1", 40, 40)), lobby.snapshot().starts());
    }

    @Test void mapIdentityRoundTripsAndMissingMapIdentityLeavesLegacyBoardParameters() {
        RealmMapPreset preset = RealmMapPreset.find("river_lakes").orElseThrow();
        assertEquals(-3494143369340598645L, preset.seed());
        assertEquals(1024, preset.size());
        assertEquals(1, RealmMapPreset.DEFAULT_AI_NEIGHBORS);
        assertTrue(RealmMapPreset.find("random").isEmpty());
        GameState state = new GameState();
        state.setMapPreset(preset);
        state.setRoundSeed(12345L);
        state.setBoardSize(512);
        state.setBoardFolder("existing-board");
        CompoundTag tag = state.save(new CompoundTag());
        assertEquals(preset.id(), GameState.load(tag).mapPreset());
        tag.remove("mapPreset");
        GameState legacy = GameState.load(tag);
        assertEquals("", legacy.mapPreset());
        assertEquals(12345L, legacy.roundSeed());
        assertEquals(512, legacy.boardSize());
        assertEquals("existing-board", legacy.boardFolder());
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
