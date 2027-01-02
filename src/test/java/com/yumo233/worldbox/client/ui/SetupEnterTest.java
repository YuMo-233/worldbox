package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.HashMap;
import java.util.Map;
import java.util.Optional;
import org.junit.jupiter.api.Test;

/**
 * 输入框按回车的提交判定。要钉的是「认焦点元素、认不出就什么都不发」：
 * 十行输入挨在一起，按「最后一个输入过的」猜会写错规则。
 */
class SetupEnterTest {

    private static SetupEnter.ValueLookup values(Map<String, String> map) {
        return map::get;
    }

    @Test
    void onlyEnterKeyCounts() {
        assertTrue(SetupEnter.isEnter(SetupEnter.ENTER_KEY));
        assertFalse(SetupEnter.isEnter(null));
        assertFalse(SetupEnter.isEnter("ArrowUp"));
        assertFalse(SetupEnter.isEnter("Escape"));
        assertFalse(SetupEnter.isEnter("Enter\n"));
    }

    @Test
    void inputIdMapsToFieldKey() {
        assertEquals("startPopulation", SetupEnter.fieldKeyForInput("input-startPopulation"));
        assertEquals("settleMinDistance", SetupEnter.fieldKeyForInput("input-settleMinDistance"));
        assertEquals("marchSpeedBlocksPerDay", SetupEnter.fieldKeyForInput("input-marchSpeedBlocksPerDay"));
        assertEquals("maxGameDays", SetupEnter.fieldKeyForInput("input-maxGameDays"));
        assertEquals("globalSpeed", SetupEnter.fieldKeyForInput("input-globalSpeed"));
        assertEquals("warPrepDays", SetupEnter.fieldKeyForInput("input-warPrepDays"));
    }

    @Test
    void map_fields_cannot_be_submitted_from_inputs() {
        for (String id : new String[]{"input-worldSize", "input-worldSeed", "input-wildAiPolities"}) {
            assertNull(SetupEnter.fieldKeyForInput(id));
            assertTrue(SetupEnter.submitFor(id, field -> "1").isEmpty());
        }
    }

    @Test
    void boolean_setting_does_not_submit_as_a_numeric_input() {
        assertNull(SetupEnter.fieldKeyForInput("value-godToolsEnabled"));
        assertNull(SetupEnter.fieldKeyForInput("input-godToolsEnabled"));
        assertTrue(SetupEnter.submitFor(SetupButtons.GOD_TOOLS_TOGGLE, values(Map.of())).isEmpty());
    }

    @Test
    void nonRuleElementsDoNotResolve() {
        assertNull(SetupEnter.fieldKeyForInput("ui-start"));
        assertNull(SetupEnter.fieldKeyForInput("input-notARule"));
        assertNull(SetupEnter.fieldKeyForInput("input-"));
        assertNull(SetupEnter.fieldKeyForInput(""));
        assertNull(SetupEnter.fieldKeyForInput(null));
    }

    @Test
    void submitsFocusedFieldWithTrimmedValue() {
        Map<String, String> box = new HashMap<>();
        box.put("startPopulation", "  40  ");
        Optional<SetupEnter.Submission> submission = SetupEnter.submitFor("input-startPopulation", values(box));
        assertTrue(submission.isPresent());
        assertEquals(new SetupEnter.Submission("startPopulation", "40"), submission.get());
    }

    @Test
    void blankValueDoesNotSubmit() {
        Map<String, String> box = new HashMap<>();
        box.put("startPopulation", "   ");
        assertTrue(SetupEnter.submitFor("input-startPopulation", values(box)).isEmpty());
    }

    @Test
    void missingValueDoesNotSubmit() {
        assertTrue(SetupEnter.submitFor("input-startPopulation", values(new HashMap<>())).isEmpty());
        assertTrue(SetupEnter.submitFor("input-startPopulation", values(Map.of("worldSeed", "1"))).isEmpty());
    }

    @Test
    void nullValueDoesNotSubmit() {
        assertTrue(SetupEnter.submitFor("input-startPopulation", values(Map.of())).isEmpty());
    }

    @Test
    void unrecognizedFocusDoesNotSubmit() {
        Map<String, String> box = Map.of("worldSize", "256");
        assertTrue(SetupEnter.submitFor("ui-start", values(box)).isEmpty());
        assertTrue(SetupEnter.submitFor("body", values(box)).isEmpty());
        assertTrue(SetupEnter.submitFor("input-notARule", values(box)).isEmpty());
        assertTrue(SetupEnter.submitFor(null, values(box)).isEmpty());
    }

    @Test
    void nullLookupDoesNotSubmit() {
        assertTrue(SetupEnter.submitFor("input-worldSize", null).isEmpty());
    }
}
