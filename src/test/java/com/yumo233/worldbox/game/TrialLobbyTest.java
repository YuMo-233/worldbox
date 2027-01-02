package com.yumo233.worldbox.game;

import static com.yumo233.worldbox.game.TrialLobby.Phase.CAPITALS;
import static com.yumo233.worldbox.game.TrialLobby.Phase.COUNTDOWN;
import static com.yumo233.worldbox.game.TrialLobby.Phase.ROLES;
import static com.yumo233.worldbox.game.TrialLobby.Phase.STARTED;
import static com.yumo233.worldbox.game.TrialLobby.Phase.STARTING;
import static com.yumo233.worldbox.game.TrialLobby.Role.PARTICIPANT;
import static com.yumo233.worldbox.game.TrialLobby.Role.SPECTATOR;
import static com.yumo233.worldbox.game.TrialLobby.Role.UNDECIDED;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.game.TrialLobby.Entrant;
import com.yumo233.worldbox.game.TrialLobby.Player;
import com.yumo233.worldbox.game.TrialLobby.Start;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class TrialLobbyTest {
    private static final UUID HOST = id(1);
    private static final UUID GUEST = id(2);
    private static final Start NORTH = new Start("north", 10, 20);
    private static final Start SOUTH = new Start("south", 30, 40);
    private static final Start WEST = new Start("west", -20, 0);
    private static final int RED = 0xFFE81B17;
    private static final int GREEN = 0xFF0FF021;

    @Test
    void trialFlagsAreOfferedAndAssignedInOrder() {
        TrialLobby lobby = new TrialLobby(HOST);
        List<Integer> flags = lobby.snapshot().flagColors();
        assertEquals(16, flags.stream().distinct().count());
        assertEquals(List.of(RED, GREEN, 0xFFF0C20F, 0xFF2740D8,
                0xFF720EB1, 0xFFFAB0F4, 0xFF9B650B, 0xFFFFFFF9), flags.subList(0, 8));
        assertEquals(16, flags.size());
        for (int n = 1; n <= 8; n++) {
            assertTrue(lobby.upsertPlayer(id(n), "玩家" + n));
            assertTrue(lobby.chooseRole(id(n), PARTICIPANT));
            assertEquals(flags.get(n - 1).intValue(), player(lobby, id(n)).flagColor());
        }
    }

    @Test
    void reservingTheLastSeatAndSpectatingAreIndependent() {
        TrialLobby lobby = new TrialLobby(HOST);
        for (int n = 1; n <= TrialLobby.MAX_PARTICIPANTS; n++) {
            assertTrue(lobby.upsertPlayer(id(n), "玩家" + n));
            assertEquals(UNDECIDED, player(lobby, id(n)).role());
            assertTrue(lobby.chooseRole(id(n), PARTICIPANT));
        }
        assertEquals(12, lobby.snapshot().players().stream().map(Player::flagColor).filter(c -> c != 0).distinct().count());
        UUID extra = id(13);
        assertTrue(lobby.upsertPlayer(extra, "额外玩家"));
        assertFalse(lobby.chooseRole(extra, PARTICIPANT));
        assertEquals(UNDECIDED, player(lobby, extra).role());
        assertFalse(lobby.moveToSpectator(GUEST, extra));
        assertTrue(lobby.moveToSpectator(HOST, extra));
        assertEquals(SPECTATOR, player(lobby, extra).role());
        assertTrue(lobby.moveToSpectator(HOST, GUEST));
        assertTrue(lobby.chooseRole(extra, PARTICIPANT));
        assertEquals(12, lobby.snapshot().players().stream().filter(p -> p.role() == PARTICIPANT).count());
    }

    @Test
    void everyoneDecidesBeforeStartSelectionAndTheFirstConfirmationReservesThePoint() {
        TrialLobby lobby = twoPlayers();
        UUID undecided = id(3);
        assertTrue(lobby.upsertPlayer(undecided, "第三位"));
        assertEquals(ROLES, lobby.snapshot().phase());
        assertFalse(lobby.chooseStart(HOST, NORTH.id()));
        assertFalse(lobby.setReady(HOST, true));
        assertTrue(lobby.moveToSpectator(HOST, undecided));
        assertEquals(CAPITALS, lobby.snapshot().phase());
        assertFalse(lobby.chooseStart(undecided, NORTH.id()));
        assertTrue(lobby.chooseStart(GUEST, NORTH.id()));
        assertFalse(lobby.chooseStart(HOST, NORTH.id()));
        assertTrue(lobby.chooseStart(GUEST, SOUTH.id()));
        assertTrue(lobby.chooseStart(HOST, NORTH.id()));
        assertFalse(lobby.chooseStart(HOST, "unknown"));
        assertEquals(NORTH.id(), player(lobby, HOST).startId());
        assertEquals(SOUTH.id(), player(lobby, GUEST).startId());
    }

    @Test
    void namesAreIndependentAndOnlyAnUnusedFlagAllowsReadiness() {
        TrialLobby lobby = twoPlayers();
        assertEquals("玩家甲国", player(lobby, HOST).nationName());
        assertEquals("玩家甲城", player(lobby, HOST).capitalName());
        assertFalse(lobby.setReady(HOST, true));
        assertTrue(lobby.chooseStart(HOST, NORTH.id()));
        assertTrue(lobby.setReady(HOST, true));
        assertFalse(lobby.updateProfile(HOST, "甲国", "北城", 0));
        assertFalse(lobby.updateProfile(HOST, "甲国", "", RED));
        assertFalse(lobby.updateProfile(HOST, "甲国", "北城", 0x123456));
        assertFalse(lobby.updateProfile(HOST, "甲".repeat(65), "北城", RED));
        assertTrue(lobby.updateProfile(HOST, " 甲国 ", "北城", RED));
        assertEquals("玩家甲", player(lobby, HOST).playerName());
        assertEquals("甲国", player(lobby, HOST).nationName());
        assertEquals("北城", player(lobby, HOST).capitalName());
        assertFalse(lobby.updateProfile(GUEST, "乙国", "南城", RED));
        assertEquals("玩家乙国", player(lobby, GUEST).nationName());
        assertTrue(lobby.setReady(HOST, true));
        assertFalse(lobby.moveToSpectator(HOST, HOST));
        assertFalse(lobby.updateProfile(HOST, "甲国", "北城", GREEN));
        assertTrue(lobby.updateProfile(HOST, "甲国", "北城", 0xFFF0C20F));
        assertFalse(player(lobby, HOST).ready());
        assertTrue(lobby.updateProfile(GUEST, "乙国", "南城", RED));
        assertTrue(lobby.upsertPlayer(HOST, "新玩家名"));
        assertEquals("甲国", player(lobby, HOST).nationName());
        assertEquals("北城", player(lobby, HOST).capitalName());
    }

    @Test
    void aSwapRequiresBothPlayersAndChangingASelectionWithdrawsOldConsent() {
        TrialLobby lobby = readyLobby();
        assertTrue(lobby.setStarts(List.of(NORTH, SOUTH, WEST)));
        assertTrue(lobby.requestSwap(HOST, GUEST));
        assertEquals(GUEST, player(lobby, HOST).swapTargetId());
        assertEquals(NORTH.id(), player(lobby, HOST).startId());
        assertTrue(lobby.chooseStart(GUEST, WEST.id()));
        assertNull(player(lobby, HOST).swapTargetId());
        assertTrue(lobby.requestSwap(GUEST, HOST));
        assertEquals(WEST.id(), player(lobby, GUEST).startId());
        assertTrue(lobby.requestSwap(HOST, GUEST));
        assertEquals(WEST.id(), player(lobby, HOST).startId());
        assertEquals(NORTH.id(), player(lobby, GUEST).startId());
        assertNull(player(lobby, HOST).swapTargetId());
        assertNull(player(lobby, GUEST).swapTargetId());
        assertFalse(player(lobby, HOST).ready());
        assertFalse(player(lobby, GUEST).ready());
    }

    @Test
    void refreshingThePointSetRetainsOnlyTheUnchangedConfirmedLocations() {
        TrialLobby lobby = readyLobby();
        lobby.tick(100);
        Start movedSouth = new Start(SOUTH.id(), 33, 44);
        assertTrue(lobby.setStarts(List.of(NORTH, movedSouth)));
        assertEquals(CAPITALS, lobby.snapshot().phase());
        assertEquals(NORTH.id(), player(lobby, HOST).startId());
        assertTrue(player(lobby, HOST).ready());
        assertNull(player(lobby, GUEST).startId());
        assertFalse(player(lobby, GUEST).ready());
        assertThrows(IllegalArgumentException.class, () -> lobby.setStarts(List.of(NORTH, NORTH)));
        assertEquals(List.of(NORTH, movedSouth), lobby.snapshot().starts());
        assertTrue(lobby.removePlayer(GUEST));
        assertTrue(lobby.setStarts(List.of(NORTH)));
        assertTrue(player(lobby, HOST).ready());
        assertTrue(lobby.tick(500).isEmpty());
        assertEquals(COUNTDOWN, lobby.snapshot().phase());
    }

    @Test
    void cancelAndNewArrivalEachRestartTheFullCountdown() {
        TrialLobby lobby = readyLobby();
        assertTrue(lobby.tick(0).isEmpty());
        assertEquals(3, lobby.snapshot().countdownSeconds());
        assertFalse(lobby.upsertPlayer(GUEST, "玩家乙"));
        assertTrue(lobby.tick(1_001).isEmpty());
        assertEquals(2, lobby.snapshot().countdownSeconds());
        assertTrue(lobby.setReady(HOST, false));
        assertEquals(CAPITALS, lobby.snapshot().phase());
        assertTrue(lobby.tick(3_000).isEmpty());
        assertTrue(lobby.setReady(HOST, true));
        assertTrue(lobby.tick(4_000).isEmpty());
        UUID newcomer = id(3);
        assertTrue(lobby.upsertPlayer(newcomer, "新客"));
        assertEquals(ROLES, lobby.snapshot().phase());
        assertEquals(0, lobby.snapshot().countdownSeconds());
        assertTrue(player(lobby, HOST).ready());
        assertTrue(player(lobby, GUEST).ready());
        assertTrue(lobby.tick(7_000).isEmpty());
        assertTrue(lobby.chooseRole(newcomer, SPECTATOR));
        assertTrue(lobby.tick(8_000).isEmpty());
        assertTrue(lobby.tick(10_999).isEmpty());
        assertEquals(1, lobby.snapshot().countdownSeconds());
        assertEquals(List.of(HOST, GUEST), lobby.tick(11_000).orElseThrow().stream().map(Entrant::id).toList());
    }

    @Test
    void handsOffOnlyOnceAndOnlyAnExplicitFailureAllowsASecondAttempt() {
        TrialLobby lobby = readyLobby();
        assertFalse(lobby.completeStart());
        assertFalse(lobby.failStart());
        lobby.tick(0);
        List<Entrant> entries = lobby.tick(3_000).orElseThrow();
        assertEquals(new Entrant(HOST, "玩家甲", "甲国", "北城", RED, NORTH), entries.getFirst());
        assertEquals(STARTING, lobby.snapshot().phase());
        assertTrue(lobby.tick(6_000).isEmpty());
        assertFalse(lobby.setReady(GUEST, false));
        assertFalse(lobby.removePlayer(GUEST));
        assertTrue(lobby.failStart());
        assertEquals(CAPITALS, lobby.snapshot().phase());
        assertFalse(player(lobby, HOST).ready());
        assertFalse(player(lobby, GUEST).ready());
        assertEquals("甲国", player(lobby, HOST).nationName());
        assertEquals(NORTH.id(), player(lobby, HOST).startId());
        assertTrue(lobby.tick(9_000).isEmpty());
        assertTrue(lobby.setReady(HOST, true));
        assertTrue(lobby.setReady(GUEST, true));
        lobby.tick(10_000);
        assertEquals(entries, lobby.tick(13_000).orElseThrow());
        assertTrue(lobby.completeStart());
        assertEquals(STARTED, lobby.snapshot().phase());
        assertFalse(lobby.completeStart());
        assertFalse(lobby.failStart());
        assertTrue(lobby.tick(16_000).isEmpty());
    }

    @Test
    void noParticipantsOrAiCannotStartACountdown() {
        TrialLobby lobby = new TrialLobby(HOST);
        assertTrue(lobby.tick(0).isEmpty());
        assertTrue(lobby.upsertPlayer(HOST, "房主"));
        assertTrue(lobby.chooseRole(HOST, SPECTATOR));
        assertTrue(lobby.tick(100).isEmpty());
        assertEquals(CAPITALS, lobby.snapshot().phase());
        assertEquals(0, lobby.snapshot().countdownSeconds());
    }

    @Test
    void allSpectatorsHandOffAnEmptyHumanRosterAndCanRetryAfterFailure() {
        TrialLobby lobby = new TrialLobby(HOST, RealmMapPreset.RIVER_LAKES, 3);
        lobby.setParticipantLimit(2);
        assertTrue(lobby.upsertPlayer(HOST, "房主"));
        assertTrue(lobby.upsertPlayer(GUEST, "访客"));
        assertTrue(lobby.chooseRole(HOST, SPECTATOR));
        assertTrue(lobby.tick(100).isEmpty());
        assertEquals(ROLES, lobby.snapshot().phase());
        assertTrue(lobby.chooseRole(GUEST, SPECTATOR));
        assertEquals(2, lobby.aiNeighbors());
        assertTrue(lobby.tick(200).isEmpty());
        assertEquals(COUNTDOWN, lobby.snapshot().phase());
        assertTrue(lobby.tick(3_199).isEmpty());
        assertEquals(List.of(), lobby.tick(3_200).orElseThrow());
        assertEquals(STARTING, lobby.snapshot().phase());
        assertTrue(lobby.tick(6_200).isEmpty());

        assertTrue(lobby.failStart());
        assertEquals(UNDECIDED, player(lobby, HOST).role());
        assertEquals(SPECTATOR, player(lobby, GUEST).role());
        assertTrue(lobby.tick(7_200).isEmpty());
        assertTrue(lobby.chooseRole(HOST, SPECTATOR));
        assertTrue(lobby.tick(8_200).isEmpty());
        assertEquals(List.of(), lobby.tick(11_200).orElseThrow());
        assertTrue(lobby.completeStart());
    }

    private static TrialLobby twoPlayers() {
        TrialLobby lobby = new TrialLobby(HOST);
        lobby.upsertPlayer(HOST, "玩家甲");
        lobby.upsertPlayer(GUEST, "玩家乙");
        lobby.chooseRole(HOST, PARTICIPANT);
        lobby.chooseRole(GUEST, PARTICIPANT);
        lobby.setStarts(List.of(NORTH, SOUTH));
        return lobby;
    }

    private static TrialLobby readyLobby() {
        TrialLobby lobby = twoPlayers();
        lobby.chooseStart(HOST, NORTH.id());
        lobby.chooseStart(GUEST, SOUTH.id());
        lobby.updateProfile(HOST, "甲国", "北城", RED);
        lobby.updateProfile(GUEST, "乙国", "南城", GREEN);
        lobby.setReady(HOST, true);
        lobby.setReady(GUEST, true);
        return lobby;
    }

    private static Player player(TrialLobby lobby, UUID id) {
        return lobby.snapshot().players().stream().filter(p -> p.id().equals(id)).findFirst().orElseThrow();
    }

    private static UUID id(int number) {
        return new UUID(0, number);
    }
}
