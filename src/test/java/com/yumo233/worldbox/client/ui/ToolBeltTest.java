package com.yumo233.worldbox.client.ui;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import static org.junit.jupiter.api.Assertions.*;

class ToolBeltTest {
    @TempDir Path temp;
    private ToolBelt belt() { return new ToolBelt(temp.resolve("test.txt"), List.of("food", "mine", "hunt")::contains); }

    @Test void slotsStayEmptyAcrossReload() throws Exception {
        ToolBelt b = belt();
        assertEquals(9, b.load(List.of("food")).size());
        b.drop("food", 0, 7);
        assertEquals("food", belt().load(List.of()).get(7));
        b.drop("food", 7, -1);
        assertTrue(belt().load(List.of("hunt")).stream().allMatch(String::isEmpty));
    }

    @Test void swapsAndReplacementKeepAllOtherIndexes() throws Exception {
        ToolBelt b = belt();
        b.load(List.of("food", "invalid", "hunt", "food"));
        assertEquals(List.of("hunt", "", "food", ""), b.drop("hunt", 2, 0).subList(0, 4));
        assertEquals("mine", b.drop("mine", -1, 0).get(0));
        assertEquals("mine", b.drop("hunt", 0, 8).get(0));
        assertEquals("", b.drop("mine", -1, 6).get(0));
        assertEquals("food", b.drop("food", -1, -1).get(2));
    }

    @Test void migratesSavedSlotsAndRequestsRebindingOnce() throws Exception {
        Path file = temp.resolve("legacy.txt");
        Files.write(file, List.of("player.war", "settle", "player.gather", "order.attack",
                "player.work", "player.hunt", "sculpt.raise", "order.expand", "player.attack"));
        ToolBelt original = new ToolBelt(file, id -> true);
        List<String> expected = List.of("", "player.expand", "player.gather", "", "", "",
                "sculpt.raise", "", "player.attack");

        assertEquals(expected, original.load(List.of("player.food")));
        assertTrue(original.needsRebind());
        assertEquals(expected, original.drop("order.attack", -1, 3));
        assertEquals(expected, Files.readAllLines(file));

        ToolBelt reopened = new ToolBelt(file, id -> true);
        assertEquals(expected, reopened.load(List.of()));
        assertFalse(reopened.needsRebind());
    }

    @Test void migratesWorldDefaultsWithoutMovingOtherBindings() throws Exception {
        Path file = temp.resolve("defaults.txt");
        ToolBelt b = new ToolBelt(file, id -> id.startsWith("player."));
        List<String> expected = List.of("player.field", "player.expand", "", "", "player.declare",
                "player.food", "player.gather", "player.mine", "player.research");
        assertEquals(expected, b.load(List.of("player.field", "order.expand", "", "player.expand",
                "player.declare", "player.food", "player.gather", "player.mine", "player.research")));
        assertFalse(b.needsRebind());
        assertEquals(expected, Files.readAllLines(file));
    }

    @Test void removesDirectControlsAndRejectsPinningThem() throws Exception {
        Path file = temp.resolve("controls.txt");
        List<String> directControls = List.of("sculpt.undo", "view.god_on", "view.god_off");
        Files.write(file, List.of(directControls.get(0), "sculpt.raise", directControls.get(1),
                "player.expand", directControls.get(2), "disaster.fire"));
        ToolBelt b = new ToolBelt(file, id -> true);
        List<String> expected = List.of("", "sculpt.raise", "", "player.expand", "", "disaster.fire", "", "", "");

        assertEquals(expected, b.load(List.of()));
        assertTrue(b.needsRebind());
        for (String id : directControls) {
            assertEquals(expected, b.drop(id, -1, 6));
        }
        assertEquals(expected, Files.readAllLines(file));
    }
}
