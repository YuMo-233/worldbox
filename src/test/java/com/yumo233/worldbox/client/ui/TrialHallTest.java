package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.TrialHallLayout.Box;
import com.yumo233.worldbox.net.TrialView.Start;

class TrialHallTest {
    @Test
    void hallKeepsCoreControlsInsideThreeWindowSizes() {
        for (int[] size : new int[][]{{320, 240}, {480, 270}, {960, 540}}) {
            TrialHallLayout layout = TrialHallLayout.fit(size[0], size[1]);
            Box panel = layout.panel();
            Box roster = layout.roster();
            Box workspace = layout.workspace();
            Box footer = layout.footer();
            assertTrue(panel.x() >= 4 && panel.y() >= 4);
            assertTrue(panel.right() <= size[0] - 4 && panel.bottom() <= size[1] - 4);
            assertTrue(roster.right() < workspace.x());
            assertTrue(roster.bottom() < footer.y() && workspace.bottom() < footer.y());
            assertTrue(layout.rosterRows() >= 3);
            assertTrue(footer.part(0, 4).width() >= TrialHallLayout.BUTTON);
            assertTrue(workspace.height() - 92 >= 48);
            int columns = Math.min(8, (workspace.width() + 2) / 26);
            assertTrue(workspace.part(0, columns, 2).width() >= TrialHallLayout.BUTTON);
            int lastColorBottom = 58 + 15 / columns * 25 + TrialHallLayout.BUTTON;
            assertTrue(lastColorBottom <= workspace.height() - TrialHallLayout.BUTTON);
        }
    }

    @Test
    void mapsCoordinatesAtOneScaleAndHitsClosestPoint() {
        Start northWest = new Start("west", -120, -60);
        Start southEast = new Start("east", 120, 60);
        Box box = new Box(8, 16, 185, 105);
        var marks = TrialStartMap.project(List.of(northWest, southEast), box);
        var first = marks.getFirst();
        var last = marks.getLast();
        assertTrue(box.contains(first.x(), first.y()));
        assertTrue(box.contains(last.x(), last.y()));
        assertEquals(last.x() - first.x(), 2 * (last.y() - first.y()), 2.0);
        assertEquals(northWest, TrialStartMap.hit(marks, first.x() + 11, first.y()));
        assertNull(TrialStartMap.hit(marks, first.x() + 12, first.y()));
        assertEquals(southEast, TrialStartMap.hit(marks, last.x(), last.y()));
    }

    @Test
    void mapsEmptyAndSinglePointWithoutInvalidCoordinates() {
        Box box = new Box(100, 50, 121, 61);
        assertTrue(TrialStartMap.project(List.of(), box).isEmpty());
        var marks = TrialStartMap.project(List.of(new Start("point", Integer.MIN_VALUE, Integer.MAX_VALUE)), box);
        assertEquals(160, marks.getFirst().x());
        assertEquals(80, marks.getFirst().y());
        assertNull(TrialStartMap.hit(marks, box.x(), box.y()));
    }

    @Test
    void trialEntryHasItsOwnHitIdAndLeavesTheFreeModeActionInPlace() throws IOException {
        assertTrue(SetupButtons.clickableIds().contains(SetupButtons.START_TRIAL));
        assertTrue(SetupButtons.ACTION_IDS.contains("ui-start"));
        assertFalse(SetupButtons.ACTION_IDS.contains(SetupButtons.START_TRIAL));
        try (var stream = getClass().getClassLoader().getResourceAsStream("worldbox/pages/hud/setup.html")) {
            assertNotNull(stream);
            String page = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(page.contains("id=\"" + SetupButtons.START_TRIAL + "\""));
            assertTrue(page.contains("id=\"ui-start\""));
        }
    }
}
