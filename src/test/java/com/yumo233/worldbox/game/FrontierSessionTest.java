package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import org.junit.jupiter.api.Test;

class FrontierSessionTest {
    @Test void onlyCountsElapsedUnpausedServerTime() {
        FrontierSession session = new FrontierSession();
        assertEquals(0, session.elapsed(100, false));
        assertEquals(83, session.elapsed(183, false));
        assertEquals(0, session.elapsed(200, true));
        assertEquals(0, session.elapsed(60500, true));
        assertEquals(0, session.elapsed(60600, false));
        assertEquals(2500, session.elapsed(63100, false));
        session.close(null);
        assertEquals(0, session.elapsed(90000, false));
    }
}
