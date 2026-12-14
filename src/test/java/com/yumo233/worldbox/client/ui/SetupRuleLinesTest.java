package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import org.junit.jupiter.api.Test;

/**
 * 高级区十行文案的拼接。要钉的是「恒十行、按 RULES 顺序、标签与单位都走语言键」。
 */
class SetupRuleLinesTest {

    private static final String FORMAT = "worldbox.hud.setup.line_format";
    private static final String FORMAT_NOTE = "worldbox.hud.setup.line_format_note";

    /** 假字典：缺键吐键本身，与 Minecraft 的 translatable 行为一致。 */
    private static Map<String, String> dict() {
        Map<String, String> map = new LinkedHashMap<>();
        map.put(FORMAT, "%s：%s");
        map.put(FORMAT_NOTE, "%s：%s（%s）");
        map.put("worldbox.hud.setup.rule.world_size", "世界尺寸");
        map.put("worldbox.hud.setup.rule.world_seed", "世界种子");
        map.put("worldbox.hud.setup.rule.start_population", "起始人口");
        map.put("worldbox.hud.setup.rule.settle_min_distance", "边境距离");
        map.put("worldbox.hud.setup.rule.march_speed", "行军速度");
        map.put("worldbox.hud.setup.rule.wild_ai_polities", "野 AI 政体");
        map.put("worldbox.hud.setup.rule.max_game_minutes", "本局时长");
        map.put("worldbox.hud.setup.rule.global_speed", "全局倍速");
        map.put("worldbox.hud.setup.rule.god_tools", "上帝工具");
        map.put("worldbox.hud.setup.rule.war_prep_days", "备战天数");
        map.put("worldbox.hud.setup.line_note.world_size", "整张地图");
        map.put("worldbox.hud.setup.value.people", "%s 人");
        map.put("worldbox.hud.setup.value.minutes", "%s 分钟");
        map.put("worldbox.hud.setup.value.speed", "%s 倍");
        map.put("worldbox.hud.setup.value.polities", "%s 个");
        map.put("worldbox.hud.setup.opt.godToolsEnabled.true", "开");
        map.put("worldbox.hud.setup.opt.godToolsEnabled.false", "关");
        return map;
    }

    private static SetupRuleLines.Phrase phrase(Map<String, String> map) {
        return (key, args) -> {
            String template = map.getOrDefault(key, key);
            return args.length == 0 ? template : String.format(template, args);
        };
    }

    private static List<String> fields(String... items) {
        return List.of(items);
    }

    @Test
    void rendersTenLinesInRuleOrder() {
        List<String> lines = SetupRuleLines.render(fields(
                "worldSize|256", "worldSeed|2026", "startPopulation|20",
                "settleMinDistance|48", "marchSpeed|10", "wildAiPolities|3",
                "maxGameMinutes|30", "globalSpeed|1", "godToolsEnabled|true", "warPrepDays|2"),
                phrase(dict()));

        assertEquals(10, lines.size());
        assertTrue(lines.get(0).startsWith("世界尺寸：256"));
        assertTrue(lines.get(1).startsWith("世界种子：2026"));
        assertTrue(lines.get(9).startsWith("备战天数：2"));
    }

    @Test
    void noteIsAppendedWhenTheKeyExists() {
        List<String> lines = SetupRuleLines.render(fields("worldSize|256"), phrase(dict()));
        assertEquals("世界尺寸：256（整张地图）", lines.get(0));
    }

    @Test
    void missingNoteFallsBackToThePlainFormat() {
        Map<String, String> map = dict();
        map.remove("worldbox.hud.setup.line_note.world_size");
        List<String> lines = SetupRuleLines.render(fields("worldSize|256"), phrase(map));

        assertEquals("世界尺寸：256", lines.get(0));
    }

    @Test
    void missingFieldsYieldEmptyValue() {
        List<String> lines = SetupRuleLines.render(fields("worldSize|256"), phrase(dict()));
        assertEquals(10, lines.size());
        assertEquals("世界种子：", lines.get(1));
    }

    @Test
    void nullFieldsStillYieldTenLines() {
        List<String> lines = SetupRuleLines.render(null, phrase(dict()));
        assertEquals(10, lines.size());
        assertTrue(lines.get(0).startsWith("世界尺寸："));
    }

    @Test
    void unitKeysAreApplied() {
        List<String> lines = SetupRuleLines.render(fields(
                "startPopulation|20", "maxGameMinutes|30", "globalSpeed|2", "wildAiPolities|3"),
                phrase(dict()));

        assertTrue(lines.get(2).contains("20 人"));
        assertTrue(lines.get(6).contains("30 分钟"));
        assertTrue(lines.get(7).contains("2 倍"));
        assertTrue(lines.get(5).contains("3 个"));
    }

    @Test
    void booleanValueRendersOnOff() {
        List<String> lines = SetupRuleLines.render(fields("godToolsEnabled|true"), phrase(dict()));
        assertTrue(lines.get(8).contains("开"));
        assertFalse(lines.get(8).contains("true"));

        List<String> off = SetupRuleLines.render(fields("godToolsEnabled|false"), phrase(dict()));
        assertTrue(off.get(8).contains("关"));
    }

    @Test
    void missingUnitKeyKeepsRawValue() {
        Map<String, String> map = dict();
        map.remove("worldbox.hud.setup.value.people");
        List<String> lines = SetupRuleLines.render(fields("startPopulation|20"), phrase(map));
        assertTrue(lines.get(2).contains("20"));
    }

    @Test
    void extraFieldEntriesAreIgnored() {
        List<String> lines = SetupRuleLines.render(
                fields("worldSize|256", "notARule|9", "worldSize|256"), phrase(dict()));
        assertEquals(10, lines.size());
        assertEquals("世界尺寸：256（整张地图）", lines.get(0));
    }

    @Test
    void keyWithoutPipeIsIgnored() {
        List<String> lines = SetupRuleLines.render(fields("worldSize", "|256", "worldSeed|2026"), phrase(dict()));
        assertEquals(10, lines.size());
        assertEquals("世界种子：2026", lines.get(1));
    }
}
