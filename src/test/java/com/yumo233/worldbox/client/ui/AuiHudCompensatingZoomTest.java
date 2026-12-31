package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.DisplayName;
import org.junit.jupiter.api.Test;

/**
 * 门禁 G181：AUI HUD 的界面缩放补偿倍数（item 117）。
 *
 * <p>1 个 CSS px 永远等于 1 个 GUI px，只有 N &gt; 5 档要按 N/5 放大（AUI 的 gui 模式把
 * 文档档位夹在 5），见 {@link AuiHudScale#compensatingZoom(int)}。这里只测纯函数，不碰 Minecraft。</p>
 */
class AuiHudCompensatingZoomTest {

    @Test
    void hudButtonsMatchPointerAtDefaultAndHighGuiScales() {
        for (int scale : new int[]{1, 2, 3, 5, 6}) {
            double factor = AuiHudScale.renderScale(scale, 1080);
            assertEquals(Math.min(1.5, scale), factor * scale, 1e-6);
            var box = new SetupHitTest.Box("god", 600, 270, 28, 28);
            var drawn = box.toGui(factor);
            assertTrue(box.contains((drawn.x() + drawn.width() / 2) / factor,
                    (drawn.y() + drawn.height() / 2) / factor));
            assertEquals(28 * Math.min(1.5, scale), drawn.width() * scale, 1e-6);
        }
    }

    @Test
    @DisplayName("N ≤ 5 档：原版自己就够，放大倍数必须是 1")
    void smallScalesNeedNoZoom() {
        assertEquals(1.0d, AuiHudScale.compensatingZoom(1), 1.0e-9);
        assertEquals(1.0d, AuiHudScale.compensatingZoom(2), 1.0e-9);
        assertEquals(1.0d, AuiHudScale.compensatingZoom(3), 1.0e-9);
        assertEquals(1.0d, AuiHudScale.compensatingZoom(4), 1.0e-9);
        assertEquals(1.0d, AuiHudScale.compensatingZoom(5), 1.0e-9);
    }

    @Test
    @DisplayName("N > 5 档：按 N/5 放大，把 5/N 的缩小抵回去")
    void largeScalesZoomByRatio() {
        assertEquals(1.2d, AuiHudScale.compensatingZoom(6), 1.0e-9);
        assertEquals(1.8d, AuiHudScale.compensatingZoom(9), 1.0e-9);
        assertEquals(3.0d, AuiHudScale.compensatingZoom(15), 1.0e-9);
        assertEquals(4.0d, AuiHudScale.compensatingZoom(20), 1.0e-9);
    }

    @Test
    @DisplayName("边界：0 / 负数当 1 档；20 档以上夹在 max-zoom=4，不许再涨")
    void clampedAtBothEnds() {
        assertEquals(1.0d, AuiHudScale.compensatingZoom(0), 1.0e-9);
        assertEquals(1.0d, AuiHudScale.compensatingZoom(-3), 1.0e-9);
        assertEquals(4.0d, AuiHudScale.compensatingZoom(21), 1.0e-9);
        assertEquals(4.0d, AuiHudScale.compensatingZoom(40), 1.0e-9);
    }

    @Test
    @DisplayName("单调不降：档位越高，补偿倍数只能持平或变大")
    void monotonic() {
        double previous = AuiHudScale.compensatingZoom(1);
        for (int scale = 2; scale <= 64; scale++) {
            double current = AuiHudScale.compensatingZoom(scale);
            assertTrue(current >= previous, "第 " + scale + " 档补偿倍数回退了");
            previous = current;
        }
    }
}
