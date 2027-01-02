package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;

import com.yumo233.worldbox.client.ui.ResidentActivityPresentation.Icon;

/** 近处聚集时省略挤不开的气泡，每个气泡始终保留在自己的居民上方。 */
final class ResidentBubbleLayout {
    private static final double MAX_DISTANCE = 32;
    private static final int MAX_VISIBLE = 24;
    private static final int GAP = 2;
    static final int SIZE = 20;
    static final int HEIGHT = SIZE + 2;

    static final int BLUR_LEVELS = 8;

    record Focus(double x, double y, double radius) {
        float softness(double centerX, double centerY) {
            double distance = Math.hypot(centerX - x, centerY - y);
            // 焦点附近留一小块清晰区域，指到人头时上方的气泡仍清楚。
            double t = Math.clamp((distance / radius - 0.12) / 0.88, 0.0, 1.0);
            return (float) (t * t * (3.0 - 2.0 * t));
        }
    }

    static Focus focus(int width, int height, boolean grabbed, double mouseX, double mouseY,
                       int screenWidth, int screenHeight) {
        boolean centered = grabbed || screenWidth <= 0 || screenHeight <= 0
                || !Double.isFinite(mouseX) || !Double.isFinite(mouseY);
        double x = centered ? width * 0.5 : CameraDragMath.windowToGui(mouseX, width, screenWidth);
        double y = centered ? height * 0.5 : CameraDragMath.windowToGui(mouseY, height, screenHeight);
        return new Focus(Math.clamp(x, 0.0, width), Math.clamp(y, 0.0, height),
                Math.max(1.0, Math.min(width, height) * 0.65));
    }

    static int blurColumn(float softness) {
        return Math.round(softness * (BLUR_LEVELS - 1));
    }

    static float opacity(float softness) {
        return 1.0F - 0.84F * softness;
    }

    record Anchor(int id, double x, double y, double distance, boolean selected, Icon icon) {}

    record Bubble(Anchor anchor, int left, int top) {
        boolean overlaps(Bubble other) {
            return Math.abs(left - other.left) < SIZE + GAP && Math.abs(top - other.top) < HEIGHT + GAP;
        }
    }

    private ResidentBubbleLayout() {}

    static boolean visible(ScreenProjector.Camera camera, ScreenProjector.Projected head) {
        return ScreenProjector.visible(camera, head, MAX_DISTANCE);
    }

    static List<Bubble> place(List<Anchor> anchors, int width, int height) {
        return place(anchors, width, height, focus(width, height, true, 0, 0, width, height));
    }

    static List<Bubble> place(List<Anchor> anchors, int width, int height, Focus focus) {
        List<Anchor> ordered = new ArrayList<>(anchors);
        ordered.sort(Comparator.comparingInt((Anchor a) -> a.selected() ? -1
                        : focus.softness(a.x(), a.y() - HEIGHT - GAP + SIZE * 0.5) == 0 ? 0 : 1)
                .thenComparingInt(a -> a.icon().priority)
                .thenComparingDouble(Anchor::distance).thenComparingInt(Anchor::id));
        List<Bubble> bubbles = new ArrayList<>();
        for (Anchor anchor : ordered) {
            int left = (int) Math.round(anchor.x()) - SIZE / 2;
            int top = (int) Math.round(anchor.y()) - HEIGHT - GAP;
            if (left < 0 || top < 0 || left + SIZE > width || top + HEIGHT > height) continue;
            Bubble bubble = new Bubble(anchor, left, top);
            if (bubbles.stream().anyMatch(bubble::overlaps)) continue;
            bubbles.add(bubble);
            if (bubbles.size() == MAX_VISIBLE) break;
        }
        return bubbles;
    }
}
