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

import com.yumo233.worldbox.client.ui.TrialStartMap.Box;
import com.yumo233.worldbox.net.TrialView.Start;

class TrialHallTest {
    @Test
    void trialUsesExtractedDiplomacyPanelAndWholeRoleRows() throws IOException {
        assertTrue(HudResources.UI_FILES.contains("trial.html"));
        try (var stream = getClass().getClassLoader().getResourceAsStream("worldbox/pages/hud/trial.html")) {
            assertNotNull(stream);
            String page = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(page.contains("href=\"hud.css\""));
            assertTrue(page.contains("href=\"setup-map.css\""));
            assertTrue(page.contains("id=\"seats\""));
            assertTrue(page.contains("class=\"wb-diplo wb-trial\""));
            assertEquals(2, page.split("class=\"wb-letter-choice\" tabindex=\"0\" role=\"button\"").length - 1);
            for (String id : List.of("role-participate", "role-spectate", "profile", "atlas", "roster",
                    "save-profile", "confirm-start", "ready", "cancel-trial", "move-spectator", "swap")) {
                assertEquals(2, page.split("id=\"" + id + "\"").length, id);
            }
        }
    }

    @Test
    void centersOnlyTheHallAndKeepsMarginsOnSmallWindows() {
        assertEquals(new TrialPanelBounds(117, 30, 726, 480), TrialPanelBounds.centered(960, 540));
        assertEquals(new TrialPanelBounds(8, 8, 624, 344), TrialPanelBounds.centered(640, 360));
        assertEquals(new TrialPanelBounds(8, 8, 304, 224), TrialPanelBounds.centered(320, 240));
        assertEquals(new TrialPanelBounds(277, 120, 726, 480), TrialPanelBounds.centered(1281, 721));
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
    void selected_map_is_the_only_new_game_action() throws IOException {
        assertTrue(SetupButtons.clickableIds().contains(SetupButtons.START_MAP));
        assertFalse(SetupButtons.ACTION_IDS.contains(SetupButtons.START_MAP));
        try (var stream = getClass().getClassLoader().getResourceAsStream("worldbox/pages/hud/setup.html")) {
            assertNotNull(stream);
            String page = new String(stream.readAllBytes(), StandardCharsets.UTF_8);
            assertTrue(page.contains("id=\"" + SetupButtons.START_MAP + "\""));
            assertFalse(page.contains("id=\"ui-start-trial\""));
            assertFalse(page.contains("id=\"ui-next\""));
        }
    }
}
