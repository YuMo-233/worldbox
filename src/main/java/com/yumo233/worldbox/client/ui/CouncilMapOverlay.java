package com.yumo233.worldbox.client.ui;

import java.util.List;

import com.mojang.math.Axis;
import com.yumo233.worldbox.client.FarTerrainClient;
import com.yumo233.worldbox.client.ViewPhase;
import com.yumo233.worldbox.client.setup.PlacementOverlay;
import com.yumo233.worldbox.client.setup.ScreenRay;
import com.yumo233.worldbox.sim.ColonySurvey.Point;

import net.minecraft.client.Minecraft;
import net.minecraft.client.gui.GuiGraphics;

/** 将勘察落点、实际陆路和圈地范围投影到同一份沙盘相机。 */
final class CouncilMapOverlay {
    // 晨光羊皮的已登记地图色：bg-raised、accent-info、accent-primary。
    private static final int PAPER = AreaSelectOverlay.BG_RAISED;
    private static final int ROUTE = 0xFF2C5C8A;
    private static final int SELECTION = 0xFF8A3E14;
    private static final double PICK_RADIUS = 17.0;

    private CouncilMapOverlay() {}

    static void render(GuiGraphics graphics, Minecraft minecraft) {
        if (!CouncilMap.visible()) return;
        var projection = Projection.capture(minecraft);
        int[] area = CouncilMap.selectedArea();
        if (area != null && !AreaSelectOverlay.dragging()) {
            drawArea(graphics, projection, area);
        }
        Point previous = null;
        List<Point> route = CouncilMap.route();
        for (Point step : route) {
            if (previous != null) drawSegment(graphics, projection, previous, step, ROUTE);
            previous = step;
        }
        if (previous != null) mark(graphics, minecraft, projection, previous, "◆", ROUTE);
        var candidates = CouncilMap.markers();
        for (int i = 0; i < candidates.size(); i++) {
            Point point = candidates.get(i).landing();
            mark(graphics, minecraft, projection, point, Integer.toString(i + 1),
                    point.equals(previous) ? ROUTE : SELECTION);
        }
        Point focus = CouncilMap.focusPoint();
        if (focus != null && !focus.equals(previous)
                && candidates.stream().noneMatch(candidate -> focus.equals(candidate.landing()))) {
            mark(graphics, minecraft, projection, focus, "+", SELECTION);
        }
    }

    static boolean pick(Minecraft minecraft, double x, double y) {
        var candidates = CouncilMap.markers();
        if (candidates.isEmpty()) return false;
        var projection = Projection.capture(minecraft);
        int best = -1;
        double distanceLimit = PICK_RADIUS * PICK_RADIUS;
        for (int i = 0; i < candidates.size(); i++) {
            var pos = projection.project(candidates.get(i).landing());
            if (!ScreenProjector.visible(projection.camera(), pos, Double.POSITIVE_INFINITY)) continue;
            double dx = pos.screenX() - x;
            double dy = pos.screenY() - y;
            double distance = dx * dx + dy * dy;
            if (distance <= distanceLimit) {
                best = i;
                distanceLimit = distance;
            }
        }
        if (best < 0) return false;
        var candidate = candidates.get(best);
        CouncilMap.showRoute(candidate.route());
        Point landing = candidate.landing();
        SandboxInputHandler.markMapSite(landing.x(), landing.z());
        return true;
    }

    private static void drawArea(GuiGraphics graphics, Projection projection, int[] area) {
        // 最大坐标也包含在选择中，右/下边框画在相应格子的外沿。
        int x0 = area[0];
        int z0 = area[1];
        int x1 = area[2] + 1;
        int z1 = area[3] + 1;
        drawEdge(graphics, projection, x0, z0, x1, z0);
        drawEdge(graphics, projection, x1, z0, x1, z1);
        drawEdge(graphics, projection, x1, z1, x0, z1);
        drawEdge(graphics, projection, x0, z1, x0, z0);
    }

    private static void drawEdge(GuiGraphics graphics, Projection projection, int ax, int az, int bx, int bz) {
        int steps = Math.max(1, (Math.abs(bx - ax) + Math.abs(bz - az) + 15) / 16);
        var previous = projection.project(ax, az);
        for (int i = 1; i <= steps; i++) {
            double t = (double) i / steps;
            var next = projection.project(ax + t * (bx - ax), az + t * (bz - az));
            drawLine(graphics, projection, previous, next, SELECTION);
            previous = next;
        }
    }

    private static void drawSegment(GuiGraphics graphics, Projection projection, Point from, Point to, int color) {
        drawLine(graphics, projection, projection.project(from), projection.project(to), color);
    }

    private static void drawLine(GuiGraphics graphics, Projection projection, ScreenProjector.Projected a,
                                 ScreenProjector.Projected b, int color) {
        if (a == null || b == null || Math.max(a.screenX(), b.screenX()) < 0 || Math.max(a.screenY(), b.screenY()) < 0
                || Math.min(a.screenX(), b.screenX()) > projection.camera().screenWidth()
                || Math.min(a.screenY(), b.screenY()) > projection.camera().screenHeight()) return;
        double dx = b.screenX() - a.screenX();
        double dy = b.screenY() - a.screenY();
        int length = (int) Math.ceil(Math.hypot(dx, dy));
        if (length == 0) return;
        var pose = graphics.pose();
        pose.pushPose();
        pose.translate(a.screenX(), a.screenY(), 0);
        pose.mulPose(Axis.ZP.rotation((float) Math.atan2(dy, dx)));
        graphics.fill(0, -2, length + 1, 2, PAPER);
        graphics.fill(0, -1, length + 1, 1, color);
        pose.popPose();
    }

    private static void mark(GuiGraphics graphics, Minecraft minecraft, Projection projection, Point point,
                             String text, int color) {
        var pos = projection.project(point);
        if (!ScreenProjector.visible(projection.camera(), pos, Double.POSITIVE_INFINITY)) return;
        int x = (int) Math.round(pos.screenX());
        int y = (int) Math.round(pos.screenY());
        graphics.fill(x - 7, y - 7, x + 7, y + 7, PAPER);
        graphics.fill(x - 6, y - 6, x + 6, y + 6, color);
        graphics.drawString(minecraft.font, text, x - minecraft.font.width(text) / 2, y - 4, PAPER, false);
    }

    private record Projection(ScreenProjector.Camera camera, ScreenRay.Canvas canvas, int size) {
        static Projection capture(Minecraft minecraft) {
            var camera = SandboxInputHandler.camera(minecraft);
            var canvas = ViewPhase.overview(minecraft) ? PlacementOverlay.lockedCanvas(minecraft, camera) : null;
            var snapshot = SimClientState.snapshot();
            return new Projection(camera, canvas, snapshot == null ? 0 : snapshot.size());
        }

        ScreenProjector.Projected project(Point point) {
            return project(point.x() + 0.5, point.z() + 0.5);
        }

        ScreenProjector.Projected project(double x, double z) {
            if (canvas != null) return canvas.project(x, z);
            if (size == 0) return null;
            int bx = Math.min(size - 1, (int) Math.floor(x));
            int bz = Math.min(size - 1, (int) Math.floor(z));
            int y = FarTerrainClient.renderedTopYAt(bx, bz);
            return y < 0 ? null : ScreenProjector.project(camera, x, y + 1.0, z);
        }
    }
}
