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
        assertEquals("worldSize", SetupEnter.fieldKeyForInput("input-worldSize"));
        assertEquals("worldSeed", SetupEnter.fieldKeyForInput("input-worldSeed"));
        assertEquals("startPopulation", SetupEnter.fieldKeyForInput("input-startPopulation"));
        assertEquals("settleMinDistance", SetupEnter.fieldKeyForInput("input-settleMinDistance"));
        assertEquals("marchSpeedBlocksPerDay", SetupEnter.fieldKeyForInput("input-marchSpeedBlocksPerDay"));
        assertEquals("wildAiPolities", SetupEnter.fieldKeyForInput("input-wildAiPolities"));
        assertEquals("maxGameMinutes", SetupEnter.fieldKeyForInput("input-maxGameMinutes"));
        assertEquals("globalSpeed", SetupEnter.fieldKeyForInput("input-globalSpeed"));
        assertEquals("godToolsEnabled", SetupEnter.fieldKeyForInput("input-godToolsEnabled"));
        assertEquals("warPrepDays", SetupEnter.fieldKeyForInput("input-warPrepDays"));
    }

    @Test
    void everyRuleInputHasAnEntry() {
        for (SetupButtons.RuleButton rule : SetupButtons.RULES) {
            assertEquals(rule.fieldKey(), SetupEnter.fieldKeyForInput(SetupEnter.INPUT_PREFIX + rule.fieldKey()));
        }
    }

    @Test
    void nonRuleElementsDoNotResolve() {
        assertNull(SetupEnter.fieldKeyForInput("apply-worldSize"));
        assertNull(SetupEnter.fieldKeyForInput("input-notARule"));
        assertNull(SetupEnter.fieldKeyForInput("input-"));
        assertNull(SetupEnter.fieldKeyForInput(""));
        assertNull(SetupEnter.fieldKeyForInput(null));
    }

    @Test
    void submitsFocusedFieldWithTrimmedValue() {
        Map<String, String> box = new HashMap<>();
        box.put("worldSize", "  256  ");
        Optional<SetupEnter.Submission> submission = SetupEnter.submitFor("input-worldSize", values(box));
        assertTrue(submission.isPresent());
        assertEquals(new SetupEnter.Submission("worldSize", "256"), submission.get());
    }

    @Test
    void blankValueDoesNotSubmit() {
        Map<String, String> box = new HashMap<>();
        box.put("worldSize", "   ");
        assertTrue(SetupEnter.submitFor("input-worldSize", values(box)).isEmpty());
    }

    @Test
    void missingValueDoesNotSubmit() {
        assertTrue(SetupEnter.submitFor("input-worldSize", values(new HashMap<>())).isEmpty());
        assertTrue(SetupEnter.submitFor("input-worldSize", values(Map.of("worldSeed", "1"))).isEmpty());
    }

    @Test
    void nullValueDoesNotSubmit() {
        assertTrue(SetupEnter.submitFor("input-worldSize", values(Map.of())).isEmpty());
    }

    @Test
    void unrecognizedFocusDoesNotSubmit() {
        Map<String, String> box = Map.of("worldSize", "256");
        assertTrue(SetupEnter.submitFor("apply-worldSize", values(box)).isEmpty());
        assertTrue(SetupEnter.submitFor("body", values(box)).isEmpty());
        assertTrue(SetupEnter.submitFor("input-notARule", values(box)).isEmpty());
        assertTrue(SetupEnter.submitFor(null, values(box)).isEmpty());
    }

    @Test
    void nullLookupDoesNotSubmit() {
        assertTrue(SetupEnter.submitFor("input-worldSize", null).isEmpty());
    }
}
