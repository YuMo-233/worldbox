package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.GodPanelLayout.Box;

class Royal797LayoutTest {
    // 172-royal3.png 的外缘按 GUI 3 档换算，保守覆盖截图中的占位。
    private static final FieldLayout FIELD = FieldLayout.measure(427, 240);
    private static final Box TOOLS = new Box(79.5, 154, 268, 34);
    private static final Box THRONE = new Box(232, 64, 189, 30.5);
    private static final Box REPORT = new Box(6, 38, 140, 63.5);
    private static final Box CHAT = new Box(10, 192, 176, 22);
    private static final List<Box> OBSTACLES = List.of(THRONE, REPORT, CHAT);

    @Test void fullStrategicLegendClearsNineSlotsAtGuiScaleThree() {
        var before = FIELD.legend(173, 94, List.of(THRONE, REPORT, CHAT, TOOLS));
        assertTrue(before.overlaps(TOOLS), () -> "截图反例未复现 " + before);

        var after = FIELD.strategicLegend(173, 94, TOOLS, OBSTACLES);
        assertFalse(after.legend().claims(after.tools(), GodPanelLayout.GAP), () -> after.toString());
        assertEquals(173, after.legend().w());
        assertEquals(94, after.legend().h());
        assertEquals(TOOLS.w(), after.tools().w());
        assertEquals(TOOLS.h(), after.tools().h());
        for (var obstacle : OBSTACLES) {
            assertFalse(after.legend().claims(obstacle, GodPanelLayout.GAP));
            assertFalse(after.tools().claims(obstacle, GodPanelLayout.GAP));
        }
        for (var box : List.of(after.tools(), after.legend())) {
            assertTrue(box.x() >= 4 && box.y() >= 4);
            assertTrue(box.right() <= 423 && box.bottom() <= 236);
        }
    }

    @Test void nearToolsReturnToTheirDefaultPositionWhenChatPanelGoesAway() {
        var tools = GodPanelLayout.place(427, 240, TOOLS.w(), TOOLS.h(), null);
        var obstacles = List.of(THRONE, REPORT);
        var expectedLegend = FIELD.legend(173, 94, List.of(THRONE, REPORT, tools));
        var actual = FIELD.strategicLegend(173, 94, tools, obstacles);
        assertEquals(tools, actual.tools());
        assertEquals(expectedLegend, actual.legend());
        assertFalse(actual.legend().overlaps(actual.tools()));
    }
}
