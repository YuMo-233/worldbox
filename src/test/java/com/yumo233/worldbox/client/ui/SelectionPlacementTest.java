package com.yumo233.worldbox.client.ui;

import com.yumo233.worldbox.Config;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.client.ui.SelectionPlacement.Anchor;
import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.*;

class SelectionPlacementTest {
    @Test void prefersRightBeforeClientConfigLoads() {
        assertTrue(Config.selectionPreferRight());
    }

    @Test void preferredSideClearsTheNameplateAndFlipsAtAnEdge() {
        var middle = new Anchor(400, 240, 34);
        assertEquals(new SelectionPlacement(444, 224, true),
                SelectionPlacement.place(middle, 176, 120, 800, 480, true, 1));
        assertEquals(new SelectionPlacement(180, 224, false),
                SelectionPlacement.place(middle, 176, 120, 800, 480, false, 1));
        assertEquals(new SelectionPlacement(594, 356, false),
                SelectionPlacement.place(new Anchor(780, 478, 0), 176, 120, 800, 480, true, 1));
        assertEquals(new SelectionPlacement(12, 4, true),
                SelectionPlacement.place(new Anchor(2, 1, 0), 176, 120, 800, 480, false, 1));
    }

    @Test void threeScalesStayInFrameEvenWhenNeitherSideFits() {
        for (int scale = 1; scale <= 3; scale++) {
            int w = 960 / scale, h = 720 / scale;
            var field = FieldLayout.measure(w, h);
            for (int x = -1; x <= w; x++) {
                var p = SelectionPlacement.place(new Anchor(x, h / 2.0, 14), field.selectionWidth(), 126, w, h, true, 1);
                if (x < 0 || x == w) assertNull(p);
                else {
                    assertTrue(p.left() >= 4 && p.left() + field.selectionWidth() <= w - 4);
                    assertTrue(p.top() >= 4 && p.top() + 126 <= h - 4);
                }
            }
        }
        assertNull(SelectionPlacement.place(new Anchor(0, -1, 0), 154, 80, 320, 240, true, 1));
        assertNull(SelectionPlacement.place(new Anchor(0, 240, 0), 154, 80, 320, 240, false, 1));
    }

    @Test void expandedToolboxDoesNotCoverTheSelectionOrItsHitArea() {
        var target = new Anchor(427, 306, 65);
        var tools = new GodPanelLayout.Box(334, 242, 374, 236);
        var card = SelectionPlacement.besideTools(target, 214, 134, 854, 480, true, 1, tools);
        assertNotNull(card);
        assertFalse(card.right());
        assertTrue(card.left() + 214 <= tools.x());
        var above = SelectionPlacement.besideTools(target, 214, 134, 854, 480, true, 1,
                new GodPanelLayout.Box(0, 242, 854, 236));
        assertNotNull(above);
        assertTrue(above.top() + 134 < 242);
        assertNull(SelectionPlacement.besideTools(target, 214, 300, 854, 480, true, 1,
                new GodPanelLayout.Box(0, 242, 854, 236)));
        assertEquals(SelectionPlacement.place(target, 214, 134, 854, 480, true, 1),
                SelectionPlacement.besideTools(target, 214, 134, 854, 480, true, 1, null));
    }

    @Test void clickKeepsTheSubBlockPositionAcrossZoomAndPan() {
        var camera = overhead(100, 100);
        var hit = ScreenRay.trace(camera, 407.75, 303.25, 512, (x,z) -> 65);
        assertNotNull(hit);
        var back = SelectionAnchor.project(camera, null, hit.x(), hit.y(), hit.z(), 1);
        assertEquals(407.75, back.x(), 1e-6);
        assertEquals(303.25, back.y(), 1e-6);
        var moved = SelectionAnchor.project(overhead(105, 50), null, hit.x(), hit.y(), hit.z(), 1);
        assertEquals(385.5, moved.x(), 1e-6);
        assertEquals(306.5, moved.y(), 1e-6);
        var canvas = new ScreenRay.Canvas(camera, 100, 4.0/3, Math.cos(0.2), Math.sin(0.2), 0.95, 3);
        var spot = canvas.trace(136.25, 191.75, 66);
        var dot = SelectionAnchor.project(camera, canvas, spot.x(), spot.y(), spot.z(), 0.5);
        assertEquals(272.5, dot.x(), 1e-6);
        assertEquals(383.5, dot.y(), 1e-6);
    }

    private static ScreenProjector.Camera overhead(double x, double halfHeight) {
        return new ScreenProjector.Camera(x, 150, 100, 0, -1, 0, 0, 0, -1, 70, 800, 600, halfHeight);
    }

    @Test void movingResidentAndTurningCameraBothChangePositionAndFacingAwayHidesIt() {
        var initial = facing(0);
        var a = SelectionAnchor.project(initial, null, 0, 1.6, -10, 1);
        assertEquals(400, a.x(), 1e-6);
        var moving = SelectionAnchor.project(initial, null, 2, 1.6, -10, 1);
        assertTrue(moving.x() > a.x());
        var rotated = SelectionAnchor.project(facing(0.4), null, 2, 1.6, -10, 1);
        assertTrue(rotated.x() < a.x());
        assertNull(SelectionAnchor.project(facing(Math.PI), null, 2, 1.6, -10, 1));
        assertEquals(moving, SelectionAnchor.project(initial, null, 2, 1.6, -10, 1));
    }

    private static ScreenProjector.Camera facing(double angle) {
        return new ScreenProjector.Camera(0, 1.6, 0, Math.sin(angle), 0, -Math.cos(angle),
                0, 1, 0, 70, 800, 600);
    }
}
