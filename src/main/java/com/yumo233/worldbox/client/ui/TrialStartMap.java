package com.yumo233.worldbox.client.ui;

import java.util.ArrayList;
import java.util.List;

import com.yumo233.worldbox.net.TrialView.Start;

/** A coordinate view of the server’s candidate points, using the same scale on both axes. */
final class TrialStartMap {
    private static final int MARKER_RADIUS = 12;

    private TrialStartMap() {}

    record Box(int x, int y, int width, int height) {
        boolean contains(double px, double py) {
            return px >= x && px < x + width && py >= y && py < y + height;
        }
    }

    record Mark(Start start, int x, int y) {}

    static List<Mark> project(List<Start> starts, Box bounds) {
        if (starts.isEmpty()) return List.of();

        int minX = starts.getFirst().x();
        int minZ = starts.getFirst().z();
        int maxX = minX;
        int maxZ = minZ;
        for (Start start : starts) {
            minX = Math.min(minX, start.x());
            minZ = Math.min(minZ, start.z());
            maxX = Math.max(maxX, start.x());
            maxZ = Math.max(maxZ, start.z());
        }

        double spanX = Math.max(1.0, (double) maxX - minX);
        double spanZ = Math.max(1.0, (double) maxZ - minZ);
        double scale = Math.min(Math.max(0, bounds.width() - 2 * MARKER_RADIUS - 1) / spanX,
                Math.max(0, bounds.height() - 2 * MARKER_RADIUS - 1) / spanZ);
        double centerX = bounds.x() + (bounds.width() - 1) / 2.0;
        double centerY = bounds.y() + (bounds.height() - 1) / 2.0;
        double originX = ((double) minX + maxX) / 2.0;
        double originZ = ((double) minZ + maxZ) / 2.0;
        List<Mark> marks = new ArrayList<>(starts.size());
        for (Start start : starts) {
            int x = (int) Math.round(centerX + (start.x() - originX) * scale);
            int y = (int) Math.round(centerY + (start.z() - originZ) * scale);
            marks.add(new Mark(start, x, y));
        }
        return List.copyOf(marks);
    }

    static Start hit(List<Mark> marks, double mouseX, double mouseY) {
        Start nearest = null;
        double distance = Double.POSITIVE_INFINITY;
        for (Mark mark : marks) {
            double dx = mouseX - mark.x();
            double dy = mouseY - mark.y();
            if (dx < -MARKER_RADIUS || dx >= MARKER_RADIUS || dy < -MARKER_RADIUS || dy >= MARKER_RADIUS) continue;
            double candidate = dx * dx + dy * dy;
            if (candidate < distance) {
                distance = candidate;
                nearest = mark.start();
            }
        }
        return nearest;
    }
}
