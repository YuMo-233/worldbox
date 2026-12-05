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

    /** 第十项规则 warPrepDays：默认 5，范围 3~7，不是 mapLocked（开局后能改）。 */
    @Test
    void war_prep_days_defaults_to_five_and_is_not_map_locked() {
        GameRules rules = new GameRules();
        assertEquals(5, rules.warPrepDays(), "warPrepDays 默认必须是 5");
        assertFalse(GameRules.Field.WAR_PREP_DAYS.mapLocked, "warPrepDays 必须是热项，开局后也能改");

        GameRules.Result low = rules.set(GameRules.Field.WAR_PREP_DAYS, "2");
        assertFalse(low.ok(), "2 天在范围外，必须被拒");
        assertTrue(low.message().contains("3~7"), "拒绝原因要写清范围，实际：" + low.message());
        assertEquals(5, rules.warPrepDays(), "被拒之后旧值不许变");

        GameRules.Result high = rules.set(GameRules.Field.WAR_PREP_DAYS, "8");
        assertFalse(high.ok(), "8 天在范围外，必须被拒");
        assertTrue(high.message().contains("3~7"));
        assertEquals(5, rules.warPrepDays());

        GameRules.Result ok = rules.set(GameRules.Field.WAR_PREP_DAYS, "7");
        assertTrue(ok.ok(), "7 天在范围内，必须成功：" + ok.message());
        assertEquals(7, rules.warPrepDays());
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
