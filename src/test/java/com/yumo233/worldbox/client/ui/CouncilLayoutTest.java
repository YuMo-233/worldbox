package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.*;
import org.junit.jupiter.api.Test;

class CouncilLayoutTest {
    @Test void desktopKeepsTheComposerAndBriefSideBySide() {
        for (int width : new int[]{564, 854, 1024, 1280, 1600}) {
            var layout = CouncilLayout.fit(width, 576);
            assertFalse(layout.stacked());
            assertTrue(layout.chat() >= 330 && layout.chat() > layout.side());
            assertTrue(layout.chat() + layout.side() + 8 <= width - 24);
            assertEquals(layout.chatHeight(), layout.sideHeight());
        }
    }

    @Test void smallWindowsKeepBothPanesInsideTheViewport() {
        for (int width : new int[]{320, 480, 563}) {
            var layout = CouncilLayout.fit(width, 408);
            assertTrue(layout.stacked());
            assertEquals(width - 24, layout.chat());
            assertEquals(layout.chat(), layout.side());
            assertEquals(384, layout.chatHeight() + layout.sideHeight() + 8);
        }
    }

    @Test void separatesEvidenceWithoutSplittingDecimalNumbersOrNames() {
        assertArrayEquals(new String[]{"粮耗 1.5。", "守军 28。", "本日无警报"},
                CouncilLayout.details("粮耗 1.5。守军 28。\n\n 本日无警报 "));
        assertEquals(0, CouncilLayout.details(" ").length);
    }
}
