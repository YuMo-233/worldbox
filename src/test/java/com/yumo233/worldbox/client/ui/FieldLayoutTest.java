package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.*;
import com.yumo233.worldbox.sandbox.SandboxParams;
import org.junit.jupiter.api.Test;

class FieldLayoutTest {
    @Test void openToolsLimitTheScrollingBodyAndKeepTheTitleFree() {
        var f = FieldLayout.measure(640, 360);
        var tools = new GodPanelLayout.Box(254, 189, 374, 169);
        for (boolean expanded : new boolean[] {false, true}) {
            int limit = f.selectionLimit(expanded, tools);
            assertTrue(f.railTop() + limit + GodPanelLayout.GAP <= tools.y());
            assertTrue(f.compactSelection(limit));
            assertTrue(f.detailLimit(limit) >= 5 * 18);
            assertEquals(limit - 30, f.detailLimit(limit));
            assertFalse(f.compactSelection(f.selectionLimit(expanded)));
            assertTrue(f.selectionLimit(expanded, null) > limit);
        }
        assertFalse(f.singleRow(tools));
        var wide = FieldLayout.measure(1280, 720);
        var centered = new GodPanelLayout.Box(330, 484, 620, 234);
        assertEquals(wide.selectionLimit(true), wide.selectionLimit(true, centered));
        var shortView = FieldLayout.measure(427, 240);
        var large = new GodPanelLayout.Box(26.5, 67, 374, 171);
        assertTrue(shortView.singleRow(large));
        assertFalse(shortView.singleRow(null));
        assertTrue(shortView.singleRowTop() >= 31 + GodPanelLayout.GAP);
        assertTrue(shortView.singleRowTop() + 24 + GodPanelLayout.GAP <= large.y());
    }

    @Test void legendMovesBesideRealObstaclesAndReturnsAfterToast() {
        var f = FieldLayout.measure(427, 240);
        var throne = new GodPanelLayout.Box(f.width() - f.throneRight(true) - 197, f.throneTop(true), 197, 49);
        var selection = new GodPanelLayout.Box(267, 64, 154, f.selectionLimit(false));
        var tools = new GodPanelLayout.Box(61.5, 170, 304, 68);
        var log = new GodPanelLayout.Box(6, 38, 140, 63);
        assertFalse(throne.overlaps(log));
        assertFalse(throne.overlaps(selection));
        assertFalse(throne.overlaps(tools));
        assertFalse(selection.overlaps(tools));
        assertTrue(f.selectionLimit(false) >= 24 + 4 * 18 + 6);
        assertTrue(f.detailLimit(f.selectionLimit(false)) >= 4 * 18);
        assertEquals(f.selectionLimit(true) - 30, f.detailLimit(f.selectionLimit(true)));
        var wide = FieldLayout.measure(1280, 720);
        assertEquals(wide.selectionLimit(true) - 35, wide.detailLimit(wide.selectionLimit(true)));
        // 结算打开时工具栏让位，收回后才有空间显示成就。
        assertNull(EndingHudSlot.toastSlot(427, 240, 38, 136, java.util.List.of(tools)));
        var score = new GodPanelLayout.Box(6, 38, 415, 136);
        double[] slot = EndingHudSlot.toastSlot(427, 240, 38, 136, java.util.List.of(score));
        assertNotNull(slot);
        assertTrue(slot[1] >= 1);
        var toast = new GodPanelLayout.Box(slot[0], 180, 220, 22);
        for (var blocks : java.util.List.of(java.util.List.of(throne, selection, tools, log),
                java.util.List.of(toast, score), java.util.List.of(throne, tools))) {
            var legend = f.legend(106, 20, blocks);
            assertTrue(legend.x() >= 4 && legend.right() <= f.width() - 4);
            assertTrue(legend.y() >= 36 && legend.bottom() <= f.height() - 36);
            assertFalse(blocks.stream().anyMatch(legend::overlaps));
        }
        var restored = f.legend(106, 20, java.util.List.of(GodDock.stripBox(tools, 427, 240)));
        assertEquals(421, restored.right());
        assertEquals(202, restored.bottom());
    }

    @Test void everyScaleLeavesMapSpace() {
        for (int w : new int[] {320, 360, 391, 392, 409, 410, 427, 480, 589, 590, 609, 610, 640, 743, 744, 787, 788, 854, 1280, 1920, 2560}) {
            for (int scale = 1; scale <= Math.min(8, w / 320); scale++) {
                int width = (w + scale - 1) / scale;
                int height = Math.max(240, width * 9 / 16);
                FieldLayout f = FieldLayout.measure(width, height);
                int row = f.ledgerWidth() + 12 + (f.stacked() ? 0 : 6 + f.controlsWidth())
                        + (f.inlineClock() ? 206 : 0);
                assertTrue(row <= width, () -> "时钟覆盖状态栏 " + f);
                assertTrue(f.ledgerWidth() >= 270, () -> "顶栏无处容纳五项状态 " + f);
                assertTrue(f.reportTop() <= f.railTop());
                assertTrue(f.reportWidth() + f.selectionWidth() + 24 <= width);
                if (width >= 410) assertTrue(width - f.reportWidth() - f.selectionWidth() >= width / 4);
                if (width >= 590) assertTrue(f.reportWidth() <= width / 4);
                assertTrue(f.railTop() + f.railLimit() <= height - 82);
                assertTrue(f.railLimit() >= 72);
                assertTrue(f.noticeTop() + 42 <= height - 62);
                assertTrue(f.noticeWidth() + 16 <= width);
                assertTrue(f.noticeLeft() + f.noticeWidth() <= width - f.selectionWidth() - 12);
                assertTrue(f.throneWidth(true) + f.throneRight(true) <= width - 6);
                assertTrue(f.railTop() + f.selectionLimit(false) <= height - 62);
                if (f.narrowCenter()) {
                    assertTrue(f.throneRight(true) > f.selectionWidth() + 6);
                    assertTrue(f.throneTop(true) + 49 < height - 62);
                    assertTrue(f.noticeTop() >= f.reportTop() + 44);
                } else {
                    assertTrue(f.throneRight(true) > f.selectionWidth() + 6);
                    assertTrue((width - f.noticeWidth()) / 2 >= f.selectionWidth() + 12);
                }
            }
        }
    }

    @Test void entryDoesNotDependOnAnEmptyChunk() {
        SandboxParams params = new SandboxParams(512);
        assertTrue(params.overviewY(320) > params.seaLevel() + 120);
        assertEquals(188.0, params.overviewY(192));
        assertFalse(params.nearEntities(params.overviewY(320)));
        assertFalse(params.nearEntities(Double.NaN));
        assertTrue(params.nearEntities(params.seaLevel() + 80));
        assertTrue(params.nearEntities(params.seaLevel() + 120));
    }
}
