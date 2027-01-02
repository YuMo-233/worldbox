package com.yumo233.worldbox.client.ui;

import static com.yumo233.worldbox.client.ViewState.Phase.NEAR;
import static com.yumo233.worldbox.client.ViewState.Phase.OVERVIEW;
import static com.yumo233.worldbox.client.ui.MouseHandoff.Action.GRAB_ONCE;
import static com.yumo233.worldbox.client.ui.MouseHandoff.Action.NONE;
import static com.yumo233.worldbox.client.ui.MouseHandoff.Action.RELEASE_ONCE;
import static org.junit.jupiter.api.Assertions.assertEquals;

import org.junit.jupiter.api.Test;

class NearCursorHandoffTest {
    @Test
    void grabsOnceAfterReturningToNearAndReleasingTheKey() {
        var cursor = new NearCursorHandoff();

        assertEquals(NONE, cursor.onFrame(OVERVIEW, NEAR, false, false, false));
        assertEquals(NONE, cursor.onFrame(NEAR, NEAR, false, false, false));
        assertEquals(GRAB_ONCE, cursor.onFrame(NEAR, NEAR, false, false, true));
        assertEquals(NONE, cursor.onFrame(NEAR, NEAR, false, false, true));
    }

    @Test
    void preservesImmediateHandoffWhenTheCursorIsAvailable() {
        var cursor = new NearCursorHandoff();

        assertEquals(GRAB_ONCE, cursor.onFrame(OVERVIEW, NEAR, false, false, true));
        assertEquals(RELEASE_ONCE, cursor.onFrame(NEAR, OVERVIEW, false, true, false));
        assertEquals(NONE, cursor.onFrame(OVERVIEW, OVERVIEW, false, false, true));
    }

    @Test
    void openingAScreenOrRestoringTheGrabCompletesTheHandoff() {
        var cursor = new NearCursorHandoff();

        assertEquals(NONE, cursor.onFrame(OVERVIEW, NEAR, false, false, false));
        assertEquals(NONE, cursor.onFrame(NEAR, NEAR, true, false, false));
        assertEquals(NONE, cursor.onFrame(NEAR, NEAR, false, false, true));

        assertEquals(NONE, cursor.onFrame(OVERVIEW, NEAR, false, false, false));
        assertEquals(NONE, cursor.onFrame(NEAR, NEAR, false, true, true));
        assertEquals(NONE, cursor.onFrame(NEAR, NEAR, false, false, true));
    }

    @Test
    void discardsPendingGrabWhenLeavingNearOrTheSandbox() {
        var cursor = new NearCursorHandoff();

        assertEquals(NONE, cursor.onFrame(OVERVIEW, NEAR, false, false, false));
        assertEquals(NONE, cursor.onFrame(NEAR, OVERVIEW, false, false, false));
        assertEquals(NONE, cursor.onFrame(null, NEAR, false, false, true));

        assertEquals(NONE, cursor.onFrame(OVERVIEW, NEAR, false, false, false));
        cursor.clear();
        assertEquals(NONE, cursor.onFrame(null, NEAR, false, false, true));
    }
}
