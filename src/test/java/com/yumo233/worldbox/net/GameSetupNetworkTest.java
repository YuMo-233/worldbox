package com.yumo233.worldbox.net;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import com.yumo233.worldbox.game.GameService;
import org.junit.jupiter.api.Test;

class GameSetupNetworkTest {
    @Test
    void chat_keeps_rule_failures_and_match_actions() {
        GameSetupActionPayload rule = GameSetupActionPayload.ofRule("autoDisasters", "true");
        GameSetupActionPayload start = new GameSetupActionPayload(GameSetupActionPayload.ACTION_START, "", "");

        assertFalse(GameSetupNetwork.shouldPostChat(rule, GameService.Outcome.ok("已改")));
        assertTrue(GameSetupNetwork.shouldPostChat(rule, GameService.Outcome.fail("权限不足")));
        assertTrue(GameSetupNetwork.shouldPostChat(start, GameService.Outcome.ok("对局开始")));
    }
}
