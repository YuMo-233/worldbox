package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;
import org.junit.jupiter.api.Test;

class SpeedMenuHitTestTest {
    private static final List<SetupHitTest.Box> BUTTONS = List.of(
            new SetupHitTest.Box("ctl-speed-0", 123, 65, 28, 26),
            new SetupHitTest.Box("ctl-speed-1", 154, 65, 28, 26),
            new SetupHitTest.Box("ctl-speed-2", 185, 65, 28, 26),
            new SetupHitTest.Box("ctl-speed-4", 216, 65, 28, 26),
            new SetupHitTest.Box("ctl-speed-8", 247, 65, 28, 26));
    private static final SpeedMenuHitTest MENU = new SpeedMenuHitTest(
            new SetupHitTest.Box("ctl-speed-menu", 120, 62, 158, 32), BUTTONS);

    @Test
    void everySpeedButtonConsumesTheClickAndUsesItsOwnCommand() {
        List<String> commands = new ArrayList<>();
        for (var button : BUTTONS) {
            double x = button.x() + button.width() / 2;
            double y = button.y() + button.height() / 2;
            assertTrue(MENU.tap(x, y, id -> commands.add(ControlBar.command(id, 1))));
        }
        assertEquals(List.of("worldbox speed 0", "worldbox speed 1", "worldbox speed 2",
                "worldbox speed 4", "worldbox speed 8"), commands);
    }

    @Test
    void paddingAndGapsOccludeUnderlyingControlsWithoutSelectingASpeed() {
        SetupHitTest.Box underlying = new SetupHitTest.Box("sel-fold", 120, 62, 158, 32);
        List<String> presses = new ArrayList<>();
        assertTrue(underlying.contains(152, 74));
        assertTrue(MENU.covers(152, 74));
        assertNull(MENU.hit(152, 74));
        assertTrue(MENU.tap(152, 74, presses::add));
        assertTrue(MENU.covers(121, 63));
        assertTrue(MENU.tap(121, 63, presses::add));
        assertFalse(MENU.tap(119, 74, presses::add));
        assertFalse(MENU.tap(278, 74, presses::add));
        assertFalse(MENU.tap(134, 94, presses::add));
        assertTrue(presses.isEmpty());
    }

    @Test
    void collapsedMenuReleasesBothButtonsAndGaps() {
        List<String> presses = new ArrayList<>();
        assertFalse(SpeedMenuHitTest.CLOSED.tap(134, 74, presses::add));
        assertFalse(SpeedMenuHitTest.CLOSED.tap(152, 74, presses::add));
        assertTrue(presses.isEmpty());
    }

    @Test
    void menuRaisesTheDocumentLayerOnlyWithTheOpenClass() throws IOException {
        String html = Files.readString(Path.of("src/main/resources/worldbox/pages/hud/status.html"));
        var root = Pattern.compile("<html\\b[^>]*>").matcher(html);
        assertTrue(root.find());
        assertFalse(root.group().contains("wb-speed-menu-open"));
        assertTrue(html.contains("class=\"wb-ctl-menu wb-hidden\" id=\"ctl-speed-menu\""));
        var layer = Pattern.compile("html\\.wb-speed-menu-open\\s*\\{\\s*transform:\\s*translateZ\\((\\d+)px\\)").matcher(html);
        assertTrue(layer.find());
        assertTrue(Integer.parseInt(layer.group(1)) > 0);
    }
}
