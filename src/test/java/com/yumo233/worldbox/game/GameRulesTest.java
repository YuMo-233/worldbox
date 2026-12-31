package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;
import net.minecraft.nbt.CompoundTag;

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
        assertEquals(7200, rules.maxGameDays(), "默认 20 年 = 7200 天");
        assertEquals(1, rules.globalSpeed());
    }

    @Test
    void match_length_is_counted_in_days_not_minutes() {
        GameRules rules = new GameRules();
        assertEquals(7200, rules.maxGameDays());

        assertTrue(rules.set(GameRules.Field.MAX_GAME_DAYS, "14400").ok(), "40 年 = 14400 天要能改");
        assertEquals(14400, rules.maxGameDays());

        assertTrue(rules.set(GameRules.Field.MAX_GAME_DAYS, "0").ok(), "0 = 不限，必须收");
        assertEquals(0, rules.maxGameDays());

        assertFalse(rules.set(GameRules.Field.MAX_GAME_DAYS, "-1").ok(), "负数不收");
        assertEquals(0, rules.maxGameDays(), "不合法值不能改掉旧值");

        assertFalse(rules.set(GameRules.Field.MAX_GAME_DAYS, "36001").ok(), "超过上限 100 年不收");
        assertEquals(0, rules.maxGameDays());

        assertTrue(rules.set(GameRules.Field.MAX_GAME_DAYS, "36000").ok(), "100 年这一档要收");
        assertEquals(36000, rules.maxGameDays());
    }

    @Test
    void natural_disasters_uses_config_for_old_saves_and_preserves_explicit_choices() {
        GameRules rules = new GameRules();
        GameRules.Field field = GameRules.Field.AUTO_DISASTERS;
        CompoundTag oldSave = rules.save(new CompoundTag());
        assertFalse(oldSave.contains(field.key));
        rules.loadFrom(oldSave);
        assertFalse(rules.autoDisasters(false));
        assertTrue(rules.autoDisasters(true));

        assertTrue(rules.set(field, "false").ok());
        assertFalse(rules.set(field, "maybe").ok());
        CompoundTag savedOff = rules.save(new CompoundTag());
        assertTrue(savedOff.contains(field.key));
        GameRules restored = new GameRules();
        restored.loadFrom(savedOff);
        assertFalse(restored.autoDisasters(true));

        assertTrue(rules.set(field, "true").ok());
        restored.loadFrom(rules.save(new CompoundTag()));
        assertTrue(restored.autoDisasters(false));
        restored.loadFrom(oldSave);
        assertFalse(restored.autoDisasters(false));
        assertTrue(restored.autoDisasters(true));
    }

    @Test
    void wild_ai_and_god_tools_default_on() {
        GameRules rules = new GameRules();
        assertEquals(3, rules.wildAiPolities(), "野生 AI 默认必须是 3");
        assertTrue(rules.godToolsEnabled(), "上帝工具默认必须是开");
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
        assertEquals(3, rules.wildAiPolities());

        GameRules.Result speed = rules.set(GameRules.Field.GLOBAL_SPEED, "3");
        assertFalse(speed.ok());
        assertEquals(1, rules.globalSpeed());
    }

    /**
     * 状态行是玩家读的：要写「已改：上帝工具 = 开」，不许把 {@code godToolsEnabled = true}
     * 这种机器写法糊上去（截图里那行漏键名就是这么来的）。
     */
    @Test
    void status_message_reads_by_label_not_by_camel_case_key() {
        GameRules on = new GameRules();
        GameRules.Result enabled = on.set(GameRules.Field.GOD_TOOLS_ENABLED, "true");
        assertTrue(enabled.ok(), "上帝工具打开必须成功：" + enabled.message());
        assertEquals("已改：上帝工具 = 开", enabled.message());

        GameRules off = new GameRules();
        assertEquals("已改：上帝工具 = 关", off.set(GameRules.Field.GOD_TOOLS_ENABLED, "false").message());

        GameRules days = new GameRules();
        String message = days.set(GameRules.Field.MAX_GAME_DAYS, "0").message();
        assertTrue(message.startsWith("已改：这局打多久 = "), "状态行要用卡名，实际：" + message);
        assertFalse(message.matches(".*[a-z][A-Z].*"), "状态行不许出现驼峰字段名：" + message);

        // 每个字段都得有给人看的中文短名，别让哪个新字段又漏出去
        for (GameRules.Field field : GameRules.Field.values()) {
            assertFalse(field.label.isBlank(), field.key + " 没有中文短名");
            assertFalse(field.label.equals(field.key), field.key + " 的短名还是键名本身");
        }
    }
}
