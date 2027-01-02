package com.yumo233.worldbox.client.ui;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.god.GodActionKind;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class GodStrokeTest {
    private final GodStroke stroke = new GodStroke();

    @Test
    void eachGestureStartsWithOneActionAvailable() {
        for (GodActionKind kind : GodActionKind.values()) {
            stroke.begin(kind);
            assertTrue(stroke.applyAt(12, 34, 100L, 12), kind.id());
            stroke.end();
            assertFalse(stroke.applyAt(40, 50, 3000L, 12), kind.id());
            stroke.begin(kind);
            assertTrue(stroke.applyAt(12, 34, 120L, 12), kind.id());
            stroke.end();
        }
    }

    @Test
    void terrainRequiresBothElapsedTimeAndMovementAmongCells() {
        stroke.begin(GodActionKind.SCULPT_RAISE);
        assertTrue(stroke.applyAt(12, 34, 100L, 12));
        assertFalse(stroke.applyAt(30, 34, 200L, 12));
        assertFalse(stroke.applyAt(12, 34, 500L, 12));
        assertFalse(stroke.applyAt(14, 34, 500L, 12));
        assertTrue(stroke.applyAt(15, 34, 500L, 12));
        assertFalse(stroke.applyAt(200, 34, 501L, 12));
        assertTrue(stroke.applyAt(200, 34, 610L, 12));
    }

    @Test
    void largerBrushSlowsRepeatedTerrainActions() {
        stroke.begin(GodActionKind.SCULPT_LOWER);
        assertTrue(stroke.applyAt(0, 0, 0L, 256));
        assertFalse(stroke.applyAt(100, 0, 1000L, 256));
        assertFalse(stroke.applyAt(63, 0, 2200L, 256));
        assertTrue(stroke.applyAt(64, 0, 2200L, 256));
    }

    @Test
    void disastersCanRepeatAtDifferentCellsWithTheirOwnCadence() {
        for (GodActionKind kind : new GodActionKind[] {GodActionKind.DISASTER_FIRE,
                GodActionKind.DISASTER_PLAGUE, GodActionKind.DISASTER_QUAKE}) {
            assertTrue(GodStroke.brush(kind), kind.id());
            stroke.begin(kind);
            assertTrue(stroke.applyAt(5, 5, 0L, 12), kind.id());
            assertFalse(stroke.applyAt(50, 50, 10L, 12), kind.id());
            assertFalse(stroke.applyAt(5, 5, 1000L, 12), kind.id());
            assertTrue(stroke.applyAt(50, 50, 1000L, 12), kind.id());
        }
    }

    @Test
    void settlementUsesAMapTargetAndRunsOncePerGesture() {
        GodActionKind kind = GodActionKind.SETTLE;
        assertTrue(GodStroke.usesPoint(kind));
        assertFalse(GodStroke.brush(kind));
        stroke.begin(kind);
        assertTrue(stroke.applyAt(5, 5, 0L, 12));
        assertFalse(stroke.applyAt(50, 50, 1000L, 12));
        stroke.end();
        stroke.begin(kind);
        assertTrue(stroke.applyAt(50, 50, 1000L, 12));
    }

    @Test
    void actionsWithoutMapTargetsRunOnlyOncePerPress() {
        for (GodActionKind kind : new GodActionKind[] {GodActionKind.SCULPT_UNDO, GodActionKind.ORDER_EXPAND,
                GodActionKind.ORDER_ATTACK, GodActionKind.VIEW_GOD_ON, GodActionKind.VIEW_GOD_OFF}) {
            assertFalse(GodStroke.usesPoint(kind), kind.id());
            stroke.begin(kind);
            assertTrue(stroke.applyAt(0, 0, 0L, 12), kind.id());
            assertFalse(stroke.applyAt(50, 50, 3000L, 12), kind.id());
        }
    }
}
