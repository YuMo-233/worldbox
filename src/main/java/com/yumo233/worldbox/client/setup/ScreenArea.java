package com.yumo233.worldbox.client.setup;

import com.yumo233.worldbox.client.ui.ScreenProjector;

/**
 * 圈选区域：屏幕上的两角 / 一笔划过 → 世界里的矩形 {x0,z0,x1,z1}（纯数学，不碰 Minecraft）。
 */
public final class ScreenArea {
    private ScreenArea() {}

    /** 拖一个框：两角各反投影一次；任一角打不到地面就返回 null。 */
    public static int[] box(ScreenProjector.Camera camera, double x0, double y0, double x1, double y1,
            ScreenRay.Height height) {
        int[] a = ScreenRay.pick(camera, x0, y0, height);
        int[] b = ScreenRay.pick(camera, x1, y1, height);
        if (a == null || b == null) {
            return null;
        }
        return normalize(a[0], a[1], b[0], b[1]);
    }

    @FunctionalInterface
    public interface GroundPicker {
        int[] pick(double x, double y);
    }

    /** 用屏幕四角的外接盒圈地，旋转视角时也能纳入整个框。 */
    public static int[] frame(double x0, double y0, double x1, double y1, GroundPicker ground) {
        int[][] corners = {ground.pick(x0, y0), ground.pick(x0, y1),
                ground.pick(x1, y0), ground.pick(x1, y1)};
        if (corners[0] == null) return null;
        int[] area = normalize(corners[0][0], corners[0][1], corners[0][0], corners[0][1]);
        for (int i = 1; i < corners.length; i++) {
            int[] p = corners[i];
            if (p == null) return null;
            area[0] = Math.min(area[0], p[0]);
            area[1] = Math.min(area[1], p[1]);
            area[2] = Math.max(area[2], p[0]);
            area[3] = Math.max(area[3], p[1]);
        }
        return area;
    }

    /** 一笔划拉出的轨迹：取所有打到地面的采样点的外接盒。 */
    public static int[] stroke(ScreenProjector.Camera camera, double[] xs, double[] ys, ScreenRay.Height height) {
        if (xs == null || ys == null || xs.length != ys.length || xs.length == 0) {
            return null;
        }
        int minX = Integer.MAX_VALUE;
        int minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE;
        int maxZ = Integer.MIN_VALUE;
        boolean any = false;
        for (int i = 0; i < xs.length; i++) {
            int[] p = ScreenRay.pick(camera, xs[i], ys[i], height);
            if (p == null) {
                continue;
            }
            any = true;
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
            minZ = Math.min(minZ, p[1]);
            maxZ = Math.max(maxZ, p[1]);
        }
        return any ? new int[]{minX, minZ, maxX, maxZ} : null;
    }

    /** 两个角归一成 {最小 x, 最小 z, 最大 x, 最大 z}。 */
    public static int[] normalize(int x0, int z0, int x1, int z1) {
        return new int[]{Math.min(x0, x1), Math.min(z0, z1), Math.max(x0, x1), Math.max(z0, z1)};
    }
}
