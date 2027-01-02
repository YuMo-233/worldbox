package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import java.util.List;

import com.yumo233.worldbox.client.ui.ResidentActivityPresentation.Icon;
import com.yumo233.worldbox.client.ui.ResidentBubbleLayout.Anchor;
import com.yumo233.worldbox.client.ui.ResidentBubbleLayout.Bubble;
import com.yumo233.worldbox.sim.ResidentActivity;
import org.junit.jupiter.api.Test;

class ResidentActivityBubblesTest {
    @Test
    void iconFollowsActualActivityAndMealIntent() {
        assertEquals(Icon.WOOD, ResidentActivityPresentation.icon(ResidentActivity.WOODCUTTING, false));
        assertEquals(Icon.MINE, ResidentActivityPresentation.icon(ResidentActivity.MINING, false));
        assertEquals(Icon.FARM, ResidentActivityPresentation.icon(ResidentActivity.FARMING, false));
        assertEquals(Icon.CARRY, ResidentActivityPresentation.icon(ResidentActivity.CARRYING, false));
        assertEquals(Icon.HUNT, ResidentActivityPresentation.icon(ResidentActivity.HUNTING, false));
        assertEquals(Icon.FISH, ResidentActivityPresentation.icon(ResidentActivity.FISHING, false));
        assertEquals(Icon.MEAL, ResidentActivityPresentation.icon(ResidentActivity.WANDERING, true));
        assertNull(ResidentActivityPresentation.icon(ResidentActivity.SEEKING_FOOD, false));
        assertNull(ResidentActivityPresentation.icon(ResidentActivity.RESTING, false));
        assertNull(ResidentActivityPresentation.icon(ResidentActivity.WORKING, false));
    }

    @Test
    void urgentActionsAndEatingTakePrecedenceOverMealIntent() {
        assertEquals(Icon.FLEE, ResidentActivityPresentation.icon(ResidentActivity.FLEEING, true));
        assertEquals(Icon.FIGHT, ResidentActivityPresentation.icon(ResidentActivity.FIGHTING, true));
        assertEquals(ResidentActivity.EATING, ResidentActivityPresentation.current(ResidentActivity.EATING, true));
        assertNull(ResidentActivityPresentation.icon(ResidentActivity.EATING, true));
        assertEquals(ResidentActivity.SEEKING_FOOD,
                ResidentActivityPresentation.current(ResidentActivity.WANDERING, true));
    }

    @Test
    void nearbySelectedOrUrgentMarkerWinsTheSameSpace() {
        Anchor selected = new Anchor(9, 100, 80, 25, true, Icon.CARRY);
        Anchor combat = new Anchor(6, 102, 79, 12, false, Icon.FIGHT);
        Anchor work = new Anchor(1, 101, 81, 7, false, Icon.FARM);
        assertEquals(List.of(selected), shown(List.of(work, combat, selected)));
        assertEquals(List.of(combat), shown(List.of(work, combat)));
        assertEquals(List.of(combat), shown(List.of(combat, work)));
    }

    @Test
    void tieBreakIsStableAndAnOffscreenBubbleDoesNotTakeSpace() {
        Anchor farther = new Anchor(1, 70, 60, 21, false, Icon.WOOD);
        Anchor higherId = new Anchor(3, 70, 60, 19, false, Icon.WOOD);
        Anchor lowerId = new Anchor(2, 70, 60, 19, false, Icon.WOOD);
        Anchor offscreen = new Anchor(4, 4, 60, 5, true, Icon.FLEE);
        Anchor inside = new Anchor(5, 18, 60, 7, false, Icon.MEAL);
        assertEquals(List.of(inside, lowerId), shown(List.of(farther, higherId, lowerId, offscreen, inside)));
    }

    @Test
    void farAndBehindCameraAnchorsAreHidden() {
        var camera = new ScreenProjector.Camera(0, 0, 0, 0, 0, 1, 0, 1, 0, 60, 320, 240);
        assertTrue(ResidentBubbleLayout.visible(camera, ScreenProjector.project(camera, 0, 0, 32)));
        assertFalse(ResidentBubbleLayout.visible(camera, ScreenProjector.project(camera, 0, 0, 33)));
        assertFalse(ResidentBubbleLayout.visible(camera, ScreenProjector.project(camera, 0, 0, -1)));
    }

    @Test
    void grabbedUsesCrosshairAndFreePointerUsesWindowPixelsAcrossGuiScales() {
        for (int scale : List.of(2, 3, 4)) {
            int width = 1920 / scale, height = 1080 / scale;
            var center = ResidentBubbleLayout.focus(width, height, true, 120, 160, 1920, 1080);
            var pointer = ResidentBubbleLayout.focus(width, height, false, 120, 160, 1920, 1080);
            assertEquals(0F, center.softness(width / 2.0, height / 2.0));
            assertEquals(0F, pointer.softness(120.0 / scale, 160.0 / scale));
            assertEquals(1F, pointer.softness(width / 2.0, height / 2.0));
            assertEquals(center.softness(center.x() + 300.0 / scale, center.y()),
                    pointer.softness(pointer.x(), pointer.y() + 300.0 / scale), 0.0001);
        }
    }

    @Test
    void wholeBadgeSoftensRadiallyWithoutAlphaSteps() {
        var center = ResidentBubbleLayout.focus(640, 360, true, 0, 0, 1920, 1080);
        assertEquals(1F, ResidentBubbleLayout.opacity(center.softness(320, 166)));
        float previous = 1F;
        int column = 0;
        for (int dx = 0; dx < 320; dx++) {
            float softness = center.softness(320 + dx, 180);
            assertEquals(softness, center.softness(320 - dx, 180));
            assertTrue(ResidentBubbleLayout.blurColumn(softness) >= column);
            column = ResidentBubbleLayout.blurColumn(softness);
            float alpha = ResidentBubbleLayout.opacity(softness);
            assertTrue(alpha <= previous && previous - alpha < 0.01F);
            previous = alpha;
        }
        assertEquals(7, column);
        assertEquals(0.16F, previous, 0.0001F);
    }

    @Test
    void aimingAtWorkKeepsItsBubbleAheadOfAnOverlappingPeripheralOne() {
        var focus = ResidentBubbleLayout.focus(320, 240, false, 100, 100, 320, 240);
        var work = new Anchor(1, 100, 114, 23, false, Icon.FISH);
        var fight = new Anchor(2, 121, 114, 5, false, Icon.FIGHT);
        var bubbles = ResidentBubbleLayout.place(List.of(fight, work), 320, 240, focus);
        assertEquals(List.of(work), bubbles.stream().map(Bubble::anchor).toList());
    }

    private static List<Anchor> shown(List<Anchor> anchors) {
        return ResidentBubbleLayout.place(anchors, 320, 240).stream().map(Bubble::anchor).toList();
    }
}
