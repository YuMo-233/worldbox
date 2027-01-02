package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

final class RealmQuestionPressTest {
    private static final int PRIMARY = 0;
    private static final int SECONDARY = 1;
    private static final Intent ACCEPT = new Intent(1, "accept");

    @Test
    void commitsOnlyWhenOriginalQuestionAndActionStillMatch() {
        var press = new RealmQuestionPress<Intent>();
        press.press(PRIMARY, true, ACCEPT);
        var release = press.release(PRIMARY, new Intent(1, "accept"));
        assertTrue(release.consumed());
        assertEquals(ACCEPT, release.intent());
        assertFalse(press.release(PRIMARY, ACCEPT).consumed());
    }

    @Test
    void replacedQuestionAndDifferentButtonConsumeWithoutCommitting() {
        var press = new RealmQuestionPress<Intent>();
        press.press(PRIMARY, true, ACCEPT);
        var nextQuestion = press.release(PRIMARY, new Intent(2, "accept"));
        assertTrue(nextQuestion.consumed());
        assertNull(nextQuestion.intent());

        press.press(PRIMARY, true, ACCEPT);
        var differentButton = press.release(PRIMARY, new Intent(1, "reject"));
        assertTrue(differentButton.consumed());
        assertNull(differentButton.intent());
    }

    @Test
    void canceledActionRetainsOnlyTheCardOwnedRelease() {
        var press = new RealmQuestionPress<Intent>();
        press.press(PRIMARY, true, ACCEPT);
        press.cancelAction();
        assertFalse(press.release(SECONDARY, null).consumed());
        var release = press.release(PRIMARY, ACCEPT);
        assertTrue(release.consumed());
        assertNull(release.intent());
    }

    @Test
    void cardBackgroundAndRightButtonCannotStartWorldGesturesOrAnswer() {
        var press = new RealmQuestionPress<Intent>();
        press.press(PRIMARY, true, null);
        press.press(SECONDARY, true, null);
        var secondary = press.release(SECONDARY, null);
        assertTrue(secondary.consumed());
        assertNull(secondary.intent());
        var primary = press.release(PRIMARY, ACCEPT);
        assertTrue(primary.consumed());
        assertNull(primary.intent());
    }

    @Test
    void pressingOutsideAndReleasingOnConfirmDoesNotAnswer() {
        var press = new RealmQuestionPress<Intent>();
        press.press(PRIMARY, false, null);
        var release = press.release(PRIMARY, ACCEPT);
        assertFalse(release.consumed());
        assertNull(release.intent());
    }

    @Test
    void draggingAwayDisarmsTheOriginalButtonEvenOnReturn() {
        var press = new RealmQuestionPress<Intent>();
        press.press(PRIMARY, true, ACCEPT);
        press.retainOnly(ACCEPT);
        press.retainOnly(null);
        var release = press.release(PRIMARY, ACCEPT);
        assertTrue(release.consumed());
        assertNull(release.intent());
    }

    private record Intent(int question, String action) {}
}
