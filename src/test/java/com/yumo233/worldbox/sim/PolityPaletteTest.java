package com.yumo233.worldbox.sim;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

import org.junit.jupiter.api.Test;

import com.yumo233.worldbox.client.ui.MapLayerColors;

/**
 * 王国旗色板（Item 256，门禁 G260）。
 *
 * <p>16 个槽位：以前只有 7 种，第 8 个王国出生就回头用第 1 种色，图上「两个国家一个色」；
 * 现在 {@code polityId % COLORS.length} 直接吃满 16 槽。</p>
 *
 * <p>钉三件事：</p>
 * <ol>
 *   <li>槽数 = 16；</li>
 *   <li>{@code COLORS[1]} 仍是原来那个青绿（老档的存档色不能因为扩表就变样）；</li>
 *   <li>任意两色的 RGB 欧氏距离 ≥ 60，且 22 色（16 王国 + 6 战争）互相都不撞 ——
 *       「一眼能分清」是这条门禁存在的理由，不是拍脑袋写的数。</li>
 * </ol>
 *
 * <p>纯 JUnit，不起 MC，不碰 GL。</p>
 */
class PolityPaletteTest {

    /** 扩表前就有那 7 种色（门禁要求新增色与它们色相拉开 25° 以上，见 {@link #hueGapsStayWide()}）。 */
    private static final int ORIGINAL_COUNT = 7;

    /** 「一眼能分清」的最小 RGB 欧氏距离。 */
    private static final double MIN_DISTANCE = 60.0;

    @Test
    void paletteHasSixteenSlotsAndKeepsTheOldTealInSlotOne() {
        assertEquals(16, PolityPalette.COLORS.length, "扩到 16 槽，第 8 个国家才不用回头抢别人的色");
        assertEquals(0xFF00A693, PolityPalette.COLORS[1], "1 号槽的老青绿不许动，老档存档读出来还得是它");
        assertEquals(16, PolityPalette.COLORS.length, "槽数是取模的除数，改动就是改玩法");
    }

    /** 王国色彼此不撞：任意两色 RGB 欧氏距离 ≥ 60。 */
    @Test
    void kingdomColorsAreFarEnoughApartFromEachOther() {
        for (int i = 0; i < PolityPalette.COLORS.length; i++) {
            for (int j = i + 1; j < PolityPalette.COLORS.length; j++) {
                double distance = euclidean(PolityPalette.COLORS[i], PolityPalette.COLORS[j]);
                assertTrue(distance >= MIN_DISTANCE,
                        "王国色 " + hex(PolityPalette.COLORS[i]) + " 与 " + hex(PolityPalette.COLORS[j])
                                + " 距离只有 " + Math.round(distance) + "，太近");
            }
        }
    }

    /** 战争色不挤在王国色里：每个战争色与 16 个王国色的距离都 ≥ 60。 */
    @Test
    void warColorsDoNotOverlapTheKingdomPalette() {
        for (int war : MapLayerColors.WAR_COLORS) {
            for (int kingdom : PolityPalette.COLORS) {
                double distance = euclidean(war, kingdom);
                assertTrue(distance >= MIN_DISTANCE,
                        "战争色 " + hex(war) + " 与王国色 " + hex(kingdom)
                                + " 距离只有 " + Math.round(distance) + "，图上会认错阵营");
            }
        }
    }

    /** 新增 9 种色与原 7 种的色相至少拉开 25°（同色相不同明度在远处看就是同一个国）。 */
    @Test
    void hueGapsStayWide() {
        for (int i = ORIGINAL_COUNT; i < PolityPalette.COLORS.length; i++) {
            double hue = hue(PolityPalette.COLORS[i]);
            if (hue < 0) {
                // 灰白这类无色相的槽不参与比对，它们靠明度和饱和度区分。
                continue;
            }
            for (int j = 0; j < ORIGINAL_COUNT; j++) {
                double original = hue(PolityPalette.COLORS[j]);
                if (original < 0) {
                    continue;
                }
                double gap = Math.abs(hue - original);
                gap = Math.min(gap, 360.0 - gap);
                assertTrue(gap >= 25.0, hex(PolityPalette.COLORS[i]) + " 与原 7 色的 " + hex(PolityPalette.COLORS[j])
                        + " 色相只差 " + Math.round(gap) + "°");
            }
        }
    }

    /** RGB 欧氏距离（R、G、B 三个通道各自差值平方和开根），和 {@link MapLayerColors} 的 L1 口径互为上下界。 */
    private static double euclidean(int left, int right) {
        int dr = ((left >> 16) & 0xFF) - ((right >> 16) & 0xFF);
        int dg = ((left >> 8) & 0xFF) - ((right >> 8) & 0xFF);
        int db = (left & 0xFF) - (right & 0xFF);
        return Math.sqrt(dr * (double) dr + dg * (double) dg + db * (double) db);
    }

    /** 色相（0..360）；无彩（灰白）返回 -1。 */
    private static double hue(int argb) {
        int r = (argb >> 16) & 0xFF;
        int g = (argb >> 8) & 0xFF;
        int b = argb & 0xFF;
        int max = Math.max(r, Math.max(g, b));
        int min = Math.min(r, Math.min(g, b));
        if (max == min) {
            return -1.0;
        }
        double delta = max - min;
        double h;
        if (max == r) {
            h = ((g - b) / delta) % 6.0;
        } else if (max == g) {
            h = (b - r) / delta + 2.0;
        } else {
            h = (r - g) / delta + 4.0;
        }
        return (h * 60.0 + 360.0) % 360.0;
    }

    private static String hex(int argb) {
        return String.format("#%06X", argb & 0xFFFFFF);
    }
}
