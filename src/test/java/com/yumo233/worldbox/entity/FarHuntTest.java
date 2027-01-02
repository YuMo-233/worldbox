package com.yumo233.worldbox.entity;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.sim.CivicArea;
import com.yumo233.worldbox.sim.CivicBook;
import com.yumo233.worldbox.sim.HuntPursuit;
import org.junit.jupiter.api.Test;

class FarHuntTest {
    @Test
    void savesTheOriginalHunterPreyAndLastSafeFootingBeforeCargoExists() {
        var book = new CivicBook();
        var hunt = new HuntPursuit(7, 2, 19, 43, 720, false, false, false, 32.5, 80.5, 48.5);
        book.putHuntPursuit(hunt);

        var restored = new CivicBook();
        restored.restore(book.encode());

        assertEquals(hunt, restored.huntPursuit(7));
        assertNull(restored.huntCargo(7));
    }

    @Test
    void mapPointAllowsNearbyPreyAndAreaUsesExactBlockBounds() {
        var point = new CivicArea("POINT", 20, 50, 20, 50);
        var area = new CivicArea("NEAR", 20, 50, 22, 52);

        assertTrue(FarHunt.matchesArea(point, 26.5, 50.5));
        assertFalse(FarHunt.matchesArea(point, 26.6, 50.5));
        assertFalse(FarHunt.matchesArea(point, 25.5, 55.5));
        assertTrue(FarHunt.matchesArea(area, 22.99, 52.99));
        assertFalse(FarHunt.matchesArea(area, 23.0, 52.99));
    }
}
