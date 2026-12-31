package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;
import org.junit.jupiter.api.Test;

/**
 * 设置界面按钮命中判定。包一层纯几何，才能在没起客户端的情况下钉死「哪个坐标点中哪个按钮」
 * （真机点 AUI 按钮曾经不触发，桥就是靠这份判定补上的，见 {@code GameSetupScreen#handleClick}）。
 */
class SetupHitTestTest {

    private static SetupHitTest.Box box(String id, double x, double y, double w, double h) {
        return new SetupHitTest.Box(id, x, y, w, h);
    }

    @Test
    void advancedToggleUsesOnlyPageClickForPhysicalMouse() throws Exception {
        // 页面在松开时派发 click，Screen 不应在按下或松开时另行提交。
        for (String method : List.of("mouseClicked", "mouseReleased")) {
            assertFalse(GameSetupScreen.class.getMethod(method, double.class, double.class, int.class)
                    .getDeclaringClass() == GameSetupScreen.class);
        }
        assertEquals(1, SetupButtons.clickableIds().stream()
                .filter(SetupButtons.ADVANCED_TOGGLE::equals).count());
    }

    @Test
    void advancedButtonTracksVisibleAreaAtGuiScaleThree() {
        var button = box(SetupButtons.ADVANCED_TOGGLE, 960, 24, 96, 28);
        var visible = button.clippedTo(264, 30, 1008, 820).toGui(1.25 / 3);
        assertEquals(SetupButtons.ADVANCED_TOGGLE, SetupHitTest.hit(List.of(visible), 420, 16));
        assertNull(SetupHitTest.hit(List.of(visible), 420, 11));
        assertNull(SetupHitTest.hit(List.of(visible), 1008, 38));
    }

    @Test
    void click_inside_start_button_hits_ui_start() {
        List<SetupHitTest.Box> boxes = List.of(
                box("ui-start", 100, 20, 96, 24),
                box("ui-next", 200, 20, 96, 24));
        assertEquals("ui-start", SetupHitTest.hit(boxes, 148, 32));
        assertEquals("ui-next", SetupHitTest.hit(boxes, 240, 40));
    }

    @Test
    void click_on_god_tools_toggle_returns_its_id() {
        List<SetupHitTest.Box> boxes = List.of(
                box("ui-start", 100, 20, 96, 24),
                box(SetupButtons.GOD_TOOLS_TOGGLE, 60, 150, 44, 24));
        assertEquals(SetupButtons.GOD_TOOLS_TOGGLE, SetupHitTest.hit(boxes, 70, 160));
    }

    @Test
    void click_outside_every_box_hits_nothing() {
        List<SetupHitTest.Box> boxes = List.of(
                box("ui-start", 100, 20, 96, 24),
                box("autoDisasters-off", 60, 150, 44, 20));
        assertNull(SetupHitTest.hit(boxes, 10, 10));
        assertNull(SetupHitTest.hit(boxes, 500, 400));
        // 右／下边界是开区间，贴着右／下沿的那一像素不算命中。
        assertNull(SetupHitTest.hit(boxes, 196, 32));
        assertNull(SetupHitTest.hit(boxes, 148, 44));
    }

    @Test
    void overlapping_boxes_resolve_to_the_later_one() {
        List<SetupHitTest.Box> boxes = List.of(
                box("ui-start", 100, 20, 96, 24),
                box("autoDisasters-on", 120, 30, 44, 20));
        assertEquals("autoDisasters-on", SetupHitTest.hit(boxes, 130, 40));
    }

    @Test
    void zero_sized_and_null_boxes_are_not_clickable() {
        List<SetupHitTest.Box> boxes = java.util.Arrays.asList(
                box("ui-start", 100, 20, 0, 24),
                box("ui-next", 200, 20, 96, 0),
                null,
                box("autoDisasters-off", 60, 150, 44, 20));
        assertEquals("autoDisasters-off", SetupHitTest.hit(boxes, 70, 160));
        assertNull(SetupHitTest.hit(List.of(), 70, 160));
        assertNull(SetupHitTest.hit(null, 70, 160));
    }

    @Test
    void box_contains_uses_half_open_interval() {
        SetupHitTest.Box box = box("ui-start", 100, 20, 96, 24);
        assertTrue(box.contains(100, 20));
        assertTrue(box.contains(195.9, 43.9));
        assertFalse(box.contains(99.9, 20));
        assertFalse(box.contains(100, 44));
    }

    @Test
    void describe_lists_every_clickable_box_with_center() {
        String dump = SetupHitTest.describe(List.of(
                box("ui-start", 100, 20, 96, 24),
                box("autoDisasters-off", 60, 150, 44, 20)));
        String[] lines = dump.split("\n");
        assertEquals(2, lines.length);
        assertEquals("[worldbox] setup-hitbox ui-start x=100.0 y=20.0 w=96.0 h=24.0 cx=148.0 cy=32.0", lines[0]);
        assertEquals("[worldbox] setup-hitbox autoDisasters-off x=60.0 y=150.0 w=44.0 h=20.0 cx=82.0 cy=160.0", lines[1]);
    }

    @Test
    void describe_skips_unclickable_boxes_and_handles_empty() {
        assertEquals("", SetupHitTest.describe(List.of()));
        assertEquals("", SetupHitTest.describe(null));
        assertEquals("", SetupHitTest.describe(List.of(box("ui-start", 100, 20, 0, 24))));
    }
}
