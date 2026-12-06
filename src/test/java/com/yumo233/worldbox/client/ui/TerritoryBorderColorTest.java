package com.yumo233.worldbox.client.ui;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

/**
 * 边界宽度 / 亮度门禁（G105）：{@code BORDER_WIDTH=1.4}、{@code BORDER_ALPHA=190}，
 * 颜色是「王国色混白 0.55 再 ×1.35」，既不是纯白也不是纯黑。
 */
class TerritoryBorderColorTest {

    @Test
    void borderWidthAndAlphaMatchTheWorkOrder() {
        assertEquals(1.4F, TerritoryClaim.BORDER_WIDTH, 0.0F, "边界宽度 1.4 格");
        assertEquals(190, TerritoryClaim.BORDER_ALPHA, "边界 alpha 190");
    }

    @Test
    void borderIsBrightButNeverPureWhite() {
        int[] polityColors = {
                0xFF3366CC, // 蓝
                0xFFCC6633, // 橙
                0xFFFFFFFF, // 极端：纯白王国色也不能画成纯白
                0xFF000000, // 极端：纯黑王国色也不能画成纯黑
        };
        for (int polityColor : polityColors) {
            int border = TerritoryClaim.borderColor(polityColor, 37, 91, 3);
            int alpha = (border >>> 24) & 0xFF;
            int red = (border >> 16) & 0xFF;
            int green = (border >> 8) & 0xFF;
            int blue = border & 0xFF;
            int max = Math.max(red, Math.max(green, blue));
            int min = Math.min(red, Math.min(green, blue));
            assertEquals(TerritoryClaim.BORDER_ALPHA, alpha, "alpha 固定 190：" + Integer.toHexString(border));
            assertTrue(max < 255, "边界不许是纯白细线（max 通道 " + max + "）");
            assertTrue(min > 0, "边界也不许有通道掉到 0（min 通道 " + min + "）");
        }
    }

    @Test
    void borderIsBrighterThanTheBaseKingdomColor() {
        int base = 0xFF3366CC;
        int border = TerritoryClaim.borderColor(base, 37, 91, 3);
        int baseRed = (base >> 16) & 0xFF;
        int borderRed = (border >> 16) & 0xFF;
        // 0x33 混白 0.55 = 0x88，再 ×1.35 → 约 0xB8
        assertTrue(borderRed > baseRed + 0x40, "边界必须明显比王国色亮：" + borderRed);
    }

    @Test
    void jitterStillWorksOnTheBorder() {
        // 抖动量是 ±4% 除以 4 再乘 jitterStep(-4..4)：相邻格恰好可能同号，所以拿两个
        // jitterStep 已知不同的格（10,20)=+4 与 (14,20)=-1 来比
        int a = TerritoryClaim.borderColor(0xFF3366CC, 10, 20, 1);
        int b = TerritoryClaim.borderColor(0xFF3366CC, 14, 20, 1);
        assertTrue(a != b, "±4% 抖动要照样作用在边界颜色上（不同抖动的格亮度不同）");
        // 同一个格子两次调用必须一样（确定性，否则每帧闪）
        assertEquals(a, TerritoryClaim.borderColor(0xFF3366CC, 10, 20, 1));
    }
}
