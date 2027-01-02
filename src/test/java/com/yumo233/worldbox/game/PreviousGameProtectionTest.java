package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.SimStateRecord;

class PreviousGameProtectionTest {
    @Test
    void allowsAnAutomaticallySavedEmptyBoard() {
        assertFalse(GameService.hasPreviousProgress(null));
        SimStateRecord empty = new SimStateRecord(SimStateRecord.DATA_VERSION, 8L, 0L, 0, 64, 2, 256,
                0, 1, 1, 1, List.of(), List.of(), List.of());

        assertFalse(GameService.hasPreviousProgress(SimStateRecord.decode(empty.encode())));
    }

    @Test
    void preservesLegacyKingdomsBeforeTheFirstDay() {
        SimStateRecord legacy = new SimStateRecord(2, 8L, 0L, 0, 64, 2, 256,
                1, 1, 1, 2, List.of(new SimStateRecord.PolityRecord(1, "旧国", 0xFF2244CC, 0)),
                List.of(), List.of());

        assertTrue(GameService.hasPreviousProgress(SimStateRecord.decode(legacy.encode())));
    }

    @Test
    void preservesAWorldWithProgressEvenWhenAllKingdomsAreGone() {
        SimStateRecord played = new SimStateRecord();
        played.day = 15L;
        assertTrue(GameService.hasPreviousProgress(played));

        SimStateRecord eliminatedBeforeFirstDay = new SimStateRecord();
        eliminatedBeforeFirstDay.nextPolityId = 2;
        assertTrue(GameService.hasPreviousProgress(eliminatedBeforeFirstDay));
    }
}
