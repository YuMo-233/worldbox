package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/** 对局规则：默认值（G89）与范围校验。 */
class GameRulesTest {

    @Test
    void defaults_match_the_contract() {
        GameRules rules = new GameRules();
        assertEquals(1024, rules.worldSize());
        assertEquals(0L, rules.worldSeed());
        assertEquals(20, rules.startPopulation());
        assertEquals(100, rules.settleMinDistance());
        assertEquals(4, rules.marchSpeedBlocksPerDay());
        assertEquals(60, rules.maxGameMinutes());
        assertEquals(1, rules.globalSpeed());
    }

    @Test
    void wild_ai_and_god_tools_default_off() {
        GameRules rules = new GameRules();
        assertEquals(0, rules.wildAiPolities(), "野生 AI 默认必须是 0");
        assertFalse(rules.godToolsEnabled(), "上帝工具默认必须是关");
    }

    @Test
    void out_of_range_values_are_rejected_without_changing_the_old_value() {
        GameRules rules = new GameRules();

        GameRules.Result size = rules.set(GameRules.Field.WORLD_SIZE, "99999");
        assertFalse(size.ok());
        assertTrue(size.message().contains("128~2048"));
        assertEquals(1024, rules.worldSize());

        GameRules.Result wild = rules.set(GameRules.Field.WILD_AI_POLITIES, "99");
        assertFalse(wild.ok());
        assertTrue(wild.message().contains("0~8"));
        assertEquals(0, rules.wildAiPolities());

        GameRules.Result speed = rules.set(GameRules.Field.GLOBAL_SPEED, "3");
        assertFalse(speed.ok());
        assertEquals(1, rules.globalSpeed());
    }
}
