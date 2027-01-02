package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import net.minecraft.nbt.CompoundTag;

class TrialReplacementSaveTest {
    @Test
    void preparingOrAbandoningAnotherBoardKeepsThePreviousSaveReadable() {
        GameSavedData stored = previousRound();
        GameState preview = nextRound(stored);
        preview.setTrial(true);
        preview.rules().set(GameRules.Field.START_POPULATION, "80");

        GameState restored = reload(stored).state();
        assertEquals(GamePhase.ENDED, restored.phase());
        assertEquals(2, restored.round());
        assertEquals("round-2345", restored.boardFolder());
        assertEquals(47L, restored.roundSeed());
        assertFalse(restored.trial());
        assertEquals(new GameRules().startPopulation(), restored.rules().startPopulation());
        assertTrue(reload(stored).hasDisasters());
    }

    @Test
    void onlyThePublishedRoundReplacesTheSavedBoardAndDisasters() {
        GameSavedData stored = previousRound();
        var previousMemory = stored.state().memoryId();
        GameState preview = nextRound(stored);
        preview.setPhase(GamePhase.RUNNING);
        stored.publishReplacement(preview);

        GameSavedData reloaded = reload(stored);
        assertEquals(GamePhase.RUNNING, reloaded.state().phase());
        assertEquals(3, reloaded.state().round());
        assertEquals("round-3456", reloaded.state().boardFolder());
        assertEquals(48L, reloaded.state().roundSeed());
        assertEquals(previousMemory, reloaded.state().memoryId());
        assertFalse(reloaded.hasDisasters());
    }

    private static GameSavedData previousRound() {
        GameSavedData stored = new GameSavedData();
        GameState previous = stored.state();
        previous.setPhase(GamePhase.ENDED);
        previous.setRound(2);
        previous.setBoardSize(512);
        previous.setBoardFolder("round-2345");
        previous.setRoundSeed(47L);
        stored.disasters();
        return stored;
    }

    private static GameState nextRound(GameSavedData stored) {
        GameState preview = stored.previewState();
        preview.setPhase(GamePhase.PLACING);
        preview.setRound(3);
        preview.setBoardFolder("round-3456");
        preview.setRoundSeed(48L);
        return preview;
    }

    private static GameSavedData reload(GameSavedData stored) {
        return GameSavedData.load(stored.save(new CompoundTag(), null), null);
    }
}
