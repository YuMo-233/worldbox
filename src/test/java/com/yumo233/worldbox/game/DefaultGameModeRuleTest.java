package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 开局页「默认游戏模式」（item 364）：选项只有旁观者（缺省）与创造，进沙盘时按它 setGameMode。
 * 这里只钉纯规则层：默认值、选创造被保留、非法值被拒，不涉及存档格式与旧配置迁移。
 */
class DefaultGameModeRuleTest {

    @Test
    void default_game_mode_is_spectator() {
        GameRules rules = new GameRules();
        assertEquals("spectator", rules.defaultGameMode(), "缺省必须是旁观者");
        assertFalse(rules.defaultGameModeCreative(), "缺省不是创造");
        assertEquals("spectator", rules.display(GameRules.Field.DEFAULT_GAME_MODE));
        assertEquals("旁观者", rules.displayLabel(GameRules.Field.DEFAULT_GAME_MODE));
    }

    @Test
    void creative_choice_is_kept() {
        GameRules rules = new GameRules();
        GameRules.Result result = rules.set(GameRules.Field.DEFAULT_GAME_MODE, "creative");
        assertTrue(result.ok(), "选创造必须被接受：" + result.message());
        assertEquals("creative", rules.defaultGameMode(), "选创造要保留住");
        assertTrue(rules.defaultGameModeCreative());
        assertEquals("creative", rules.display(GameRules.Field.DEFAULT_GAME_MODE));
        assertEquals("创造", rules.displayLabel(GameRules.Field.DEFAULT_GAME_MODE));

        assertTrue(rules.set(GameRules.Field.DEFAULT_GAME_MODE, "spectator").ok());
        assertEquals("spectator", rules.defaultGameMode(), "切回旁观者也要保留");
    }

    @Test
    void survival_and_adventure_are_not_choices() {
        GameRules rules = new GameRules();
        assertTrue(rules.set(GameRules.Field.DEFAULT_GAME_MODE, "creative").ok());
        assertFalse(rules.set(GameRules.Field.DEFAULT_GAME_MODE, "survival").ok(), "生存不能作为选项");
        assertFalse(rules.set(GameRules.Field.DEFAULT_GAME_MODE, "adventure").ok(), "冒险不能作为选项");
        assertEquals("creative", rules.defaultGameMode(), "被拒后旧值不许变");
    }

    @Test
    void default_game_mode_is_not_map_locked_and_not_one_of_the_ten_ui_fields() {
        assertFalse(GameRules.Field.DEFAULT_GAME_MODE.mapLocked, "开局后也能改");
        assertFalse(GameRules.UI_FIELDS.contains(GameRules.Field.DEFAULT_GAME_MODE),
                "它是简单档独立卡，不进高级档十行");
    }
}
