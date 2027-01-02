package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;

import java.util.List;

import org.junit.jupiter.api.Test;

class ToolGridScrollTest {
    @Test
    void wideViewportShowsAllEightToolsInRowOrder() {
        int width = ToolGridScroll.WIDE_COLUMNS;
        assertEquals(4, width);
        assertEquals(4, ToolGridScroll.columnCount(8));
        assertEquals(List.of(0, 1, 2, 3, 4, 5, 6, 7), ToolGridScroll.visibleIndices(8, width, 0));
        assertEquals(0, ToolGridScroll.scroll(8, width, 0, -1.0D));
        assertEquals(0, ToolGridScroll.scroll(8, width, 0, 1.0D));
    }

    @Test
    void narrowViewportMovesBothRowsOneColumnAndStopsAtEachEnd() {
        int width = ToolGridScroll.NARROW_COLUMNS;
        assertEquals(3, width);
        assertEquals(List.of(0, 1, 2, 4, 5, 6), ToolGridScroll.visibleIndices(8, width, 0));
        assertEquals(0, ToolGridScroll.scroll(8, width, 0, 1.0D));

        int right = ToolGridScroll.scroll(8, width, 0, -0.25D);
        assertEquals(1, right);
        assertEquals(List.of(1, 2, 3, 5, 6, 7), ToolGridScroll.visibleIndices(8, width, right));
        assertEquals(right, ToolGridScroll.scroll(8, width, right, -1.0D));
        assertEquals(0, ToolGridScroll.scroll(8, width, right, 1.0D));
    }

    @Test
    void largerGridMovesOneColumnPerEventAndClampsWhenResized() {
        int narrow = ToolGridScroll.NARROW_COLUMNS;
        int wide = ToolGridScroll.WIDE_COLUMNS;
        int firstStep = ToolGridScroll.scroll(12, narrow, 0, -5.0D);
        assertEquals(1, firstStep);
        assertEquals(2, ToolGridScroll.scroll(12, narrow, firstStep, -1.0D));
        assertEquals(List.of(3, 4, 5, 9, 10, 11), ToolGridScroll.visibleIndices(12, narrow, 3));
        assertEquals(2, ToolGridScroll.clampOffset(12, wide, 3));
        assertEquals(List.of(2, 3, 4, 5, 8, 9, 10, 11), ToolGridScroll.visibleIndices(12, wide, 3));
    }

    @Test
    void oddAndEmptyGridsOnlyExposeExistingTools() {
        int width = ToolGridScroll.NARROW_COLUMNS;
        assertEquals(4, ToolGridScroll.columnCount(7));
        assertEquals(List.of(1, 2, 3, 5, 6), ToolGridScroll.visibleIndices(7, width, 1));
        assertEquals(List.of(0), ToolGridScroll.visibleIndices(1, width, 1));
        assertEquals(List.of(), ToolGridScroll.visibleIndices(0, width, 1));
    }

    @Test
    void invalidDeltasDoNotMoveTheViewport() {
        int width = ToolGridScroll.NARROW_COLUMNS;
        assertEquals(1, ToolGridScroll.scroll(8, width, 1, 0.0D));
        assertEquals(1, ToolGridScroll.scroll(8, width, 1, Double.NaN));
        assertEquals(1, ToolGridScroll.scroll(8, width, 1, Double.POSITIVE_INFINITY));
    }
}
