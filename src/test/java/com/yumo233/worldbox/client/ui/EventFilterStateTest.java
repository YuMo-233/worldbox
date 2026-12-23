package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.EnumSet;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.sim.SimEventKind;

class EventFilterStateTest {

    /** 默认档是要事：杂事不显示。 */
    @Test
    void defaultIsKey() {
        EventFilterState state = new EventFilterState();
        assertEquals(EventTier.Preset.KEY, state.preset());
        assertFalse(state.accepts(SimEventKind.CREATURE_SPAWNED));
        assertTrue(state.accepts(SimEventKind.RAID_STARTED));
    }

    /** 选预设 = 一键复位：之前的自定义被丢掉（默认决策 1）。 */
    @Test
    void selectPresetResetsCustom() {
        EventFilterState state = new EventFilterState();
        state.customize(EnumSet.of(SimEventKind.CREATURE_SPAWNED));
        assertTrue(state.custom());
        state.select(EventTier.Preset.ALL);
        assertFalse(state.custom());
        assertEquals(EventTier.Preset.ALL, state.preset());
        state.select(EventTier.Preset.KEY);
        assertFalse(state.accepts(SimEventKind.CREATURE_SPAWNED));
    }

    /** 切三档各自接受集合正确（断言 c）。 */
    @Test
    void presetsAcceptCorrectly() {
        EventFilterState state = new EventFilterState();
        state.select(EventTier.Preset.ALL);
        assertTrue(state.accepts(SimEventKind.CREATURE_SPAWNED));
        state.select(EventTier.Preset.NORMAL);
        assertFalse(state.accepts(SimEventKind.CREATURE_SPAWNED));
        assertTrue(state.accepts(SimEventKind.BATTLE));
        state.select(EventTier.Preset.KEY);
        assertFalse(state.accepts(SimEventKind.BATTLE));
    }

    /** 持久化往返：预设 + 自定义 + 自定义集合。 */
    @Test
    void persistenceRoundtrip() {
        EventFilterState state = new EventFilterState();
        state.customize(EnumSet.of(SimEventKind.RAID_WARNED, SimEventKind.BATTLE));
        EventFilterState restored = EventFilterState.fromText(state.toText());
        assertTrue(restored.custom());
        assertEquals(2, restored.visible().size());
        assertTrue(restored.accepts(SimEventKind.RAID_WARNED));
        assertTrue(restored.accepts(SimEventKind.BATTLE));
    }

    /** 写坏的持久化文本 → 回落默认档，不炸。 */
    @Test
    void garbageFallsBackToKey() {
        EventFilterState state = EventFilterState.fromText("preset=NOPE junk");
        assertEquals(EventTier.Preset.KEY, state.preset());
    }
}
