package com.yumo233.worldbox.client.setup;

import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.ScreenProjector;

/** 圈选区域：两个角或一笔划 → 世界格矩形（纯数学）。 */
class ScreenAreaTest {
    private static final int WIDTH = 800;
    private static final int HEIGHT = 600;
    private static final double HALF_HEIGHT = 100.0;

    private static ScreenProjector.Camera camera() {
        return new ScreenProjector.Camera(0.0, 100.0, 0.0,
                0.0, -1.0, 0.0,
                0.0, 0.0, -1.0,
                70.0, WIDTH, HEIGHT, HALF_HEIGHT);
    }

    private static final ScreenRay.Height FLAT = (x, z) -> 0;

    @Test
    void box_fromTwoCorners_isNormalizedAndContainsCenter() {
        int[] box = ScreenArea.box(camera(), 200, 150, 600, 450, FLAT);
        assertNotNull(box);
        assertTrue(box[0] <= 0 && box[2] >= 0, "框里要包含屏幕中心对应的世界格 x=0：" + java.util.Arrays.toString(box));
        assertTrue(box[1] <= 0 && box[3] >= 0, "框里要包含屏幕中心对应的世界格 z=0：" + java.util.Arrays.toString(box));
        assertTrue(box[0] < box[2] && box[1] < box[3], "框要有面积：" + java.util.Arrays.toString(box));

        int[] reversed = ScreenArea.box(camera(), 600, 450, 200, 150, FLAT);
        assertArrayEquals(box, reversed, "两角反过来圈，结果要一样");
    }

    @Test
    void box_isNullWhenCornerMissesGround() {
        ScreenRay.Height onlyCenter = (x, z) -> Math.abs(x) <= 4 && Math.abs(z) <= 4 ? 0 : -1;
        int[] box = ScreenArea.box(camera(), 0, 0, WIDTH, HEIGHT, onlyCenter);
        assertNull(box, "有角打不到地面就整框作废");
    }

    @Test
    void stroke_takesBoundingBoxOfHitSamples() {
        double[] xs = {200, 400, 600};
        double[] ys = {200, 400, 300};
        int[] stroke = ScreenArea.stroke(camera(), xs, ys, FLAT);
        assertNotNull(stroke);
        int minX = Integer.MAX_VALUE, minZ = Integer.MAX_VALUE;
        int maxX = Integer.MIN_VALUE, maxZ = Integer.MIN_VALUE;
        for (int i = 0; i < xs.length; i++) {
            int[] p = ScreenRay.pick(camera(), xs[i], ys[i], FLAT);
            minX = Math.min(minX, p[0]);
            maxX = Math.max(maxX, p[0]);
            minZ = Math.min(minZ, p[1]);
            maxZ = Math.max(maxZ, p[1]);
        }
        assertArrayEquals(new int[]{minX, minZ, maxX, maxZ}, stroke);
        assertNull(ScreenArea.stroke(camera(), new double[]{}, new double[]{}, FLAT));
        assertNull(ScreenArea.stroke(camera(), xs, ys, (x, z) -> -1), "全打不到地面时应返回 null");
    }

    @Test
    void frameIncludesAllFourCornersWhenTheMapIsRotated() {
        int[] area = ScreenArea.frame(0, 0, 8, 8,
                (x, y) -> new int[]{(int) (x - y), (int) (x + y)});
        assertArrayEquals(new int[]{-8, 0, 8, 16}, area);
        assertNull(ScreenArea.frame(0, 0, 8, 8,
                (x, y) -> x > 0 && y == 0 ? null : new int[]{(int) x, (int) y}));
    }

    @Test
    void normalize_ordersCorners() {
        assertArrayEquals(new int[]{1, 2, 5, 9}, ScreenArea.normalize(5, 9, 1, 2));
    }
}
