package com.yumo233.worldbox.advisor;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertSame;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import org.lwjgl.glfw.GLFW;

class TrialOfficeScreenTest {
    @Test void tabCyclesAvailableButtonsInBothDirections() {
        assertEquals(0, TrialOfficeScreen.nextFocusIndex(3, -1, false));
        assertEquals(2, TrialOfficeScreen.nextFocusIndex(3, -1, true));
        assertEquals(1, TrialOfficeScreen.nextFocusIndex(3, 0, false));
        assertEquals(1, TrialOfficeScreen.nextFocusIndex(3, 2, true));
        assertEquals(0, TrialOfficeScreen.nextFocusIndex(3, 2, false));
        assertEquals(2, TrialOfficeScreen.nextFocusIndex(3, 0, true));
        assertEquals(-1, TrialOfficeScreen.nextFocusIndex(0, -1, false));
    }

    @Test void scrollMovesOnlyEnoughToRevealTheFocusedButton() {
        assertEquals(-10.0, TrialOfficeScreen.focusScrollDelta(40, 60, 30, 58));
        assertEquals(12.0, TrialOfficeScreen.focusScrollDelta(40, 60, 84, 112));
        assertEquals(0.0, TrialOfficeScreen.focusScrollDelta(40, 60, 40, 68));
        assertEquals(0.0, TrialOfficeScreen.focusScrollDelta(40, 60, 72, 100));
    }

    @Test void bothInputPathsMoveFocusOncePerTabPress() {
        var keyboard = new TrialOfficeScreen.KeyboardState<>();
        for (int press = 0; press < 13; press++) {
            assertTrue(keyboard.pressTab());
            assertFalse(keyboard.pressTab());
            assertTrue(keyboard.releaseTab());
            assertFalse(keyboard.releaseTab());
        }
    }

    @Test void repeatedActivationAndDuplicateReleaseSubmitOnlyOnce() {
        var keyboard = new TrialOfficeScreen.KeyboardState<>();
        Object focused = new Object();
        keyboard.pressActivation(GLFW.GLFW_KEY_ENTER, focused);
        keyboard.pressActivation(GLFW.GLFW_KEY_ENTER, new Object());
        assertNull(keyboard.releaseActivation(GLFW.GLFW_KEY_KP_ENTER));
        assertSame(focused, keyboard.releaseActivation(GLFW.GLFW_KEY_ENTER));
        assertNull(keyboard.releaseActivation(GLFW.GLFW_KEY_ENTER));
    }

    @Test void losingFocusWhileHeldCancelsActivationUntilTheNextPress() {
        var keyboard = new TrialOfficeScreen.KeyboardState<>();
        Object focused = new Object();
        keyboard.pressActivation(GLFW.GLFW_KEY_SPACE, focused);
        keyboard.cancelActivation();
        keyboard.pressActivation(GLFW.GLFW_KEY_SPACE, focused);
        assertNull(keyboard.releaseActivation(GLFW.GLFW_KEY_SPACE));
        keyboard.pressActivation(GLFW.GLFW_KEY_SPACE, focused);
        assertSame(focused, keyboard.releaseActivation(GLFW.GLFW_KEY_SPACE));
    }

    @Test void bothEnterKeysAndSpaceActivate() {
        assertTrue(TrialOfficeScreen.activationKey(GLFW.GLFW_KEY_ENTER));
        assertTrue(TrialOfficeScreen.activationKey(GLFW.GLFW_KEY_KP_ENTER));
        assertTrue(TrialOfficeScreen.activationKey(GLFW.GLFW_KEY_SPACE));
        assertFalse(TrialOfficeScreen.activationKey(GLFW.GLFW_KEY_TAB));
    }
}
