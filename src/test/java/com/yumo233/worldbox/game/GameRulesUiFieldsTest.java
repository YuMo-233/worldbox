package com.yumo233.worldbox.game;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * 「对局设置」界面能改的规则：口径、默认值、热改行为。
 *
 * <p>{@link GameRules#UI_FIELDS} 是界面与状态包共用的唯一清单——少一条玩家就得回去背指令，
 * 多一条界面会显示一个没有输入框的规则。简单档的六张卡是它的子集，高级档十项必须全在，
 * 这里把清单钉死，并把「十条都能改、改完立刻是新的」一起测掉
 * （{@code GameService.setRule} 的热生效最终也是落到这个 set）。</p>
 */
class GameRulesUiFieldsTest {

    @Test
    void ui_fields_are_exactly_the_ten_the_advanced_section_needs() {
        List<String> keys = new ArrayList<>();
        for (GameRules.Field field : GameRules.UI_FIELDS) {
            keys.add(field.key);
        }
        assertEquals(List.of("worldSize", "worldSeed", "startPopulation", "settleMinDistance",
                "marchSpeedBlocksPerDay", "wildAiPolities", "maxGameMinutes", "globalSpeed",
                "godToolsEnabled", "warPrepDays"), keys,
                "高级设置要能改全部十条规则，顺序也要和页面一致");
    }

    @Test
    void every_ui_field_is_editable_and_reports_the_new_value() {
        GameRules rules = new GameRules();
        // 每条规则给一个合法的新值，改完 display 立刻反映新值（热生效的前提）
        List<String> wanted = List.of("512", "20261206", "30", "200", "8", "4", "120", "4", "true", "6");
        for (int i = 0; i < GameRules.UI_FIELDS.size(); i++) {
            GameRules.Field field = GameRules.UI_FIELDS.get(i);
            GameRules.Result result = rules.set(field, wanted.get(i));
            assertTrue(result.ok(), field.key + " 改成 " + wanted.get(i) + " 应该成功：" + result.message());
            assertEquals(wanted.get(i), rules.display(field), field.key + " 改完要立刻是新值");
        }
    }

    @Test
    void map_fields_are_the_only_locked_ones() {
        for (GameRules.Field field : GameRules.UI_FIELDS) {
            boolean mapField = field == GameRules.Field.WORLD_SIZE || field == GameRules.Field.WORLD_SEED;
            assertEquals(mapField, field.mapLocked, field.key + " 的开局锁定属性和约定不一致");
        }
    }

    @Test
    void bad_values_are_rejected_and_keep_the_old_value() {
        GameRules rules = new GameRules();
        int before = rules.worldSize();
        GameRules.Result result = rules.set(GameRules.Field.WORLD_SIZE, "99999");
        assertFalse(result.ok(), "世界大小超上限必须拒绝");
        assertEquals(before, rules.worldSize(), "被拒之后旧值不许变");

        GameRules.Result speed = rules.set(GameRules.Field.GLOBAL_SPEED, "3");
        assertFalse(speed.ok(), "全局速度只允许 1/2/4/8");
        assertEquals(1, rules.globalSpeed());

        GameRules.Result god = rules.set(GameRules.Field.GOD_TOOLS_ENABLED, "maybe");
        assertFalse(god.ok(), "上帝工具开关只认 true/false");
        assertFalse(rules.godToolsEnabled());
    }

    @Test
    void every_ui_field_has_a_working_key_lookup() {
        for (GameRules.Field field : GameRules.UI_FIELDS) {
            assertNotNull(GameRules.Field.byKey(field.key), field.key + " 必须能按字符串反查（网络包只传字符串）");
            assertNotNull(field.key, "字段键不能是空");
            assertTrue(field.key.chars().allMatch(ch -> Character.isLetterOrDigit(ch)),
                    "字段键只能由字母数字组成，别带分隔符：" + field.key);
        }
    }

    @Test
    void rules_text_is_chinese_and_has_no_camel_case_or_equals() {
        GameRules rules = new GameRules();
        String text = rules.describeLines();
        assertFalse(text.contains(" = "), "面向玩家的规则文本不许出现等号：" + text);
        for (String camel : List.of("worldSize", "worldSeed", "startPopulation", "settleMinDistance",
                "marchSpeedBlocksPerDay", "wildAiPolities", "maxGameMinutes", "globalSpeed",
                "godToolsEnabled", "warPrepDays")) {
            assertFalse(text.contains(camel), "规则文本不许出现驼峰字段名 " + camel + "：" + text);
        }
        for (String label : List.of("世界大小", "种子", "开局人口", "边境距离", "行军速度",
                "野外部落", "单局时长", "全局速度", "上帝工具", "备战天数")) {
            assertTrue(text.contains(label), "规则文本要带中文标签「" + label + "」：" + text);
        }
        // 十行一条不少：界面「当前规则」区正好摆十行
        assertEquals(10, text.split("\n").length, "规则文本要一行一条：" + text);
    }
}
