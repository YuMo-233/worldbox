package com.yumo233.worldbox.net;

import com.yumo233.worldbox.game.GamePhase;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class RealmQuestionServerTest {
    @Test
    void allowsFreeSandboxRepliesAndRequiresMembershipOnceARoundStarts() {
        assertTrue(RealmQuestionServer.allowsReplies(GamePhase.IDLE, false, false));
        assertFalse(RealmQuestionServer.allowsReplies(GamePhase.RUNNING, false, false));
        assertTrue(RealmQuestionServer.allowsReplies(GamePhase.RUNNING, false, true));
        assertFalse(RealmQuestionServer.allowsReplies(GamePhase.PLACING, false, false));
        assertFalse(RealmQuestionServer.allowsReplies(GamePhase.ENDED, false, false));
    }

    @Test
    void restrictsTrialRepliesToActiveCommanders() {
        assertFalse(RealmQuestionServer.allowsReplies(GamePhase.IDLE, true, false));
        assertFalse(RealmQuestionServer.allowsReplies(GamePhase.PLACING, true, true));
        assertFalse(RealmQuestionServer.allowsReplies(GamePhase.RUNNING, true, false));
        assertTrue(RealmQuestionServer.allowsReplies(GamePhase.RUNNING, true, true));
        assertFalse(RealmQuestionServer.allowsReplies(GamePhase.ENDED, true, true));
    }
}
