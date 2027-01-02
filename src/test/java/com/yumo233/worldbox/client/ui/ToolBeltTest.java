package com.yumo233.worldbox.client.ui;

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
}
